package app.firelens.platform

import android.accounts.Account
import android.app.Activity
import android.content.Context
import app.firelens.core.auth.AuthException
import app.firelens.core.auth.AuthGrant
import app.firelens.core.auth.PlatformAuthorizer
import app.firelens.core.util.nowMillis
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google authorization with the Google Identity Services AuthorizationClient (Play services).
 * Access tokens are issued per app signing certificate + package name registered as an
 * Android OAuth client; no client secret or refresh token is stored on the device.
 */
class AndroidGoogleAuthorizer(
    private val context: Context,
    private val tracker: ActivityTracker,
) : PlatformAuthorizer {

    override val configurationProblem: String?
        get() {
            val status = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
            return if (status == ConnectionResult.SUCCESS) {
                null
            } else {
                "Google Play services are unavailable on this device (code $status). Use a device or emulator image with Google Play."
            }
        }

    override suspend fun authorize(
        scopes: Set<String>,
        accountEmail: String?,
        interactive: Boolean,
        selectAccount: Boolean,
    ): AuthGrant {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(scopes.map { Scope(it) })
        if (selectAccount) {
            builder.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
        } else if (accountEmail != null) {
            builder.setAccount(Account(accountEmail, "com.google"))
        }
        val client = Identity.getAuthorizationClient(tracker.activity ?: context)
        val result = try {
            client.authorize(builder.build()).await()
        } catch (e: ApiException) {
            throw mapError(e)
        }
        if (!result.hasResolution()) return result.toGrant(scopes)
        if (!interactive) throw AuthException.NeedsInteraction()
        val pending = result.pendingIntent ?: throw AuthException.Failed("Google did not provide a consent screen")
        val activityResult = tracker.launchIntentSender(pending.intentSender)
        if (activityResult.resultCode != Activity.RESULT_OK) throw AuthException.Cancelled()
        val resolved = try {
            client.getAuthorizationResultFromIntent(activityResult.data)
        } catch (e: ApiException) {
            throw mapError(e)
        }
        return resolved.toGrant(scopes)
    }

    override suspend fun invalidate(accessToken: String) {
        runCatching {
            Identity.getAuthorizationClient(context)
                .clearToken(ClearTokenRequest.builder().setToken(accessToken).build())
                .await()
        }
    }

    override suspend fun revoke(accountEmail: String?, accessToken: String?) {
        accessToken?.let { invalidate(it) }
        if (accountEmail == null) return
        runCatching {
            Identity.getAuthorizationClient(context)
                .revokeAccess(
                    RevokeAccessRequest.builder()
                        .setAccount(Account(accountEmail, "com.google"))
                        .setScopes(emptyList())
                        .build(),
                )
                .await()
        }
    }

    private fun AuthorizationResult.toGrant(requested: Set<String>): AuthGrant {
        val token = accessToken ?: throw AuthException.Failed("Google returned no access token")
        val expiresIn = tokenResponseParams?.let { b ->
            b.getString("expires_in")?.toLongOrNull() ?: b.getLong("expires_in", 0L).takeIf { it > 0 }
        }
        return AuthGrant(
            accessToken = token,
            expiresAtMillis = expiresIn?.let { nowMillis() + it * 1000 },
            grantedScopes = grantedScopes.toSet().ifEmpty { requested },
        )
    }

    private fun mapError(e: ApiException): AuthException = when (e.statusCode) {
        CommonStatusCodes.CANCELED -> AuthException.Cancelled()
        CommonStatusCodes.DEVELOPER_ERROR -> AuthException.NotConfigured(
            "Google rejected this app's OAuth configuration (DEVELOPER_ERROR). Create an Android OAuth client for " +
                "package \"${context.packageName}\" with this build's SHA-1 signing certificate. See FIREBASE_SETUP.md.",
        )
        CommonStatusCodes.NETWORK_ERROR -> AuthException.Failed("Network error while contacting Google.")
        CommonStatusCodes.SIGN_IN_REQUIRED -> AuthException.NeedsInteraction()
        else -> AuthException.Failed("Google authorization failed (${CommonStatusCodes.getStatusCodeString(e.statusCode)}).")
    }
}

internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}
