package app.firelens.platform

import app.firelens.core.auth.AuthException
import app.firelens.core.auth.AuthGrant
import app.firelens.core.auth.PlatformAuthorizer
import app.firelens.core.auth.SecureStore
import app.firelens.core.util.nowMillis
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.encodeURLParameter
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import platform.AuthenticationServices.ASPresentationAnchor
import platform.AuthenticationServices.ASWebAuthenticationPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASWebAuthenticationSession
import platform.AuthenticationServices.ASWebAuthenticationSessionErrorCodeCanceledLogin
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.Foundation.NSBundle
import platform.Foundation.NSURL
import platform.Foundation.NSURLComponents
import platform.Foundation.NSURLQueryItem
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@Serializable
private data class TokenResponse(
    val access_token: String? = null,
    val expires_in: Long? = null,
    val refresh_token: String? = null,
    val scope: String? = null,
    val error: String? = null,
    val error_description: String? = null,
)

/**
 * OAuth 2.0 for installed apps (Authorization Code + PKCE) using ASWebAuthenticationSession,
 * the system browser sheet Apple and Google recommend; no embedded WebView.
 * The iOS OAuth client ID comes from Info.plist (GIDClientID), set via Configuration/Secrets.xcconfig.
 * The refresh token is kept only in the Keychain.
 */
