package app.firelens.core.auth

import app.firelens.core.network.AccessTokenProvider
import app.firelens.core.network.ApiError
import app.firelens.core.util.nowMillis
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class GoogleAccount(
    val id: String,
    val email: String,
    val name: String? = null,
    val pictureUrl: String? = null,
)

sealed interface AuthState {
    data object Restoring : AuthState
    data class SignedOut(val error: String? = null) : AuthState
    data class SignedIn(val account: GoogleAccount, val grantedScopes: Set<String>) : AuthState
}

@Serializable
private data class StoredSession(
    val account: GoogleAccount,
    val grantedScopes: Set<String>,
    val accessToken: String? = null,
    val expiresAt: Long = 0,
)

@Serializable
private data class UserInfo(
    val sub: String,
    val email: String? = null,
    val name: String? = null,
    val picture: String? = null,
)

/** Something that must be wiped when an account signs out (e.g. the cache database). */
fun interface SignOutHook {
    suspend fun onSignOut(accountId: String)
}

/**
 * Owns the signed-in Google account, granted scopes and the current access token.
 * Session data is held only in [SecureStore]. Tokens are renewed silently through the
 * platform; when Google requires a consent screen, [ApiError.ConsentRequired] is raised so UI can ask.
 */
class SessionManager(
    private val authorizer: PlatformAuthorizer,
    private val secureStore: SecureStore,
    private val http: HttpClient,
    private val signOutHooks: List<SignOutHook> = emptyList(),
) : AccessTokenProvider {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val _state = MutableStateFlow<AuthState>(AuthState.Restoring)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private var session: StoredSession? = null

    val configurationProblem: String? get() = authorizer.configurationProblem

    val currentAccount: GoogleAccount? get() = session?.account

    fun restore() {
        val stored = secureStore.get(KEY_SESSION)?.let {
            runCatching { json.decodeFromString(StoredSession.serializer(), it) }.getOrNull()
        }
        session = stored
        _state.value = stored?.let { AuthState.SignedIn(it.account, it.grantedScopes) } ?: AuthState.SignedOut()
    }

    /**
     * Interactive sign-in. With [selectAccount] Google shows the account chooser (account switching).
     * [scopes] are requested in the same consent screen.
     */
    suspend fun signIn(selectAccount: Boolean = false, scopes: Set<String> = GoogleScopes.SIGN_IN) {
        try {
            val grant = authorizer.authorize(GoogleScopes.SIGN_IN + scopes, accountEmail = null, interactive = true, selectAccount = selectAccount)
            val info = fetchUserInfo(grant.accessToken)
            val account = GoogleAccount(info.sub, info.email ?: info.sub, info.name, info.picture)
            val previous = session
            val keptScopes = if (previous?.account?.id == account.id) previous.grantedScopes else emptySet()
            val newSession = StoredSession(
                account = account,
                grantedScopes = keptScopes + grant.grantedScopes.normalized(),
                accessToken = grant.accessToken,
                expiresAt = grant.expiresAtMillis ?: (nowMillis() + DEFAULT_TOKEN_LIFETIME_MS),
            )
            mutex.withLock { persist(newSession) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthException.Cancelled) {
            if (session == null) _state.value = AuthState.SignedOut()
        } catch (e: Throwable) {
            val message = e.message ?: "Sign-in failed."
            if (session == null) _state.value = AuthState.SignedOut(message) else throw ApiError.AuthFailed(message)
        }
    }

    /** Requests additional scopes interactively (incremental authorization). */
    suspend fun grant(scopes: Set<String>) {
        val current = session ?: throw ApiError.NotSignedIn()
        val grant = try {
            authorizer.authorize(current.grantedScopes + scopes, current.account.email, interactive = true, selectAccount = false)
        } catch (e: AuthException.Cancelled) {
            return
        } catch (e: AuthException) {
            throw ApiError.AuthFailed(e.message ?: "Authorization failed.")
        }
        val granted = grant.grantedScopes.normalized()
        // Some platforms echo all scopes, some only the new ones; never forget previously granted ones.
        val all = current.grantedScopes + granted + if (granted.isEmpty()) scopes else emptySet()
        mutex.withLock {
            persist(current.copy(grantedScopes = all, accessToken = grant.accessToken, expiresAt = grant.expiresAtMillis ?: (nowMillis() + DEFAULT_TOKEN_LIFETIME_MS)))
        }
    }

    fun hasScopes(scopes: Set<String>): Boolean = session?.grantedScopes?.containsAll(scopes) == true

    suspend fun signOut() {
        val current = session
        runCatching { authorizer.revoke(current?.account?.email, current?.accessToken) }
        current?.let { s -> signOutHooks.forEach { runCatching { it.onSignOut(s.account.id) } } }
        mutex.withLock {
            session = null
            secureStore.clear()
        }
        _state.value = AuthState.SignedOut()
    }

    override suspend fun accessToken(scopes: Set<String>, forceRefresh: Boolean): String = mutex.withLock {
        val current = session ?: throw ApiError.NotSignedIn()
        val missing = scopes - current.grantedScopes
        if (missing.isNotEmpty()) throw ApiError.ConsentRequired(missing)
        val token = current.accessToken
        if (!forceRefresh && token != null && current.expiresAt - EXPIRY_MARGIN_MS > nowMillis()) return@withLock token
        val grant = try {
            authorizer.authorize(current.grantedScopes, current.account.email, interactive = false, selectAccount = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthException.NeedsInteraction) {
            throw ApiError.ConsentRequired(current.grantedScopes)
        } catch (e: AuthException) {
            throw ApiError.AuthFailed(e.message ?: "Could not renew access.")
        }
        val updated = current.copy(
            accessToken = grant.accessToken,
            expiresAt = grant.expiresAtMillis ?: (nowMillis() + DEFAULT_TOKEN_LIFETIME_MS),
        )
        persist(updated)
        grant.accessToken
    }

    override suspend fun invalidate(token: String) {
        mutex.withLock {
            val current = session ?: return@withLock
            if (current.accessToken == token) persist(current.copy(accessToken = null, expiresAt = 0))
        }
        runCatching { authorizer.invalidate(token) }
    }

    private fun persist(newSession: StoredSession) {
        session = newSession
        secureStore.put(KEY_SESSION, json.encodeToString(StoredSession.serializer(), newSession))
        _state.value = AuthState.SignedIn(newSession.account, newSession.grantedScopes)
    }

    private suspend fun fetchUserInfo(token: String): UserInfo {
        val response = http.get("https://openidconnect.googleapis.com/v1/userinfo") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        val body = response.bodyAsText()
        if (response.status.value !in 200..299) throw ApiError.fromResponse(response.status.value, body)
        return json.decodeFromString(UserInfo.serializer(), body)
    }

    /** Google may report short scope aliases ("email"); map them to the URIs we request. */
    private fun Set<String>.normalized(): Set<String> = mapTo(mutableSetOf()) {
        when (it) {
            "email" -> GoogleScopes.EMAIL
            "profile" -> GoogleScopes.PROFILE
            else -> it
        }
    }

    companion object {
        private const val KEY_SESSION = "session"
        const val DEFAULT_TOKEN_LIFETIME_MS = 50 * 60 * 1000L
        private const val EXPIRY_MARGIN_MS = 60 * 1000L
    }
}
