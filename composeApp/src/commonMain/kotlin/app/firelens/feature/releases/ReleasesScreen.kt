package app.firelens.feature.releases

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.firelens.core.data.DataResult
import app.firelens.core.data.Load
import app.firelens.core.designsystem.BarItem
import app.firelens.core.designsystem.BarList
import app.firelens.core.designsystem.ChartSeries
import app.firelens.core.designsystem.ChoiceChips
import app.firelens.core.designsystem.DonutChart
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.HeroMetric
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.LiveIndicator
import app.firelens.core.designsystem.StatusPill
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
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
import app.firelens.core.util.percent
import app.firelens.feature.projects.ProjectContext
import app.firelens.feature.projects.ProjectRepository
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.asStateFlow
import org.koin.compose.viewmodel.koinViewModel

class ReleasesViewModel(projects: ProjectRepository, private val repo: ReleaseRepository) : ProjectViewModel(projects) {
    private val _range = MutableStateFlow(RangePreset.LAST_28)
    val range = _range.asStateFlow()
    val summary = MutableStateFlow<Load<ReleaseSummary>>(Load.Idle)
    val trend = MutableStateFlow<Load<AdoptionTrend>>(Load.Idle)
    val live = MutableStateFlow<Load<List<Pair<String, Double>>>>(Load.Idle)
    private val _crashNote = MutableStateFlow<String?>(null)
    val crashNote = _crashNote.asStateFlow()
    private val _compare = MutableStateFlow<List<String>>(emptyList())
    val compare = _compare.asStateFlow()

    fun setRange(r: RangePreset) {
        _range.value = r
        refresh(false)
    }

    fun toggleCompare(version: String) {
        val cur = _compare.value
        _compare.value = when {
            version in cur -> cur - version
            cur.size >= 2 -> listOf(cur.last(), version)
            else -> cur + version
        }
    }

    override suspend fun load(ctx: ProjectContext, force: Boolean) = coroutineScope {
        launch { into(live) { repo.live(ctx) } }
        loadReports(ctx, force)
    }

    private suspend fun loadReports(ctx: ProjectContext, force: Boolean) {
        var data: ReleaseData? = null
        into(summary) { repo.load(ctx, DateWindow.of(_range.value), force).also { data = it }.summary }
        _crashNote.value = data?.crashDataNote
        trend.value = data?.trend?.let { Load.Ready(it) } ?: (summary.value as? Load.Problem) ?: Load.Ready(DataResult(AdoptionTrend(emptyList(), emptyList()), 0, true))
        if (_compare.value.isEmpty()) {
            _compare.value = summary.value.dataOrNull?.versions?.take(2)?.map { it.version }.orEmpty()
        }
    }
}

