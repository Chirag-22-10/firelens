package app.firelens.feature.analytics

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import app.firelens.core.data.DataResult
import app.firelens.core.data.Load
import app.firelens.core.designsystem.BarItem
import app.firelens.core.designsystem.BarList
import app.firelens.core.designsystem.ChartSeries
import app.firelens.core.designsystem.ChoiceChips
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.LiveIndicator
import androidx.compose.foundation.layout.padding
import app.firelens.core.designsystem.LineChart
import app.firelens.core.designsystem.LoadSection
import app.firelens.core.designsystem.MetricCard
import app.firelens.core.designsystem.MetricGrid
import app.firelens.core.designsystem.SectionCard
import app.firelens.core.ui.ProjectViewModel
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.ui.rememberProblemActions
import app.firelens.core.util.DateWindow
import app.firelens.core.util.RangePreset
import app.firelens.core.util.compact
import app.firelens.core.util.oneDecimal
import app.firelens.core.util.percent
import app.firelens.feature.projects.ProjectContext
import app.firelens.feature.projects.ProjectRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AnalyticsSummary(
    val current: Map<String, Double?>,
    val previous: Map<String, Double?>,
    val newUsers: Double?,
    val returningUsers: Double?,
    val binding: PropertyBinding,
)

data class RealtimeData(
    val activeUsers: Double,
    val perMinute: List<Double>,
    val versions: List<Pair<String, Double>>,
    val events: List<Pair<String, Double>>,
)

data class TrendData(val days: List<String>, val current: List<Double>, val previous: List<Double>)

class AnalyticsViewModel(projects: ProjectRepository, private val repo: AnalyticsRepository) : ProjectViewModel(projects) {
    private val _range = MutableStateFlow(RangePreset.LAST_28)
    val range = _range.asStateFlow()
    private val _compare = MutableStateFlow(true)
    val compare = _compare.asStateFlow()
    private val _dimension = MutableStateFlow(BREAKDOWN_DIMENSIONS.first())
    val dimension = _dimension.asStateFlow()
    private val _metric = MutableStateFlow(BREAKDOWN_METRICS.first())
    val metric = _metric.asStateFlow()

    val summary = MutableStateFlow<Load<AnalyticsSummary>>(Load.Idle)
    val trend = MutableStateFlow<Load<TrendData>>(Load.Idle)
    val breakdown = MutableStateFlow<Load<List<Pair<String, Double>>>>(Load.Idle)
    val realtime = MutableStateFlow<Load<RealtimeData>>(Load.Idle)

    fun setRange(r: RangePreset) { _range.value = r; refresh(false) }
    fun setCompare(c: Boolean) { _compare.value = c; refresh(false) }
    fun setDimension(d: Pair<String, String>) { _dimension.value = d; reloadBreakdown() }
    fun setMetric(m: Pair<String, String>) { _metric.value = m; reloadBreakdown() }

    private fun reloadBreakdown() {
        val ctx = context.value ?: return
        viewModelScope.launch { loadBreakdown(ctx, false) }
    }

