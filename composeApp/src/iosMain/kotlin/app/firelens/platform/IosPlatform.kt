package app.firelens.platform

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.firelens.core.auth.PlatformAuthorizer
import app.firelens.core.auth.SecureStore
import app.firelens.core.database.AppDatabase
import app.firelens.core.platform.PlatformActions
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import org.koin.dsl.module
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIPasteboard
import platform.UIKit.popoverPresentationController
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNUserNotificationCenter
import kotlin.coroutines.resume

class IosPlatformActions : PlatformActions {
    @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
    override val isDebugBuild: Boolean = kotlin.native.Platform.isDebugBinary

    override val platformName = "iOS"

    override fun copyToClipboard(label: String, text: String) {
        UIPasteboard.generalPasteboard.string = text
    }

    override fun readClipboard(): String? = UIPasteboard.generalPasteboard.string

    override fun share(title: String, text: String) {
        val controller = UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
        @Suppress("DEPRECATION")
        var top = UIApplication.sharedApplication.keyWindow?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        // iPad requires an anchor for the popover.
        controller.popoverPresentationController?.sourceView = top?.view
        top?.presentViewController(controller, animated = true, completion = null)
    }

    override fun openUrl(url: String) {
        val nsUrl = NSURL.URLWithString(url) ?: return
        UIApplication.sharedApplication.openURL(nsUrl, options = emptyMap<Any?, Any>(), completionHandler = null)
    }

    override suspend fun requestNotificationPermission(): Boolean = suspendCancellableCoroutine { cont ->
        UNUserNotificationCenter.currentNotificationCenter().requestAuthorizationWithOptions(
            UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge,
        ) { granted, _ -> if (cont.isActive) cont.resume(granted) }
    }

    override fun notify(id: Int, title: String, message: String) {
        val content = UNMutableNotificationContent().apply {
            setTitle(title)
            setBody(message)
        }
        val request = UNNotificationRequest.requestWithIdentifier("firelens-$id", content, null)
        UNUserNotificationCenter.currentNotificationCenter().addNotificationRequest(request, withCompletionHandler = null)
    }
}

private fun documentsPath(): String {
    val url = NSFileManager.defaultManager.URLForDirectory(NSDocumentDirectory, NSUserDomainMask, null, true, null)
    return requireNotNull(url?.path) { "No documents directory" }
}

fun iosPlatformModule() = module {
    single<SecureStore> { KeychainSecureStore() }
    single<PlatformAuthorizer> { IosGoogleAuthorizer(get(), get<HttpClient>()) }
    single<PlatformActions> { IosPlatformActions() }
    single<AppDatabase> {
        Room.databaseBuilder<AppDatabase>(name = documentsPath() + "/firelens.db")
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }
}
