package app.firelens.feature.releases

import app.firelens.core.data.DataResult
import app.firelens.core.util.DateWindow
import app.firelens.core.util.VersionComparator
import app.firelens.core.util.isPlaceholderVersion
import app.firelens.feature.analytics.AnalyticsCalculations
import app.firelens.feature.analytics.AnalyticsRepository
import app.firelens.feature.analytics.ReportSpec
import app.firelens.feature.analytics.ReportTable
import app.firelens.feature.crashlytics.CrashlyticsRepository
import app.firelens.feature.crashlytics.VersionCrashStat
import app.firelens.feature.projects.ProjectContext
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable
data class VersionStat(
    val version: String,
    /** GA4 active users who used this version in the window (not installs). */
    val activeUsers: Double,
    /** Share of the summed per-version active users (a user on two versions counts twice). */
    val share: Double,
    val crashAffectedUsers: Double?,
    val crashFreeRate: Double?,
    val crashes: VersionCrashStat?,
)

@Serializable
data class ReleaseSummary(
    val versions: List<VersionStat>,
    val latestObserved: String?,
    val latestShare: Double?,
    val olderShare: Double?,
)

@Serializable
data class AdoptionTrend(val days: List<String>, val series: List<Pair<String, List<Double>>>)

data class ReleaseData(
    val summary: DataResult<ReleaseSummary>,
    val trend: DataResult<AdoptionTrend>?,
    /** Why crash-by-version data is missing (BigQuery not linked etc.), if it is. */
    val crashDataNote: String?,
)

/** Pure release math (unit-tested). */
object ReleaseCalculator {
    data class VersionRow(val version: String, val activeUsers: Double, val crashAffectedUsers: Double?, val crashFreeRate: Double?)

    fun summarize(rows: List<VersionRow>, crashStats: List<VersionCrashStat>?): ReleaseSummary {
        val real = rows.filter { !isPlaceholderVersion(it.version) && it.activeUsers > 0 }
        val total = real.sumOf { it.activeUsers }
        val crashByVersion = crashStats?.associateBy { it.version }
        val stats = real.map {
            VersionStat(
                version = it.version,
                activeUsers = it.activeUsers,
                share = if (total > 0) it.activeUsers / total else 0.0,
                crashAffectedUsers = it.crashAffectedUsers,
                crashFreeRate = it.crashFreeRate,
                crashes = crashByVersion?.get(it.version),
            )
        }.sortedWith { a, b -> VersionComparator.compare(b.version, a.version) }
        val latest = stats.firstOrNull()
        return ReleaseSummary(
            versions = stats,
            latestObserved = latest?.version,
            latestShare = latest?.share,
            olderShare = latest?.let { 1.0 - it.share },
        )
    }

    fun fromTable(table: ReportTable): List<VersionRow> {
        val vi = table.dimensionIndex("appVersion")
        val ui = table.metricIndex("activeUsers")
        val ci = table.metricIndex("crashAffectedUsers")
        val fi = table.metricIndex("crashFreeUsersRate")
        if (vi < 0 || ui < 0) return emptyList()
        return table.rows.map { r ->
            VersionRow(r.dims[vi], r.metrics[ui] ?: 0.0, r.metrics.getOrNull(ci), r.metrics.getOrNull(fi))
        }
    }

    /** Daily active users per version for the [top] versions by total users; the rest become "Other". */
    fun adoption(table: ReportTable, top: Int = 5): AdoptionTrend {
        val di = table.dimensionIndex("date")
        val vi = table.dimensionIndex("appVersion")
        val ui = table.metricIndex("activeUsers")
        if (di < 0 || vi < 0 || ui < 0) return AdoptionTrend(emptyList(), emptyList())
        val days = table.rows.map { it.dims[di] }.distinct().sorted()
        val totals = table.rows.groupBy { it.dims[vi] }.mapValues { (_, r) -> r.sumOf { it.metrics[ui] ?: 0.0 } }
        val topVersions = totals.entries.filter { !isPlaceholderVersion(it.key) }.sortedByDescending { it.value }.take(top).map { it.key }
        fun seriesFor(filter: (String) -> Boolean) = days.map { d ->
            table.rows.filter { it.dims[di] == d && filter(it.dims[vi]) }.sumOf { it.metrics[ui] ?: 0.0 }
        }
        val series = topVersions.map { v -> v to seriesFor { it == v } }.toMutableList()
        val other = seriesFor { it !in topVersions }
        if (other.any { it > 0 }) series += "Other" to other
        return AdoptionTrend(days.map { formatGaDate(it) }, series)
    }

    private fun formatGaDate(d: String) = if (d.length == 8) "${d.substring(0, 4)}-${d.substring(4, 6)}-${d.substring(6)}" else d
}

class ReleaseRepository(
    private val analytics: AnalyticsRepository,
    private val crashlytics: CrashlyticsRepository,
) {
    /** Active users per app version in the last 30 minutes (GA4 realtime), newest version first. */
    suspend fun live(ctx: ProjectContext): DataResult<List<Pair<String, Double>>> =
        analytics.realtime(ctx, listOf("appVersion")).map { table ->
            AnalyticsCalculations.topN(table, "appVersion", "activeUsers", Int.MAX_VALUE)
                .filter { !isPlaceholderVersion(it.first) }
                .sortedWith { a, b -> VersionComparator.compare(b.first, a.first) }
        }

    suspend fun load(ctx: ProjectContext, window: DateWindow, force: Boolean): ReleaseData {
        val versionsSpec = ReportSpec(
            dimensions = listOf("appVersion"),
            metrics = listOf("activeUsers", "crashAffectedUsers", "crashFreeUsersRate"),
            windows = listOf(window),
            orderByMetric = "activeUsers",
            limit = 200,
        )
        val table = analytics.report(ctx, versionsSpec, force)
        var crashNote: String? = null
        val crashStats = try {
            crashlytics.versionStats(ctx, window, force).data
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            crashNote = e.message
            null
        }
        val summary = table.map { ReleaseCalculator.summarize(ReleaseCalculator.fromTable(it), crashStats) }
        val trendSpec = ReportSpec(listOf("date", "appVersion"), listOf("activeUsers"), listOf(window), limit = 10_000)
        val trend = runCatching { analytics.report(ctx, trendSpec, force).map { ReleaseCalculator.adoption(it) } }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        return ReleaseData(summary, trend, crashNote)
    }
}
