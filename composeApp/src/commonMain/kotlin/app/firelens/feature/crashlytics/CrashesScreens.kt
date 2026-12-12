package app.firelens.feature.crashlytics

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import app.firelens.core.data.Load
import app.firelens.core.designsystem.BarItem
import app.firelens.core.designsystem.BarList
import app.firelens.core.designsystem.ChartSeries
import app.firelens.core.designsystem.ChoiceChips
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.LineChart
import app.firelens.core.designsystem.LoadSection
import app.firelens.core.designsystem.MetricCard
import app.firelens.core.designsystem.MetricGrid
import app.firelens.core.designsystem.MonoStyle
import app.firelens.core.designsystem.SectionCard
import app.firelens.core.designsystem.StatusPill
import app.firelens.core.navigation.Routes
import app.firelens.core.platform.PlatformActions
import app.firelens.core.ui.LocalNavigator
import app.firelens.core.ui.LocalSnackbar
import app.firelens.core.ui.ProjectViewModel
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.ui.rememberProblemActions
import app.firelens.core.util.DateWindow
import app.firelens.core.util.RangePreset
import app.firelens.core.util.bytesLabel
import app.firelens.core.util.compact
import app.firelens.feature.dashboard.IssueLine
import app.firelens.feature.projects.ProjectContext
import app.firelens.feature.projects.ProjectRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

class CrashesViewModel(projects: ProjectRepository, private val repo: CrashlyticsRepository) : ProjectViewModel(projects) {
    private val _range = MutableStateFlow(RangePreset.LAST_7)
    val range = _range.asStateFlow()
    private val _filter = MutableStateFlow(IssueFilter())
    val filter = _filter.asStateFlow()
    val overview = MutableStateFlow<Load<CrashOverview>>(Load.Idle)
    val issues = MutableStateFlow<Load<List<CrashIssue>>>(Load.Idle)
    private var searchJob: Job? = null

    fun setRange(r: RangePreset) {
        _range.value = r
        refresh(false)
    }

    fun setType(t: CrashType?) {
        _filter.value = _filter.value.copy(type = t)
        reloadIssues()
    }

    fun setVersion(v: String?) {
        _filter.value = _filter.value.copy(version = v)
        refresh(false)
    }

    /** Debounced so typing does not run a BigQuery query per keystroke. */
    fun setSearch(q: String) {
        _filter.value = _filter.value.copy(search = q)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(700)
            reloadIssuesNow(false)
        }
    }

    private fun reloadIssues() {
        viewModelScope.launch { reloadIssuesNow(false) }
    }

    private suspend fun reloadIssuesNow(force: Boolean) {
        val ctx = context.value ?: return
        into(issues) { repo.issues(ctx, DateWindow.of(_range.value), _filter.value, force) }
    }

    override suspend fun load(ctx: ProjectContext, force: Boolean) = coroutineScope {
        val window = DateWindow.of(_range.value)
        launch { into(overview) { repo.overview(ctx, window, _filter.value.version, force) } }
        launch { into(issues) { repo.issues(ctx, window, _filter.value, force) } }
        Unit
    }
}

