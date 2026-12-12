package app.firelens.platform

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.firelens.core.platform.PlatformActions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/** Tracks the foreground activity so auth and permission flows can launch system UI. */
class ActivityTracker(application: Application) : Application.ActivityLifecycleCallbacks {
    private var current: WeakReference<ComponentActivity>? = null
    private val counter = AtomicInteger()

    init {
        application.registerActivityLifecycleCallbacks(this)
    }

    val activity: ComponentActivity? get() = current?.get()

    fun requireActivity(): ComponentActivity =
        activity ?: throw IllegalStateException("FireLens is not in the foreground")

    /** Launches an IntentSender (e.g. Google consent screen) and suspends until it returns. */
    suspend fun launchIntentSender(sender: IntentSender): ActivityResult {
        val activity = requireActivity()
        return suspendCancellableCoroutine { cont ->
            val key = "firelens-intent-${counter.incrementAndGet()}"
            var launcher: androidx.activity.result.ActivityResultLauncher<IntentSenderRequest>? = null
            launcher = activity.activityResultRegistry.register(key, ActivityResultContracts.StartIntentSenderForResult()) { result ->
                launcher?.unregister()
                if (cont.isActive) cont.resume(result)
            }
            cont.invokeOnCancellation { launcher.unregister() }
            launcher.launch(IntentSenderRequest.Builder(sender).build())
        }
    }

    suspend fun requestPermission(permission: String): Boolean {
        val activity = requireActivity()
        if (ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED) return true
        return suspendCancellableCoroutine { cont ->
            val key = "firelens-perm-${counter.incrementAndGet()}"
            var launcher: androidx.activity.result.ActivityResultLauncher<String>? = null
            launcher = activity.activityResultRegistry.register(key, ActivityResultContracts.RequestPermission()) { granted ->
                launcher?.unregister()
                if (cont.isActive) cont.resume(granted)
            }
            cont.invokeOnCancellation { launcher.unregister() }
            launcher.launch(permission)
        }
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity is ComponentActivity) current = WeakReference(activity)
    }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity is ComponentActivity) current = WeakReference(activity)
    }
    override fun onActivityDestroyed(activity: Activity) {
        if (current?.get() === activity) current = null
    }
    override fun onActivityStarted(activity: Activity) {
        if (activity is ComponentActivity) current = WeakReference(activity)
    }
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}

class AndroidPlatformActions(
    private val context: Context,
    private val tracker: ActivityTracker,
) : PlatformActions {
    override val isDebugBuild: Boolean =
        (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    override val platformName = "Android"

    override fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    override fun readClipboard(): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
    }

    override fun share(title: String, text: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(send, title)
        val activity = tracker.activity
        if (activity != null) activity.startActivity(chooser) else context.startActivity(chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun openUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val activity = tracker.activity
        runCatching {
            if (activity != null) activity.startActivity(intent) else context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override suspend fun requestNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 33) {
            return runCatching { tracker.requestPermission(Manifest.permission.POST_NOTIFICATIONS) }.getOrDefault(false)
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    override fun notify(id: Int, title: String, message: String) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "FireLens alerts", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pending = launch?.let {
            android.app.PendingIntent.getActivity(context, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            nm.notify(id, notification)
        } catch (_: SecurityException) {
            // Permission revoked between check and post.
        }
    }

    private companion object {
        const val CHANNEL = "firelens_alerts"
    }
}