    override suspend fun load(ctx: ProjectContext, force: Boolean) = coroutineScope {
        val window = DateWindow.of(_range.value)
        val windows = if (_compare.value) listOf(window, window.previous()) else listOf(window)
        launch {
            into(summary) {
                val totals = repo.report(ctx, ReportSpec(emptyList(), SUMMARY_METRICS, windows), force)
                val nvr = repo.report(ctx, ReportSpec(listOf("newVsReturning"), listOf("activeUsers"), listOf(window)), force).data
                val (n, r) = AnalyticsCalculations.newVsReturning(nvr)
                val binding = repo.binding(ctx)
                totals.map { t ->
                    AnalyticsSummary(
                        current = SUMMARY_METRICS.associateWith { AnalyticsCalculations.forRange(t, "range_0", it) },
                        previous = if (_compare.value) SUMMARY_METRICS.associateWith { AnalyticsCalculations.forRange(t, "range_1", it) } else emptyMap(),
                        newUsers = n,
                        returningUsers = r,
                        binding = binding,
                    )
                }
            }
        }
        launch {
            into(trend) {
                val cur = repo.report(ctx, ReportSpec(listOf("date"), listOf("activeUsers"), listOf(window), orderByDimension = "date", descending = false), force)
                val prev = if (_compare.value) {
                    repo.report(ctx, ReportSpec(listOf("date"), listOf("activeUsers"), listOf(window.previous()), orderByDimension = "date", descending = false), force).data
                } else null
                cur.map { c ->
                    val pts = c.rows.sortedBy { it.dims[0] }
                    TrendData(
                        days = pts.map { it.dims[0].let { d -> if (d.length == 8) "${d.substring(4, 6)}-${d.substring(6)}" else d } },
                        current = pts.map { it.metrics[0] ?: 0.0 },
                        previous = prev?.rows?.sortedBy { it.dims[0] }?.map { it.metrics[0] ?: 0.0 }.orEmpty(),
                    )
                }
            }
        }
        launch { loadBreakdown(ctx, force) }
        launch {
            into(realtime) {
                coroutineScope {
                    val total = async { repo.realtime(ctx, emptyList()) }
                    val minutes = async { repo.realtime(ctx, listOf("minutesAgo")) }
                    val versions = async { repo.realtime(ctx, listOf("appVersion")) }
                    val events = async { repo.realtime(ctx, listOf("eventName"), listOf("eventCount")) }
                    val t = total.await()
                    val v = versions.await().data
                    val e = events.await().data
                    val m = minutes.await().data
                    t.map {
                        RealtimeData(
                            activeUsers = it.single("activeUsers") ?: 0.0,
                            perMinute = AnalyticsCalculations.perMinute(m),
                            versions = AnalyticsCalculations.topN(v, "appVersion", "activeUsers", 8),
                            events = AnalyticsCalculations.topN(e, "eventName", "eventCount", 8),
                        )
                    }
                }
            }
        }
        Unit
    }

    private suspend fun loadBreakdown(ctx: ProjectContext, force: Boolean) {
        val dim = _dimension.value.first
        val met = _metric.value.first
        into(breakdown) {
            // Validate the dimension/metric pair before spending report quota on it.
            val incompatible = repo.incompatibleFields(ctx, listOf(dim), listOf(met))
            require(incompatible.isEmpty()) { "${_dimension.value.second} cannot be combined with ${_metric.value.second} (${incompatible.joinToString()})." }
            repo.report(ctx, ReportSpec(listOf(dim), listOf(met), listOf(DateWindow.of(_range.value)), orderByMetric = met, limit = 250), force)
                .map { AnalyticsCalculations.topN(it, dim, met, 12) }
        }
    }

    companion object {
        val SUMMARY_METRICS = listOf("activeUsers", "newUsers", "sessions", "engagedSessions", "engagementRate", "averageSessionDuration", "eventCount", "userEngagementDuration")
        val BREAKDOWN_DIMENSIONS = listOf(
            "eventName" to "Event",
            "platform" to "Platform",
            "operatingSystem" to "OS",
            "operatingSystemVersion" to "OS version",
            "deviceCategory" to "Device category",
            "mobileDeviceModel" to "Device model",
            "appVersion" to "App version",
            "country" to "Country",
            "city" to "City",
        )
        val BREAKDOWN_METRICS = listOf(
            "activeUsers" to "Active users",
            "eventCount" to "Event count",
            "sessions" to "Sessions",
            "newUsers" to "New users",
            "engagedSessions" to "Engaged sessions",
        )
    }
}

