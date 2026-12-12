package app.firelens.core.auth

/**
 * Credential storage, kept apart from the ordinary Room database.
 * Android: AES-GCM with a key held in the Android Keystore. iOS: Keychain generic passwords.
 */
interface SecureStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
    fun clear()
}

/** In-memory store for tests. */
class InMemorySecureStore : SecureStore {
    private val map = mutableMapOf<String, String>()
    override fun get(key: String) = map[key]
    override fun put(key: String, value: String) {
        map[key] = value
    }
    override fun remove(key: String) {
        map.remove(key)
    }
    override fun clear() = map.clear()
}
