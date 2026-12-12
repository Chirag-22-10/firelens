package app.firelens.feature.analytics

import app.firelens.core.data.CacheStore
import app.firelens.core.data.DataResult
import app.firelens.core.data.Preferences
import app.firelens.core.network.ApiError
import app.firelens.core.util.nowMillis
import app.firelens.feature.projects.ProjectContext
import app.firelens.feature.projects.ProjectRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** A flattened report: dimension strings and numeric metric values. */
@Serializable
data class ReportTable(
    val dimensions: List<String>,
    val metrics: List<String>,
    val rows: List<ReportRow>,
    val quota: PropertyQuota? = null,
) {
    fun metricIndex(name: String) = metrics.indexOf(name)
    fun dimensionIndex(name: String) = dimensions.indexOf(name)

    /** Sum of a metric across rows (only meaningful for additive metrics). */
    fun sum(metric: String): Double? {
        val i = metricIndex(metric).takeIf { it >= 0 } ?: return null
        return rows.mapNotNull { it.metrics.getOrNull(i) }.takeIf { it.isNotEmpty() }?.sum()
    }

    /** First row's value, for reports without dimensions. */
    fun single(metric: String, rowFilter: (ReportRow) -> Boolean = { true }): Double? {
        val i = metricIndex(metric).takeIf { it >= 0 } ?: return null
        return rows.firstOrNull(rowFilter)?.metrics?.getOrNull(i)
    }
}

@Serializable
data class ReportRow(val dims: List<String>, val metrics: List<Double?>)

/** Where Analytics data comes from for the selected Firebase project/app. */
@Serializable
data class PropertyBinding(val propertyId: String, val propertyName: String?, val streamId: String?, val isOverride: Boolean)

class AnalyticsNotLinkedException :
    IllegalStateException("Google Analytics is not linked to this Firebase project. Link it in the Firebase console, or choose a property manually in Settings.")

class AnalyticsRepository(
    private val api: AnalyticsApi,
    private val projects: ProjectRepository,
    private val prefs: Preferences,
    private val cache: CacheStore,
) {
    suspend fun binding(ctx: ProjectContext): PropertyBinding {
        val override = prefs.analyticsPropertyOverride(ctx.accountId, ctx.projectId)
        val details = try {
            projects.analyticsDetails(ctx.projectId).data
        } catch (e: ApiError.NotFound) {
            null
        }
        val streamId = ctx.app?.let { details?.streamFor(it.appId) }
        if (override != null) return PropertyBinding(override, null, streamId.takeIf { details?.analyticsProperty?.id == override }, true)
        val property = details?.analyticsProperty ?: throw AnalyticsNotLinkedException()
        return PropertyBinding(property.id.substringAfter("properties/"), property.displayName, streamId, false)
    }

    /** Runs a report with pagination; cached for 15 minutes to stay well within GA4 token quotas. */
    suspend fun report(ctx: ProjectContext, spec: ReportSpec, force: Boolean = false, maxPages: Int = 3): DataResult<ReportTable> {
        val b = binding(ctx)
        val fullSpec = spec.copy(streamId = b.streamId)
        val result = cache.fetch(ctx.cacheScope, "ga:${b.propertyId}", fullSpec.cacheKey, ReportTable.serializer(), force, preferCacheMaxAgeMs = 15 * 60_000) {
            fetchAll(b.propertyId, fullSpec, maxPages)
        }
        result.data.quota?.let { cache.write(ctx.cacheScope, "gaQuota", b.propertyId, PropertyQuota.serializer(), it) }
        return result
    }

    /** Realtime (last 30 minutes) report. Never cached: its point is freshness. */
    suspend fun realtime(ctx: ProjectContext, dimensions: List<String>, metrics: List<String> = listOf("activeUsers")): DataResult<ReportTable> {
        val b = binding(ctx)
        val r = api.runRealtimeReport(b.propertyId, dimensions, metrics, b.streamId)
        val table = ReportTable(
            r.dimensionHeaders.map { it.name },
            r.metricHeaders.map { it.name },
            r.rows.map { row -> ReportRow(row.dimensionValues.map { it.value.orEmpty() }, row.metricValues.map { it.value?.toDoubleOrNull() }) },
            r.propertyQuota,
        )
        return DataResult(table, nowMillis(), fromCache = false)
    }

    suspend fun lastQuota(ctx: ProjectContext): Pair<PropertyQuota, Long>? {
        val b = runCatching { binding(ctx) }.getOrNull() ?: return null
        return cache.read(ctx.cacheScope, "gaQuota", b.propertyId, PropertyQuota.serializer())
    }

    suspend fun incompatibleFields(ctx: ProjectContext, dimensions: List<String>, metrics: List<String>): List<String> {
        val b = binding(ctx)
        return api.checkCompatibility(b.propertyId, dimensions, metrics).incompatible
    }

    suspend fun properties(ctx: ProjectContext, force: Boolean): DataResult<List<AccountSummary>> =
        cache.fetch(ctx.cacheScope.copy(projectId = ProjectRepository.ACCOUNT_LEVEL), "gaAccounts", "all", ListSerializer(AccountSummary.serializer()), force, 60 * 60_000) {
            api.accountSummaries()
        }

    private suspend fun fetchAll(propertyId: String, spec: ReportSpec, maxPages: Int): ReportTable {
        var offset = 0
        val rows = mutableListOf<ReportRow>()
        var dims = emptyList<String>()
        var metrics = emptyList<String>()
        var quota: PropertyQuota? = null
        var page = 0
        do {
            val response = api.runReport(propertyId, spec, offset)
            dims = response.dimensionHeaders.map { it.name }
            metrics = response.metricHeaders.map { it.name }
            quota = response.propertyQuota ?: quota
            rows += response.rows.map { r -> ReportRow(r.dimensionValues.map { it.value.orEmpty() }, r.metricValues.map { it.value?.toDoubleOrNull() }) }
            offset += response.rows.size
            page++
        } while (response.rows.isNotEmpty() && offset < response.rowCount && page < maxPages && spec.limit >= 10_000)
        return ReportTable(dims, metrics, rows, quota)
    }
}