@OptIn(ExperimentalEncodingApi::class)
class IosGoogleAuthorizer(
    private val secureStore: SecureStore,
    private val http: HttpClient,
) : PlatformAuthorizer {
    private val json = Json { ignoreUnknownKeys = true }

    private val clientId: String? =
        (NSBundle.mainBundle.objectForInfoDictionaryKey("GIDClientID") as? String)
            ?.trim()?.takeIf { it.endsWith(".apps.googleusercontent.com") }

    /** Google's iOS redirect scheme is the reversed client ID. */
    private val redirectScheme: String? = clientId?.split('.')?.reversed()?.joinToString(".")
    private val redirectUri: String? = redirectScheme?.let { "$it:/oauth2redirect" }

    override val configurationProblem: String?
        get() = if (clientId == null) {
            "No iOS OAuth client ID configured. Copy iosApp/Configuration/Secrets.xcconfig.template to Secrets.xcconfig, " +
                "set GOOGLE_IOS_CLIENT_ID and GOOGLE_IOS_REVERSED_CLIENT_ID, then rebuild. See FIREBASE_SETUP.md."
        } else null

    private var activeSession: ASWebAuthenticationSession? = null
    private var activeProvider: NSObject? = null

    override suspend fun authorize(
        scopes: Set<String>,
        accountEmail: String?,
        interactive: Boolean,
        selectAccount: Boolean,
    ): AuthGrant {
        val id = clientId ?: throw AuthException.NotConfigured(configurationProblem!!)
        if (!interactive) return refresh(id, scopes)

        val verifier = randomUrlSafe(48)
        val challenge = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(sha256(verifier.encodeToByteArray()))
        val state = randomUrlSafe(16)
        val params = buildList {
            add("client_id" to id)
            add("redirect_uri" to redirectUri!!)
            add("response_type" to "code")
            add("scope" to scopes.joinToString(" "))
            add("code_challenge" to challenge)
            add("code_challenge_method" to "S256")
            add("state" to state)
            add("include_granted_scopes" to "true")
            // No forced "consent": Google shows the consent page only when something new is requested.
            if (selectAccount) add("prompt" to "select_account")
            if (!selectAccount && accountEmail != null) add("login_hint" to accountEmail)
        }
        val url = "https://accounts.google.com/o/oauth2/v2/auth?" +
            params.joinToString("&") { (k, v) -> "$k=${v.encodeURLParameter()}" }

        val callback = startWebSession(url, redirectScheme!!)
        val items = NSURLComponents(callback, resolvingAgainstBaseURL = false).queryItems.orEmpty()
            .mapNotNull { it as? NSURLQueryItem }
            .associate { it.name to (it.value ?: "") }
        items["error"]?.let { throw if (it == "access_denied") AuthException.Cancelled() else AuthException.Failed("Google returned: $it") }
        if (items["state"] != state) throw AuthException.Failed("OAuth state mismatch; sign-in aborted.")
        val code = items["code"] ?: throw AuthException.Failed("Google returned no authorization code.")

        val response = exchange(
            Parameters.build {
                append("grant_type", "authorization_code")
                append("code", code)
                append("client_id", id)
                append("redirect_uri", redirectUri!!)
                append("code_verifier", verifier)
            },
        )
        response.refresh_token?.let { secureStore.put(KEY_REFRESH, it) }
        return response.toGrant(scopes)
    }

    private suspend fun refresh(id: String, scopes: Set<String>): AuthGrant {
        val refreshToken = secureStore.get(KEY_REFRESH) ?: throw AuthException.NeedsInteraction()
        val response = try {
            exchange(
                Parameters.build {
                    append("grant_type", "refresh_token")
                    append("refresh_token", refreshToken)
                    append("client_id", id)
                },
            )
        } catch (e: AuthException.Failed) {
            if (e.message?.contains("invalid_grant") == true) {
                secureStore.remove(KEY_REFRESH)
                throw AuthException.NeedsInteraction()
            }
            throw e
        }
        return response.toGrant(scopes)
    }

    private suspend fun exchange(form: Parameters): TokenResponse {
        val resp = try {
            http.submitForm("https://oauth2.googleapis.com/token", form)
        } catch (e: Exception) {
            throw AuthException.Failed("Network error while contacting Google.")
        }
        val body = json.decodeFromString(TokenResponse.serializer(), resp.bodyAsText())
        if (resp.status.value !in 200..299 || body.access_token == null) {
            throw AuthException.Failed("${body.error ?: "token_error"}: ${body.error_description ?: "Token request failed"}")
        }
        return body
    }

    private fun TokenResponse.toGrant(requested: Set<String>) = AuthGrant(
        accessToken = access_token!!,
        expiresAtMillis = expires_in?.let { nowMillis() + it * 1000 },
        grantedScopes = scope?.split(' ')?.filter { it.isNotBlank() }?.toSet() ?: requested,
    )

    private suspend fun startWebSession(url: String, scheme: String): NSURL = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val provider = PresentationProvider()
            val session = ASWebAuthenticationSession(
                uRL = NSURL(string = url),
                callbackURLScheme = scheme,
                completionHandler = { callbackUrl, error ->
                    activeSession = null
                    activeProvider = null
                    if (!cont.isActive) return@ASWebAuthenticationSession
                    when {
                        callbackUrl != null -> cont.resume(callbackUrl)
                        error?.code == ASWebAuthenticationSessionErrorCodeCanceledLogin -> cont.resumeWith(Result.failure(AuthException.Cancelled()))
                        else -> cont.resumeWith(Result.failure(AuthException.Failed(error?.localizedDescription ?: "Sign-in failed")))
                    }
                },
            )
            session.presentationContextProvider = provider
            // A private session ignores Safari's cookies and content blockers, which can stall Google's sign-in pages.
            session.prefersEphemeralWebBrowserSession = true
            activeSession = session
            activeProvider = provider
            cont.invokeOnCancellation { session.cancel() }
            if (!session.start()) {
                cont.resumeWith(Result.failure(AuthException.Failed("Could not open the Google sign-in sheet.")))
            }
        }
    }

    override suspend fun invalidate(accessToken: String) = Unit

    override suspend fun revoke(accountEmail: String?, accessToken: String?) {
        val token = secureStore.get(KEY_REFRESH) ?: accessToken
        secureStore.remove(KEY_REFRESH)
        token ?: return
        runCatching { http.submitForm("https://oauth2.googleapis.com/revoke", Parameters.build { append("token", token) }) }
    }

    private fun sha256(input: ByteArray): ByteArray {
        val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
        input.usePinned { src ->
            out.usePinned { dst ->
                CC_SHA256(src.addressOf(0), input.size.convert(), dst.addressOf(0).reinterpret<UByteVar>())
            }
        }
        return out
    }

    private fun randomUrlSafe(bytes: Int): String {
        val buf = ByteArray(bytes)
        buf.usePinned { SecRandomCopyBytes(kSecRandomDefault, bytes.convert(), it.addressOf(0)) }
        return Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(buf)
    }

    private companion object {
        const val KEY_REFRESH = "ios.google.refresh_token"
    }
}

private class PresentationProvider : NSObject(), ASWebAuthenticationPresentationContextProvidingProtocol {
    override fun presentationAnchorForWebAuthenticationSession(session: ASWebAuthenticationSession): ASPresentationAnchor {
        @Suppress("DEPRECATION")
        return UIApplication.sharedApplication.keyWindow ?: UIWindow()
    }
}
