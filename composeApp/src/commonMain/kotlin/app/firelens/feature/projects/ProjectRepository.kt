package app.firelens.feature.projects

import app.firelens.core.connection.Connection
import app.firelens.core.connection.ConnectionManager
import app.firelens.core.connection.ConnectionProblem
import app.firelens.core.data.CacheScope
import app.firelens.core.data.CacheStore
import app.firelens.core.data.DataResult
import app.firelens.core.data.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** The connection, project and app every feature screen operates on. */
data class ProjectContext(
    val connection: Connection,
    val project: FirebaseProject,
    /** Null means "all apps in the project". */
    val app: FirebaseApp?,
) {
    /** Cached data and preferences are isolated per connection. */
    val accountId: String get() = connection.id
    val projectId: String get() = project.projectId
    val cacheScope: CacheScope get() = CacheScope(connection.id, project.projectId)
    val appKey: String get() = app?.appId ?: "all"
}

class ProjectRepository(
    private val api: FirebaseManagementApi,
    private val cache: CacheStore,
    private val prefs: Preferences,
    private val connections: ConnectionManager,
    appScope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The active connection names the project, so no project picker is needed to reach the dashboard.
     * The project's display name is filled in from the connection's last successful test.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val context: StateFlow<ProjectContext?> = connections.activeConnection.flatMapLatest { connection ->
        if (connection == null) {
            flowOf(null)
        } else {
            prefs.observeSelectedApp(connection.id, connection.projectId).map { appJson ->
                val app = appJson?.let { runCatching { json.decodeFromString(FirebaseApp.serializer(), it) }.getOrNull() }
                ProjectContext(
                    connection = connection,
                    project = FirebaseProject(connection.projectId, connection.projectDisplayName),
                    app = app,
                )
            }
        }
    }.stateIn(appScope, SharingStarted.Eagerly, null)

    init {
        // A project with a single app gains nothing from "All apps", while per-app features
        // (Crashlytics) need an app: select that app automatically.
        appScope.launch {
            context.filterNotNull()
                .filter { it.app == null }
                .distinctUntilChanged { a, b -> a.connection.id == b.connection.id && a.project.projectId == b.project.projectId }
                .collect { ctx ->
                    val only = runCatching { apps(ctx.project.projectId, force = false).data }.getOrNull()?.singleOrNull()
                    if (only != null && (only.appPlatform == AppPlatform.ANDROID || only.appPlatform == AppPlatform.IOS)) {
                        selectApp(ctx.project.projectId, only)
                    }
                }
        }
    }

    private fun accountScope(): CacheScope {
        val connection = connections.active ?: throw ConnectionProblem.None()
        return CacheScope(connection.id, ACCOUNT_LEVEL)
    }

    suspend fun projects(force: Boolean): DataResult<List<FirebaseProject>> =
        cache.fetch(accountScope(), "projects", "all", ListSerializer(FirebaseProject.serializer()), force, preferCacheMaxAgeMs = 10 * 60_000) {
            api.listProjects().sortedBy { it.title.lowercase() }
        }

    suspend fun apps(projectId: String, force: Boolean): DataResult<List<FirebaseApp>> {
        val connection = connections.active ?: throw ConnectionProblem.None()
        return cache.fetch(CacheScope(connection.id, projectId), "apps", "all", ListSerializer(FirebaseApp.serializer()), force, preferCacheMaxAgeMs = 10 * 60_000) {
            api.listApps(projectId).sortedWith(compareBy({ it.appPlatform.ordinal }, { it.title.lowercase() }))
        }
    }

    suspend fun analyticsDetails(projectId: String, force: Boolean = false): DataResult<AnalyticsDetails> {
        val connection = connections.active ?: throw ConnectionProblem.None()
        return cache.fetch(CacheScope(connection.id, projectId), "analyticsDetails", "all", AnalyticsDetails.serializer(), force, preferCacheMaxAgeMs = 60 * 60_000) {
            api.analyticsDetails(projectId)
        }
    }

    /** Points the active connection at a different project (Google connections can browse projects). */
    suspend fun selectProject(project: FirebaseProject) {
        val connection = connections.active ?: return
        if (connection.projectId == project.projectId) return
        connections.save(
            connection.copy(
                projectId = project.projectId,
                projectDisplayName = project.displayName,
                name = if (connection.name == connection.projectId) project.title else connection.name,
            ),
        )
        prefs.setSelectedApp(connection.id, project.projectId, null)
    }

    suspend fun selectApp(projectId: String, app: FirebaseApp?) {
        val connection = connections.active ?: return
        prefs.setSelectedApp(connection.id, projectId, app?.let { json.encodeToString(FirebaseApp.serializer(), it) })
    }

    companion object {
        const val ACCOUNT_LEVEL = "_account"
    }
}