@Composable
fun CrashesScreen(vm: CrashesViewModel = koinViewModel()) {
    val ctx by vm.context.collectAsState()
    val range by vm.range.collectAsState()
    val filter by vm.filter.collectAsState()
    val overview by vm.overview.collectAsState()
    val issues by vm.issues.collectAsState()
    val nav = LocalNavigator.current
    val actions = rememberProblemActions { vm.refresh() }
    var versionMenu by remember { mutableStateOf(false) }

    ScreenScaffold("Crashes", ctx, refreshing = (overview as? Load.Ready)?.refreshing == true, onRefresh = { vm.refresh() }) {
        item("range") { ChoiceChips(RangePreset.entries, range, { it.label }, vm::setRange) }
        item("overview") {
            SectionCard("Overview", subtitle = "From the Crashlytics BigQuery export (batch data, typically up to a day behind)") {
                LoadSection(overview, actions, showSync = true) { o ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricGrid {
                            MetricCard("Fatal", o.totals.fatalEvents.compact(), accent = FireLens.colors.critical)
                            MetricCard("Non-fatal", o.totals.nonFatalEvents.compact(), accent = FireLens.colors.warning)
                            MetricCard("ANR", o.totals.anrEvents.compact(), accent = FireLens.colors.info)
                            MetricCard("Affected installations", o.totals.affectedInstallations.compact(), caption = "Distinct installation_uuid")
                        }
                        LineChart(
                            listOf(
                                ChartSeries("Fatal", o.trend.map { it.fatal.toDouble() }, FireLens.colors.critical),
                                ChartSeries("Non-fatal", o.trend.map { it.nonFatal.toDouble() }, FireLens.colors.warning),
                                ChartSeries("ANR", o.trend.map { it.anr.toDouble() }, FireLens.colors.info),
                            ),
                            o.trend.map { it.day },
                            filled = false,
                        )
                        InfoNote("Table ${o.table}" + (o.bytesProcessed?.let { " · scanned ${it.bytesLabel()} (results are cached for 30 min)" } ?: ""))
                    }
                }
            }
        }
        item("filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = filter.search,
                    onValueChange = vm::setSearch,
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    placeholder = { Text("Search issue title, frame or issue ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter.type == null, { vm.setType(null) }, { Text("All types") })
                    CrashType.entries.forEach { t -> FilterChip(filter.type == t, { vm.setType(t) }, { Text(t.label) }) }
                    FilterChip(filter.version != null, { versionMenu = true }, { Text(filter.version?.let { "v$it" } ?: "All versions") })
                    DropdownMenu(versionMenu, { versionMenu = false }) {
                        DropdownMenuItem(text = { Text("All versions") }, onClick = { vm.setVersion(null); versionMenu = false })
                        issues.dataOrNull.orEmpty().flatMap { it.versions?.split(", ").orEmpty() }.distinct().sortedWith(app.firelens.core.util.VersionComparator).reversed().forEach { v ->
                            DropdownMenuItem(text = { Text(v) }, onClick = { vm.setVersion(v); versionMenu = false })
                        }
                    }
                }
            }
        }
        item("issues") {
            SectionCard("Issues", subtitle = "Grouped by Crashlytics issue ID, sorted by events") {
                LoadSection(issues, actions, skeletonLines = 6) { list ->
                    if (list.isEmpty()) Text("No issues match these filters.", style = MaterialTheme.typography.bodySmall)
                    list.forEach { issue -> IssueLine(issue) { nav.navigate(Routes.CrashIssue(Json.encodeToString(CrashIssue.serializer(), issue))) } }
                }
            }
        }
    }
}

class IssueDetailViewModel(projects: ProjectRepository, private val repo: CrashlyticsRepository) : ProjectViewModel(projects) {
    val detail = MutableStateFlow<Load<IssueDetail>>(Load.Idle)
    var issue: CrashIssue? = null
        private set
    private val _range = MutableStateFlow(RangePreset.LAST_28)
    val range = _range.asStateFlow()

    fun bind(issue: CrashIssue) {
        if (this.issue?.issueId == issue.issueId) return
        this.issue = issue
        refresh(false)
    }

    fun setRange(r: RangePreset) {
        _range.value = r
        refresh(false)
    }

    override suspend fun load(ctx: ProjectContext, force: Boolean) {
        val i = issue ?: return
        into(detail) { repo.issueDetail(ctx, DateWindow.of(_range.value), i, force) }
    }
}

