package app.firelens.core.connection

import app.firelens.core.auth.AuthState
import app.firelens.core.auth.SessionManager
import app.firelens.core.network.AccessTokenProvider
import app.firelens.core.network.ApiError
import app.firelens.core.util.nowMillis
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/** What happened when a feature asked for more permission. */
sealed interface GrantResult {
    data object Granted : GrantResult
    data object Cancelled : GrantResult
    data class Failed(val message: String) : GrantResult
}

/** Something to wipe when a connection is removed (cached reports, alerts, backups). */
fun interface ConnectionRemovalHook {
    suspend fun onRemoved(connectionId: String)
}

/**
 * Owns saved Firebase connections and supplies access tokens for the active one.
 *
 * Every connection uses the device's Google sign-in ([SessionManager]); the platform renews tokens
 * silently, so a saved connection keeps working across launches. FireLens never accepts or stores
 * service account private keys.
 */
class ConnectionManager(
    private val store: ConnectionStore,
    private val session: SessionManager,
    private val removalHooks: List<ConnectionRemovalHook> = emptyList(),
) : AccessTokenProvider {
    private val mutex = Mutex()
    private val _connections = MutableStateFlow<List<Connection>>(emptyList())
    val connections: StateFlow<List<Connection>> = _connections.asStateFlow()
    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()
    private val _restored = MutableStateFlow(false)
    val restored: StateFlow<Boolean> = _restored.asStateFlow()

    private val _activeConnection = MutableStateFlow<Connection?>(null)

    /** The active connection, re-emitted whenever it is switched or its stored details change. */
    val activeConnection: StateFlow<Connection?> = _activeConnection.asStateFlow()

    val active: Connection? get() = _connections.value.firstOrNull { it.id == _activeId.value }

    fun restore() {
        _connections.value = store.load()
        val savedActive = store.activeId()
        _activeId.value = savedActive?.takeIf { id -> _connections.value.any { it.id == id } }
            ?: _connections.value.maxByOrNull { it.lastUsedAt }?.id
        syncActive()
        session.restore()
        _restored.value = true
    }

    fun newId(): String = "c" + nowMillis().toString(36) + Random.nextInt(0x10000).toString(16)

    suspend fun save(connection: Connection) {
        mutex.withLock {
            val existing = _connections.value.firstOrNull { it.id == connection.id }
            val merged = connection.copy(
                createdAt = existing?.createdAt ?: nowMillis(),
                lastUsedAt = nowMillis(),
            )
            _connections.value = _connections.value.filterNot { it.id == merged.id } + merged
            persist()
            if (_activeId.value == null) setActiveLocked(merged.id)
            syncActive()
        }
    }

    suspend fun setActive(id: String) = mutex.withLock {
        setActiveLocked(id)
        syncActive()
    }

    private fun setActiveLocked(id: String) {
        _activeId.value = id
        _connections.value = _connections.value.map { if (it.id == id) it.copy(lastUsedAt = nowMillis()) else it }
        persist()
    }

    suspend fun remove(id: String) {
        mutex.withLock {
            _connections.value = _connections.value.filterNot { it.id == id }
            if (_activeId.value == id) _activeId.value = _connections.value.maxByOrNull { it.lastUsedAt }?.id
            persist()
            syncActive()
        }
        removalHooks.forEach { runCatching { it.onRemoved(id) } }
    }

    /** Clears the active selection without deleting anything, returning the user to the connection list. */
    suspend fun deselect() = mutex.withLock {
        _activeId.value = null
        store.setActiveId(null)
        syncActive()
    }

    /**
     * Signs out of Google: revokes FireLens's access, wipes secure storage, and removes every saved
     * project with its cached data, returning the app to the welcome screen.
     */
    suspend fun signOut() {
        val ids = _connections.value.map { it.id }
        session.signOut()
        mutex.withLock {
            _connections.value = emptyList()
            _activeId.value = null
            persist()
            syncActive()
        }
        ids.forEach { id -> removalHooks.forEach { runCatching { it.onRemoved(id) } } }
    }

    /** Requests additional scopes from Google for the signed-in account. */
    suspend fun grant(scopes: Set<String>): GrantResult {
        return try {
            session.grant(scopes)
            val granted = (session.state.value as? AuthState.SignedIn)?.grantedScopes.orEmpty()
            active?.let { current ->
                mutex.withLock {
                    _connections.value = _connections.value.map { if (it.id == current.id) it.copy(grantedScopes = granted) else it }
                    persist()
                    syncActive()
                }
            }
            if (granted.containsAll(scopes)) GrantResult.Granted else GrantResult.Cancelled
        } catch (e: ApiError) {
            GrantResult.Failed(e.message ?: "Authorization failed.")
        }
    }

    /**
     * Token for the active connection. With no connection selected yet (during onboarding) the
     * signed-in Google account is used directly, so its projects can be listed.
     */
    override suspend fun accessToken(scopes: Set<String>, forceRefresh: Boolean): String {
        val signedIn = session.state.value as? AuthState.SignedIn
        val current = active
        if (signedIn == null) {
            throw if (current != null) ConnectionProblem.AccountMismatch(current.accountEmail) else ApiError.NotSignedIn()
        }
        if (current?.accountEmail != null && !signedIn.account.email.equals(current.accountEmail, ignoreCase = true)) {
            throw ConnectionProblem.AccountMismatch(current.accountEmail)
        }
        return session.accessToken(scopes, forceRefresh)
    }

    override suspend fun invalidate(token: String) = session.invalidate(token)

    private fun persist() {
        store.save(_connections.value)
        store.setActiveId(_activeId.value)
    }

    private fun syncActive() {
        _activeConnection.value = active
    }
}
