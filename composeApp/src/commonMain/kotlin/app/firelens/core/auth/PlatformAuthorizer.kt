package app.firelens.core.auth

/** The outcome of a Google authorization: an access token and what it covers. */
data class AuthGrant(
    val accessToken: String,
    /** Expiry in epoch millis when the platform reports it; otherwise null (treated as ~50 minutes). */
    val expiresAtMillis: Long?,
    val grantedScopes: Set<String>,
)

sealed class AuthException(message: String) : Exception(message) {
    class Cancelled : AuthException("Sign-in was cancelled.")

    /** Silent authorization is impossible; the user must see a consent or account screen. */
    class NeedsInteraction : AuthException("Google needs you to confirm access again.")
    class NotConfigured(message: String) : AuthException(message)
    class Failed(message: String) : AuthException(message)
}

/**
 * Platform bridge for Google OAuth:
 * - Android: Google Identity Services AuthorizationClient (Play services), no embedded WebView.
 * - iOS: ASWebAuthenticationSession with PKCE against Google's OAuth 2.0 endpoints.
 */
interface PlatformAuthorizer {
    /** Null if the platform is configured; otherwise setup instructions to show the user. */
    val configurationProblem: String?

    suspend fun authorize(
        scopes: Set<String>,
        accountEmail: String?,
        interactive: Boolean,
        selectAccount: Boolean,
    ): AuthGrant

    /** Discards a token the server rejected so the next authorize returns a fresh one. */
    suspend fun invalidate(accessToken: String)

    /** Revokes the app's grant (best effort) and removes any platform-held credentials. */
    suspend fun revoke(accountEmail: String?, accessToken: String?)
}