@Composable
fun IssueDetailScreen(issueJson: String, vm: IssueDetailViewModel = koinViewModel(), platform: PlatformActions = koinInject()) {
    val issue = remember(issueJson) { Json.decodeFromString(CrashIssue.serializer(), issueJson) }
    androidx.compose.runtime.LaunchedEffect(issue.issueId) { vm.bind(issue) }
    val detail by vm.detail.collectAsState()
    val range by vm.range.collectAsState()
    val actions = rememberProblemActions { vm.refresh() }
    val snackbar = LocalSnackbar.current
    var selectedEvent by remember { mutableStateOf(0) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    ScreenScaffold("Issue", null, showBack = true, refreshing = (detail as? Load.Ready)?.refreshing == true, onRefresh = { vm.refresh() }) {
        item("header") {
            SectionCard(issue.title, subtitle = issue.subtitle) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(CrashType.parse(issue.type)?.label ?: issue.type.orEmpty(), FireLens.colors.critical)
                    Text("${issue.events.compact()} events · ${issue.affectedInstallations.compact()} installations", style = MaterialTheme.typography.bodySmall)
                }
                Text("Issue ID ${issue.issueId}", style = MonoStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOfNotNull(issue.firstSeen?.let { "First seen $it" }, issue.lastSeen?.let { "Last seen $it" }, issue.versions?.let { "Versions: $it" }).forEach {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item("range") { ChoiceChips(RangePreset.entries, range, { it.label }, vm::setRange) }
        item("detail") {
            LoadSection(detail, actions, skeletonLines = 8, showSync = true) { d ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (d.breakdowns.isNotEmpty()) {
                        listOf("device" to "Devices", "os" to "OS versions", "version" to "App versions").forEach { (kind, title) ->
                            val rows = d.breakdowns.filter { it.kind == kind }
                            if (rows.isNotEmpty()) SectionCard(title) { BarList(rows.map { BarItem(it.label, it.count.toDouble()) }) }
                        }
                    }
                    if (d.events.isEmpty()) {
                        Text("No events for this issue in the selected range.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            d.events.forEachIndexed { i, e ->
                                FilterChip(selectedEvent == i, { selectedEvent = i }, { Text(e.timestamp?.take(16)?.replace('T', ' ') ?: "Event ${i + 1}") })
                            }
                        }
                        val e = d.events[selectedEvent.coerceIn(0, d.events.lastIndex)]
                        SectionCard(
                            "Event",
                            subtitle = listOfNotNull(
                                e.appVersion?.let { "v$it" + (e.buildVersion?.let { b -> " ($b)" } ?: "") },
                                listOfNotNull(e.manufacturer, e.model).joinToString(" ").ifBlank { null },
                                e.osVersion?.let { "OS $it" },
                                e.processState?.lowercase(),
                            ).joinToString(" · "),
                            action = {
                                IconButton(onClick = {
                                    platform.copyToClipboard("Stack trace", e.stackTraceText())
                                    scope.launch { snackbar.showSnackbar("Stack trace copied") }
                                }) { Icon(Icons.Default.ContentCopy, "Copy stack trace") }
                            },
                        ) {
                            if (e.sections.isEmpty()) Text("No stack trace captured for this event.", style = MaterialTheme.typography.bodySmall)
                            e.sections.forEach { s ->
                                Text(s.title, style = MaterialTheme.typography.titleSmall, color = if (s.blamed) FireLens.colors.critical else MaterialTheme.colorScheme.onSurface)
                                Column(Modifier.horizontalScroll(rememberScrollState())) {
                                    s.frames.forEach { f ->
                                        val text = "at ${f.symbol ?: "<unknown>"}" + (f.file?.let { " ($it${f.line?.let { l -> ":$l" } ?: ""})" } ?: f.library?.let { " [$it]" } ?: "")
                                        Text(
                                            text,
                                            style = MonoStyle.copy(
                                                fontWeight = if (f.blamed == true) FontWeight.Bold else FontWeight.Normal,
                                                color = if (f.blamed == true) FireLens.colors.critical else if (f.owner == "DEVELOPER") MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                            ),
                                            softWrap = false,
                                        )
                                    }
                                }
                                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}
