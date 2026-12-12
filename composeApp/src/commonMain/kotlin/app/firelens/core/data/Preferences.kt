package app.firelens.core.data

import app.firelens.core.database.KvDao
import app.firelens.core.database.KvEntity
import app.firelens.core.util.RangePreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
data class BigQueryConfig(
    /** Project that runs (and is billed for) queries; defaults to the Firebase project. */
    val billingProjectId: String? = null,
    val datasetId: String = "firebase_crashlytics",
    /** Explicit table name; when null it is derived from the selected app (e.g. com_example_ANDROID). */
    val tableOverride: String? = null,
    val useRealtimeTable: Boolean = false,
    /** Hard cost cap passed as maximumBytesBilled on every query. */
    val maxBytesBilled: Long = 1L shl 30,
    val location: String? = null,
)

@Serializable
data class AlertSettings(
    val notificationsEnabled: Boolean = false,
    val quotaThresholds: List<Int> = listOf(70, 85, 95, 100),
    val crashIncreasePercent: Int = 50,
    val crashIncreaseMinEvents: Int = 10,
    val stabilityWarningCrashFreeRate: Double = 0.99,
)

/** Typed preferences over the Room key/value table. Account-specific keys are namespaced by account id. */
class Preferences(private val dao: KvDao) {
    private val json = Json { ignoreUnknownKeys = true }

    fun themeMode(): Flow<ThemeMode> = dao.observe("theme").map { v -> ThemeMode.entries.firstOrNull { it.name == v } ?: ThemeMode.SYSTEM }
    suspend fun setThemeMode(mode: ThemeMode) = dao.put(KvEntity("theme", mode.name))

    suspend fun selectedProject(accountId: String): String? = dao.get("acct:$accountId:project")
    fun observeSelectedProject(accountId: String): Flow<String?> = dao.observe("acct:$accountId:project")
    suspend fun setSelectedProject(accountId: String, projectId: String) = dao.put(KvEntity("acct:$accountId:project", projectId))

    fun observeSelectedApp(accountId: String, projectId: String): Flow<String?> = dao.observe("acct:$accountId:proj:$projectId:app")
    suspend fun setSelectedApp(accountId: String, projectId: String, appId: String?) {
        val key = "acct:$accountId:proj:$projectId:app"
        if (appId == null) dao.remove(key) else dao.put(KvEntity(key, appId))
    }

    suspend fun analyticsPropertyOverride(accountId: String, projectId: String): String? = dao.get("acct:$accountId:proj:$projectId:gaProperty")
    suspend fun setAnalyticsPropertyOverride(accountId: String, projectId: String, propertyId: String?) {
        val key = "acct:$accountId:proj:$projectId:gaProperty"
        if (propertyId.isNullOrBlank()) dao.remove(key) else dao.put(KvEntity(key, propertyId.trim()))
    }

    suspend fun bigQueryConfig(accountId: String, projectId: String): BigQueryConfig =
        read("acct:$accountId:proj:$projectId:bq", BigQueryConfig.serializer()) ?: BigQueryConfig()
    suspend fun setBigQueryConfig(accountId: String, projectId: String, config: BigQueryConfig) =
        write("acct:$accountId:proj:$projectId:bq", BigQueryConfig.serializer(), config)

    /** Remote Config write mode. Off by default: the module starts read-only. */
    fun observeRemoteConfigWriteEnabled(accountId: String): Flow<Boolean> = dao.observe("acct:$accountId:rcWrite").map { it == "true" }
    suspend fun setRemoteConfigWriteEnabled(accountId: String, enabled: Boolean) = dao.put(KvEntity("acct:$accountId:rcWrite", enabled.toString()))


    fun observeRangePreset(): Flow<RangePreset> = dao.observe("range").map { v -> RangePreset.entries.firstOrNull { it.name == v } ?: RangePreset.LAST_28 }
    suspend fun setRangePreset(preset: RangePreset) = dao.put(KvEntity("range", preset.name))

    fun observeAlertSettings(): Flow<AlertSettings> = dao.observe("alertSettings").map { v ->
        v?.let { runCatching { json.decodeFromString(AlertSettings.serializer(), it) }.getOrNull() } ?: AlertSettings()
    }
    suspend fun alertSettings(): AlertSettings = read("alertSettings", AlertSettings.serializer()) ?: AlertSettings()
    suspend fun setAlertSettings(settings: AlertSettings) = write("alertSettings", AlertSettings.serializer(), settings)

    suspend fun lastSeenRemoteConfigVersion(accountId: String, projectId: String): String? = dao.get("acct:$accountId:proj:$projectId:rcVersion")
    suspend fun setLastSeenRemoteConfigVersion(accountId: String, projectId: String, version: String) =
        dao.put(KvEntity("acct:$accountId:proj:$projectId:rcVersion", version))

    suspend fun clearAccount(accountId: String) = dao.removePrefix("acct:$accountId:")

    private suspend fun <T> read(key: String, serializer: KSerializer<T>): T? =
        dao.get(key)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }

    private suspend fun <T> write(key: String, serializer: KSerializer<T>, value: T) =
        dao.put(KvEntity(key, json.encodeToString(serializer, value)))
}
