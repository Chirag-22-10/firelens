package app.firelens.feature.alerts

import app.firelens.core.data.Preferences
import app.firelens.core.database.AlertDao
import app.firelens.core.database.AlertEntity
import app.firelens.core.platform.PlatformActions
import app.firelens.core.util.nowMillis
import app.firelens.feature.projects.ProjectContext
import kotlinx.coroutines.flow.Flow

/**
 * Evaluates alert rules on data the app has just synchronized in the foreground.
 * There is no backend, so nothing is evaluated while the app is closed.
 */
class AlertEngine(
    private val dao: AlertDao,
    private val prefs: Preferences,
    private val platform: PlatformActions,
) {
    fun observe(accountId: String): Flow<List<AlertEntity>> = dao.observe(accountId)
    fun unread(accountId: String): Flow<Int> = dao.unreadCount(accountId)
    suspend fun markAllRead(accountId: String) = dao.markAllRead(accountId)
    suspend fun clear(accountId: String) = dao.clearAccount(accountId)

    suspend fun process(ctx: ProjectContext, signals: AlertSignals): List<AlertCandidate> {
        val settings = prefs.alertSettings()
        val candidates = AlertRules.evaluate(signals, settings)
        val inserted = candidates.filter { c ->
            dao.insert(
                AlertEntity(
                    accountId = ctx.accountId,
                    projectId = ctx.projectId,
                    dedupKey = "${ctx.projectId}:${c.dedupKey}",
                    type = c.type.name,
                    severity = c.severity.name,
                    title = c.title,
                    message = "${ctx.project.title}: ${c.message}",
                    createdAt = nowMillis(),
                ),
            ) > 0
        }
        if (settings.notificationsEnabled) {
            inserted.filter { it.severity != AlertSeverity.INFO || it.type == AlertType.REMOTE_CONFIG_CHANGE }.forEach {
                platform.notify(it.dedupKey.hashCode(), it.title, "${ctx.project.title}: ${it.message}")
            }
        }
        signals.remoteConfigVersion?.let { prefs.setLastSeenRemoteConfigVersion(ctx.accountId, ctx.projectId, it) }
        return inserted
    }
}
