package app.firelens.feature.remoteconfig

import app.firelens.core.auth.GoogleScopes
import app.firelens.core.data.CacheStore
import app.firelens.core.data.DataResult
import app.firelens.core.data.Preferences
import app.firelens.core.database.RcBackupDao
import app.firelens.core.database.RcBackupEntity
import app.firelens.core.network.ApiError
import app.firelens.core.util.nowMillis
import app.firelens.feature.projects.ProjectContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

@Serializable
data class CachedTemplate(val json: String, val etag: String)

class RemoteConfigWriteDisabledException :
    IllegalStateException("Remote Config is in read-only mode. Enable write mode in Settings to publish or roll back.")

/** Thrown when the server template changed after it was loaded (HTTP 412 or ETag mismatch). */
class ConcurrentModificationException(message: String) : IllegalStateException(message)

class RemoteConfigRepository(
    private val api: RemoteConfigApi,
    private val cache: CacheStore,
    private val backups: RcBackupDao,
    private val prefs: Preferences,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun scopes(): Set<String> = GoogleScopes.REMOTE_CONFIG

    suspend fun loadTemplate(ctx: ProjectContext, force: Boolean): DataResult<TemplateWithEtag> {
        val scopes = scopes()
        return cache.fetch(ctx.cacheScope, "rcTemplate", "current", CachedTemplate.serializer(), force) {
            val t = api.getTemplate(ctx.projectId, scopes)
            CachedTemplate(t.template.json.toString(), t.etag)
        }.map { TemplateWithEtag(RcTemplate(json.parseToJsonElement(it.json).jsonObject), it.etag) }
    }

    suspend fun templateAtVersion(ctx: ProjectContext, versionNumber: String): RcTemplate =
        api.getTemplate(ctx.projectId, scopes(), versionNumber).template

    suspend fun versions(ctx: ProjectContext, pageToken: String?): VersionsPage = api.listVersions(ctx.projectId, scopes(), pageToken)

    /** Re-reads the live ETag, so the UI can warn before the user confirms a publish. */
    suspend fun remoteEtag(ctx: ProjectContext): String = api.getTemplate(ctx.projectId, scopes()).etag

    suspend fun validateOnServer(ctx: ProjectContext, draft: RcTemplate, etag: String) {
        api.validate(ctx.projectId, scopes(), draft.publishBody(null), etag)
    }

    suspend fun isWriteEnabled(ctx: ProjectContext): Boolean = prefs.observeRemoteConfigWriteEnabled(ctx.accountId).first()

    /**
     * Publishes [draft] over [base]. Order: write-mode check, local validation, ETag re-check,
     * local backup of the live template, then a single non-retried PUT with If-Match.
     */
    suspend fun publish(ctx: ProjectContext, base: TemplateWithEtag, draft: RcTemplate, description: String?): TemplateWithEtag {
        if (!isWriteEnabled(ctx)) throw RemoteConfigWriteDisabledException()
        val blocking = TemplateValidator.validateTemplate(draft).filter { it.blocking }
        require(blocking.isEmpty()) { blocking.joinToString("\n") { it.message } }
        val scopes = scopes()
        val live = api.getTemplate(ctx.projectId, scopes)
        if (live.etag != base.etag) {
            throw ConcurrentModificationException(
                "The template was changed (now version ${live.template.version?.versionNumber ?: "?"}) after you loaded it. Reload and re-apply your changes.",
            )
        }
        backup(ctx, live, "Before publish")
        val result = try {
            api.publish(ctx.projectId, scopes, draft.publishBody(description), base.etag)
        } catch (e: ApiError.PreconditionFailed) {
            throw ConcurrentModificationException("Publish rejected: the template changed on the server (ETag mismatch). Nothing was overwritten.")
        }
        cacheTemplate(ctx, result)
        result.template.version?.versionNumber?.let { prefs.setLastSeenRemoteConfigVersion(ctx.accountId, ctx.projectId, it) }
        return result
    }

    suspend fun rollback(ctx: ProjectContext, versionNumber: String): TemplateWithEtag {
        if (!isWriteEnabled(ctx)) throw RemoteConfigWriteDisabledException()
        val scopes = scopes()
        val live = api.getTemplate(ctx.projectId, scopes)
        backup(ctx, live, "Before rollback to v$versionNumber")
        val result = api.rollback(ctx.projectId, scopes, versionNumber)
        cacheTemplate(ctx, result)
        result.template.version?.versionNumber?.let { prefs.setLastSeenRemoteConfigVersion(ctx.accountId, ctx.projectId, it) }
        return result
    }

    fun backups(ctx: ProjectContext): Flow<List<RcBackupEntity>> = backups.observe(ctx.accountId, ctx.projectId)

    suspend fun backup(id: Long): RcBackupEntity? = backups.get(id)

    suspend fun deleteBackup(id: Long) = backups.delete(id)

    suspend fun createManualBackup(ctx: ProjectContext, template: TemplateWithEtag) = backup(ctx, template, "Manual backup")

    private suspend fun backup(ctx: ProjectContext, t: TemplateWithEtag, reason: String) {
        backups.insert(
            RcBackupEntity(
                accountId = ctx.accountId,
                projectId = ctx.projectId,
                versionNumber = t.template.version?.versionNumber,
                etag = t.etag,
                templateJson = JsonTools.prettyPrint(t.template.json),
                reason = reason,
                createdAt = nowMillis(),
            ),
        )
    }

    private suspend fun cacheTemplate(ctx: ProjectContext, t: TemplateWithEtag) =
        cache.write(ctx.cacheScope, "rcTemplate", "current", CachedTemplate.serializer(), CachedTemplate(t.template.json.toString(), t.etag))

    /** Parses an imported template JSON (full template export) for preview before applying as a draft. */
    fun parseImport(text: String): RcTemplate {
        val check = JsonTools.validate(text)
        require(check is JsonCheck.Valid) { (check as JsonCheck.Invalid).display }
        val obj = json.parseToJsonElement(text).jsonObject
        require(obj.containsKey("parameters") || obj.containsKey("parameterGroups") || obj.containsKey("conditions")) {
            "This JSON does not look like a Remote Config template (no parameters, parameterGroups or conditions)."
        }
        return RcTemplate(obj)
    }
}
