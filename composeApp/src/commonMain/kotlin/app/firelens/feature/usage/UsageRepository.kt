package app.firelens.feature.usage

import app.firelens.core.auth.GoogleScopes
import app.firelens.core.data.CacheStore
import app.firelens.core.data.DataResult
import app.firelens.core.network.GoogleApiClient
import app.firelens.core.util.nowMillis
import app.firelens.feature.projects.ProjectContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Instant

@Serializable
private data class TypedValue(val int64Value: String? = null, val doubleValue: Double? = null) {
    val number: Double? get() = int64Value?.toDoubleOrNull() ?: doubleValue
}

@Serializable
private data class Interval(val startTime: String? = null, val endTime: String? = null)

@Serializable
private data class Point(val interval: Interval? = null, val value: TypedValue? = null)

@Serializable
private data class Labeled(val type: String? = null, val labels: Map<String, String> = emptyMap())

@Serializable
private data class TimeSeries(val metric: Labeled? = null, val resource: Labeled? = null, val points: List<Point> = emptyList())

@Serializable
private data class TimeSeriesResponse(val timeSeries: List<TimeSeries> = emptyList(), val nextPageToken: String? = null)

@Serializable
private data class QuotaBucket(val effectiveLimit: String? = null, val defaultLimit: String? = null, val dimensions: Map<String, String> = emptyMap())

@Serializable
private data class ConsumerQuotaLimit(val name: String? = null, val metric: String? = null, val unit: String? = null, val quotaBuckets: List<QuotaBucket> = emptyList())

@Serializable
private data class ConsumerQuotaMetric(
    val name: String? = null,
    val metric: String? = null,
    val displayName: String? = null,
    val consumerQuotaLimits: List<ConsumerQuotaLimit> = emptyList(),
)

@Serializable
private data class ConsumerQuotaMetricsResponse(val metrics: List<ConsumerQuotaMetric> = emptyList(), val nextPageToken: String? = null)

@Serializable
data class DailyCount(val day: String, val count: Double)

@Serializable
data class ServiceUsage(val service: String, val total: Double, val daily: List<DailyCount>)

@Serializable
data class MethodUsage(val method: String, val total: Double)

@Serializable
data class QuotaUsage(
    val displayName: String,
    val quotaMetric: String,
    val unit: String,
    /** Effective limit; null when unlimited or not reported. */
    val limit: Long?,
    /** Peak observed usage in the limit's unit window (per-minute or per-day), if Monitoring has data. */
    val peakUsage: Double?,
) {
    val utilization: Double? get() = if (limit != null && limit > 0 && peakUsage != null) peakUsage / limit else null
    val window: String get() = when {
        "/min" in unit -> "per minute"
        "/d" in unit -> "per day"
        else -> unit
    }
}

@Serializable
data class UsageSnapshot(
    val days: Int,
    val services: List<ServiceUsage>,
    val remoteConfigMethods: List<MethodUsage>,
    val remoteConfigQuotas: List<QuotaUsage>,
    val quotaError: String? = null,
)

/**
 * Usage from official Cloud APIs:
 * - Cloud Monitoring `serviceruntime.googleapis.com/api/request_count` (consumed_api) for API request counts.
 * - Service Usage consumerQuotaMetrics for quota limits, plus Monitoring `quota/rate/net_usage` for observed peaks.
 * The Firebase console's Remote Config "fetch" usage is not exposed by any public API.
 */
class UsageRepository(private val client: GoogleApiClient, private val cache: CacheStore) {
    private val monitoring = "https://monitoring.googleapis.com/v3"

