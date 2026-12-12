package app.firelens.core.connection

import app.firelens.core.auth.SecureStore
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Persists connections in platform secure storage: Android Keystore-encrypted preferences,
 * iOS Keychain. Nothing is written to the Room database, and no access tokens are kept here.
 */
class ConnectionStore(private val secureStore: SecureStore) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): List<Connection> {
        val raw = secureStore.get(KEY_LIST) ?: return emptyList()
        val array = runCatching { json.parseToJsonElement(raw) as JsonArray }.getOrNull() ?: return emptyList()
        // Earlier builds also allowed pasted access tokens. Those connections are dropped, with their tokens.
        val (legacy, current) = array.partition { (it as? JsonObject)?.get("method").let { m -> (m as? JsonPrimitive)?.contentOrNull == LEGACY_TOKEN_METHOD } }
        legacy.forEach { element ->
            ((element as JsonObject)["id"] as? JsonPrimitive)?.contentOrNull?.let { secureStore.remove("conn:$it:token") }
        }
        val connections = current.mapNotNull { runCatching { json.decodeFromJsonElement(Connection.serializer(), it) }.getOrNull() }
        if (legacy.isNotEmpty()) save(connections)
        return connections
    }

    fun save(connections: List<Connection>) {
        secureStore.put(KEY_LIST, json.encodeToString(ListSerializer(Connection.serializer()), connections))
    }

    fun activeId(): String? = secureStore.get(KEY_ACTIVE)

    fun setActiveId(id: String?) {
        if (id == null) secureStore.remove(KEY_ACTIVE) else secureStore.put(KEY_ACTIVE, id)
    }

    private companion object {
        const val KEY_LIST = "connections"
        const val KEY_ACTIVE = "activeConnection"
        const val LEGACY_TOKEN_METHOD = "MANUAL_TOKEN"
    }
}