@Composable
fun AnalyticsScreen(vm: AnalyticsViewModel = org.koin.compose.viewmodel.koinViewModel()) {
    val ctx by vm.context.collectAsState()
    val range by vm.range.collectAsState()
    val compare by vm.compare.collectAsState()
    val summary by vm.summary.collectAsState()
    val trend by vm.trend.collectAsState()
    val breakdown by vm.breakdown.collectAsState()
    val realtime by vm.realtime.collectAsState()
    val dimension by vm.dimension.collectAsState()
    val metric by vm.metric.collectAsState()
    val actions = rememberProblemActions { vm.refresh() }

    ScreenScaffold("Analytics", ctx, showBack = true, refreshing = (summary as? Load.Ready)?.refreshing == true, onRefresh = { vm.refresh() }) {
        item("controls") {
            ChoiceChips(RangePreset.entries, range, { it.label }, vm::setRange)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Compare with previous period", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(compare, vm::setCompare)
            }
        }
        item("realtime") {
            SectionCard("Realtime", subtitle = "Last 30 minutes · updates within seconds", action = { LiveIndicator() }) {
                LoadSection(realtime, actions) { r ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(r.activeUsers.compact(), style = MaterialTheme.typography.displaySmall)
                            Spacer(Modifier.width(8.dp))
                            Text("active users", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
                        }
                        LineChart(
                            listOf(ChartSeries("Active users", r.perMinute, FireLens.colors.chart[0])),
                            r.perMinute.indices.map { i -> (r.perMinute.size - 1 - i).let { if (it == 0) "now" else "-${it}m" } },
                            height = 120,
                        )
                        if (r.versions.isNotEmpty()) {
                            Text("Users by app version", style = MaterialTheme.typography.labelLarge)
                            BarList(r.versions.map { BarItem(it.first.ifBlank { "(not set)" }, it.second) })
                        }
                        if (r.events.isNotEmpty()) {
                            Text("Top events", style = MaterialTheme.typography.labelLarge)
                            BarList(r.events.map { BarItem(it.first, it.second) })
                        }
                        if (r.activeUsers == 0.0) {
                            InfoNote("No activity in the last 30 minutes. Open the monitored app to see it appear here.")
                        }
                    }
                }
            }
        }
        item("summary") {
            LoadSection(summary, actions, showSync = true) { s ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    InfoNote("Property ${s.binding.propertyId}${s.binding.propertyName?.let { " ($it)" } ?: ""}" + if (s.binding.streamId != null) " · filtered to the selected app's data stream" else " · all data streams")
                    fun change(m: String) = if (compare) AnalyticsCalculations.percentChange(s.current[m], s.previous[m]) else null
                    MetricGrid {
                        MetricCard("Active users", s.current["activeUsers"]?.compact(), icon = Icons.Default.Group, change = change("activeUsers"))
                        MetricCard("New users", s.current["newUsers"]?.compact(), icon = Icons.Default.PersonAdd, change = change("newUsers"))
                        MetricCard("Returning users", s.returningUsers?.compact(), icon = Icons.Default.Repeat, unavailableReason = "Not reported")
                        MetricCard("Sessions", s.current["sessions"]?.compact(), icon = Icons.Default.TouchApp, change = change("sessions"))
                        MetricCard("Engagement rate", s.current["engagementRate"]?.percent(1), change = change("engagementRate"))
                        MetricCard("Avg. session", s.current["averageSessionDuration"]?.let { "${(it / 60).oneDecimal()} min" }, icon = Icons.Default.Timer, change = change("averageSessionDuration"))
                        MetricCard("Events", s.current["eventCount"]?.compact(), icon = Icons.Default.Event, change = change("eventCount"))
                    }
                }
            }
        }
        item("trend") {
            SectionCard("Active users trend", subtitle = if (compare) "Dashed line: previous period" else null) {
                LoadSection(trend, actions) { t ->
                    LineChart(
                        listOfNotNull(
                            ChartSeries("Current", t.current, FireLens.colors.chart[0]),
                            t.previous.takeIf { compare && it.isNotEmpty() }?.let { ChartSeries("Previous", it, FireLens.colors.chart[1], dashed = true) },
                        ),
                        t.days,
                        filled = !compare,
                    )
                }
            }
        }
        item("breakdown") {
            SectionCard("Breakdown", subtitle = "${metric.second} by ${dimension.second}") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnalyticsViewModel.BREAKDOWN_DIMENSIONS.forEach { d -> FilterChip(d == dimension, { vm.setDimension(d) }, { Text(d.second) }) }
                }
                Spacer(Modifier.width(8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnalyticsViewModel.BREAKDOWN_METRICS.forEach { m -> FilterChip(m == metric, { vm.setMetric(m) }, { Text(m.second) }) }
                }
                LoadSection(breakdown, actions) { rows ->
                    if (rows.isEmpty()) Text("No data", style = MaterialTheme.typography.bodySmall)
                    BarList(rows.map { BarItem(it.first.ifBlank { "(not set)" }, it.second) })
                }
            }
        }
    }
}

@Suppress("unused")
private val keepDataResult: DataResult<Unit>? = null