    suspend fun load(ctx: ProjectContext, days: Int, force: Boolean): DataResult<UsageSnapshot> =
        cache.fetch(ctx.cacheScope, "usage", "d$days", UsageSnapshot.serializer(), force, preferCacheMaxAgeMs = 30 * 60_000) {
            val services = requestCounts(ctx.projectId, days)
            val methods = runCatching { remoteConfigMethods(ctx.projectId, days) }.getOrDefault(emptyList())
            var quotaError: String? = null
            val quotas = try {
                remoteConfigQuotas(ctx.projectId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                quotaError = e.message
                emptyList()
            }
            UsageSnapshot(days, services, methods, quotas, quotaError)
        }

    private fun interval(days: Int): List<Pair<String, String>> {
        val end = nowMillis()
        val start = end - days * 86_400_000L
        return listOf(
            "interval.startTime" to Instant.fromEpochMilliseconds(start).toString(),
            "interval.endTime" to Instant.fromEpochMilliseconds(end).toString(),
        )
    }

    private suspend fun timeSeries(projectId: String, query: List<Pair<String, String>>): List<TimeSeries> = client.paginate(
        maxPages = 5,
        fetch = { token ->
            client.get(
                "$monitoring/projects/$projectId/timeSeries",
                GoogleScopes.USAGE,
                TimeSeriesResponse.serializer(),
                query + listOfNotNull(token?.let { "pageToken" to it }, "pageSize" to "500"),
            )
        },
        items = { it.timeSeries },
        nextToken = { it.nextPageToken },
    )

    private suspend fun requestCounts(projectId: String, days: Int): List<ServiceUsage> {
        val series = timeSeries(
            projectId,
            interval(days) + listOf(
                "filter" to "metric.type=\"serviceruntime.googleapis.com/api/request_count\" AND resource.type=\"consumed_api\"",
                "aggregation.alignmentPeriod" to "86400s",
                "aggregation.perSeriesAligner" to "ALIGN_SUM",
                "aggregation.crossSeriesReducer" to "REDUCE_SUM",
                "aggregation.groupByFields" to "resource.labels.service",
            ),
        )
        return series.mapNotNull { ts ->
            val service = ts.resource?.labels?.get("service") ?: return@mapNotNull null
            val daily = ts.points.mapNotNull { p ->
                val day = p.interval?.endTime?.take(10) ?: return@mapNotNull null
                DailyCount(day, p.value?.number ?: 0.0)
            }.sortedBy { it.day }
            ServiceUsage(service, daily.sumOf { it.count }, daily)
        }.sortedByDescending { it.total }
    }

    private suspend fun remoteConfigMethods(projectId: String, days: Int): List<MethodUsage> {
        val series = timeSeries(
            projectId,
            interval(days) + listOf(
                "filter" to "metric.type=\"serviceruntime.googleapis.com/api/request_count\" AND resource.type=\"consumed_api\" AND resource.labels.service=\"$RC_SERVICE\"",
                "aggregation.alignmentPeriod" to "${days * 86400}s",
                "aggregation.perSeriesAligner" to "ALIGN_SUM",
                "aggregation.crossSeriesReducer" to "REDUCE_SUM",
                "aggregation.groupByFields" to "resource.labels.method",
            ),
        )
        return series.mapNotNull { ts ->
            val method = ts.resource?.labels?.get("method") ?: return@mapNotNull null
            MethodUsage(method.substringAfterLast('.'), ts.points.sumOf { it.value?.number ?: 0.0 })
        }.sortedByDescending { it.total }
    }

    private suspend fun remoteConfigQuotas(projectId: String): List<QuotaUsage> {
        val metrics = client.paginate(
            maxPages = 5,
            fetch = { token ->
                client.get(
                    "https://serviceusage.googleapis.com/v1beta1/projects/$projectId/services/$RC_SERVICE/consumerQuotaMetrics",
                    GoogleScopes.USAGE,
                    ConsumerQuotaMetricsResponse.serializer(),
                    listOfNotNull("view" to "BASIC", token?.let { "pageToken" to it }),
                )
            },
            items = { it.metrics },
            nextToken = { it.nextPageToken },
        )
        val minutePeaks = runCatching { peakUsage(projectId, "60s", 1) }.getOrDefault(emptyMap())
        val dayPeaks = runCatching { peakUsage(projectId, "86400s", 7) }.getOrDefault(emptyMap())
        return metrics.flatMap { m ->
            m.consumerQuotaLimits.map { limit ->
                val unit = limit.unit.orEmpty()
                val bucket = limit.quotaBuckets.firstOrNull { it.dimensions.isEmpty() } ?: limit.quotaBuckets.firstOrNull()
                val effective = bucket?.effectiveLimit?.toLongOrNull()?.takeIf { it >= 0 }
                val metricName = m.metric ?: limit.metric.orEmpty()
                QuotaUsage(
                    displayName = m.displayName ?: metricName,
                    quotaMetric = metricName,
                    unit = unit,
                    limit = effective,
                    peakUsage = if ("/min" in unit) minutePeaks[metricName] else if ("/d" in unit) dayPeaks[metricName] else null,
                )
            }
        }
    }

    /** Peak net quota usage per quota metric: sum per [alignment] window, then the max over [days]. */
    private suspend fun peakUsage(projectId: String, alignment: String, days: Int): Map<String, Double> {
        val series = timeSeries(
            projectId,
            interval(days) + listOf(
                "filter" to "metric.type=\"serviceruntime.googleapis.com/quota/rate/net_usage\" AND resource.type=\"consumer_quota\" AND resource.labels.service=\"$RC_SERVICE\"",
                "aggregation.alignmentPeriod" to alignment,
                "aggregation.perSeriesAligner" to "ALIGN_SUM",
                "aggregation.crossSeriesReducer" to "REDUCE_SUM",
                "aggregation.groupByFields" to "metric.labels.quota_metric",
            ),
        )
        return series.mapNotNull { ts ->
            val metric = ts.metric?.labels?.get("quota_metric") ?: return@mapNotNull null
            metric to (ts.points.maxOfOrNull { it.value?.number ?: 0.0 } ?: 0.0)
        }.toMap()
    }

    companion object {
        const val RC_SERVICE = "firebaseremoteconfig.googleapis.com"
    }
}

/** Which configured warning thresholds a utilization has crossed (highest first). */
object QuotaThresholds {
    fun crossed(utilization: Double?, thresholds: List<Int>): Int? {
        utilization ?: return null
        return thresholds.sortedDescending().firstOrNull { utilization * 100 >= it }
    }
}

@Suppress("unused")
private val keepListSerializer = ListSerializer(ServiceUsage.serializer())