@Composable
fun ReleasesScreen(vm: ReleasesViewModel = koinViewModel()) {
    val ctx by vm.context.collectAsState()
    val range by vm.range.collectAsState()
    val summary by vm.summary.collectAsState()
    val trend by vm.trend.collectAsState()
    val live by vm.live.collectAsState()
    val crashNote by vm.crashNote.collectAsState()
    val compare by vm.compare.collectAsState()
    val actions = rememberProblemActions { vm.refresh() }
    val colors = FireLens.colors.chart

    ScreenScaffold("Releases", ctx, refreshing = (summary as? Load.Ready)?.refreshing == true, onRefresh = { vm.refresh() }) {
        item("range") { ChoiceChips(RangePreset.entries, range, { it.label }, vm::setRange) }
        item("live") {
            SectionCard("Live now", subtitle = "Active users per version, last 30 minutes", action = { LiveIndicator() }) {
                LoadSection(live, actions) { versions ->
                    if (versions.isEmpty()) {
                        Text("No activity in the last 30 minutes.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        BarList(versions.mapIndexed { i, (v, users) -> BarItem(v, users, color = colors[i % colors.size]) })
                    }
                }
            }
        }
        item("summary") {
            LoadSection(summary, actions, showSync = true) { s ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HeroMetric(
                        label = "Latest observed version",
                        value = s.latestObserved?.let { "v$it" },
                        footnote = "Highest version seen in Analytics · ${range.label}",
                        unavailableReason = "No version data in Analytics yet",
                    )
                    MetricGrid {
                        MetricCard("Latest adoption", s.latestShare?.percent(1), icon = Icons.Default.NewReleases, caption = "Share of active users", unavailableReason = "No data")
                        MetricCard("Older versions", s.olderShare?.percent(1), accent = FireLens.colors.chart[1], unavailableReason = "No data")
                        MetricCard("Versions in use", s.versions.size.toString(), accent = FireLens.colors.chart[2])
                    }
                    InfoNote("Distribution is based on GA4 active users per app version in the selected range: not installs, and not store publication. A user who updated is counted under both versions.")
                    if (s.versions.isNotEmpty()) {
                        SectionCard("Version distribution") {
                            val top = s.versions.sortedByDescending { it.activeUsers }.take(6)
                            val rest = s.versions.sortedByDescending { it.activeUsers }.drop(6).sumOf { it.activeUsers }
                            DonutChart(
                                top.map { it.version to it.activeUsers } + listOfNotNull(if (rest > 0) "Other" to rest else null),
                                colors,
                                centerLabel = s.latestObserved ?: "",
                            )
                        }
                    }
                }
            }
        }
        item("trend") {
            SectionCard("Adoption trend", subtitle = "Daily active users per version (top 5)") {
                LoadSection(trend, actions) { t ->
                    LineChart(t.series.mapIndexed { i, (name, values) -> ChartSeries(name, values, colors[i % colors.size]) }, t.days, filled = false)
                }
            }
        }
        item("stability") {
            SectionCard("Release stability", subtitle = "Per version: GA4 crash-free users and Crashlytics export events") {
                crashNote?.let { InfoNote("Crash counts per version unavailable: $it") }
                LoadSection(summary, actions) { s ->
                    Column {
                        if (s.versions.isEmpty()) Text("No versions in this period.", style = MaterialTheme.typography.bodySmall)
                        s.versions.forEachIndexed { i, v ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                VersionBadge(v.version, colors[i % colors.size])
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("v${v.version}", style = MaterialTheme.typography.titleSmall)
                                    Text("${v.activeUsers.compact()} users · ${v.share.percent(1)} share", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    v.crashes?.let { c -> Text("${c.fatal} fatal · ${c.nonFatal} non-fatal · ${c.anr} ANR", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                        ?: v.crashAffectedUsers?.let { Text("${it.compact()} crash-affected users", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                }
                                val rate = v.crashFreeRate
                                StatusPill(
                                    rate?.let { "${it.percent(1)} crash-free" } ?: "Crash-free n/a",
                                    when {
                                        rate == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                        rate < 0.99 -> FireLens.colors.critical
                                        else -> FireLens.colors.success
                                    },
                                )
                            }
                            if (i < s.versions.lastIndex) HorizontalDivider(color = FireLens.colors.hairline)
                        }
                    }
                }
            }
        }
        item("compare") {
            SectionCard("Compare releases", subtitle = "Select two versions") {
                val versions = summary.dataOrNull?.versions.orEmpty()
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    versions.take(15).forEach { v -> FilterChip(v.version in compare, { vm.toggleCompare(v.version) }, { Text(v.version) }) }
                }
                val picked = versions.filter { it.version in compare }
                if (picked.size == 2) {
                    val (a, b) = picked
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                        CompareRow("Active users", a.version, a.activeUsers, b.version, b.activeUsers)
                        CompareRow("Crash-affected users", a.version, a.crashAffectedUsers, b.version, b.crashAffectedUsers)
                        CompareRow("Fatal events", a.version, a.crashes?.fatal?.toDouble(), b.version, b.crashes?.fatal?.toDouble())
                        CompareRow("Non-fatal events", a.version, a.crashes?.nonFatal?.toDouble(), b.version, b.crashes?.nonFatal?.toDouble())
                        Text(
                            "Crash-free users: v${a.version} ${a.crashFreeRate?.percent(2) ?: "n/a"} vs v${b.version} ${b.crashFreeRate?.percent(2) ?: "n/a"}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                } else {
                    Text("Pick two versions to compare.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun CompareRow(label: String, va: String, a: Double?, vb: String, b: Double?) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        if (a == null && b == null) {
            Text("Unavailable", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            BarList(listOfNotNull(a?.let { BarItem("v$va", it) }, b?.let { BarItem("v$vb", it, color = FireLens.colors.chart[1]) }))
        }
    }
}

@Composable
private fun VersionBadge(version: String, color: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.layout.Box(
        Modifier.size(40.dp).clip(MaterialTheme.shapes.small).background(color.copy(alpha = 0.14f)),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Text(version.split('.').take(2).joinToString("."), style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
    }
}
