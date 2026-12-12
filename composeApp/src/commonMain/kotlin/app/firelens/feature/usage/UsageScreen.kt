package app.firelens.feature.usage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import app.firelens.core.data.AlertSettings
import app.firelens.core.data.DataResult
import app.firelens.core.data.Load
import app.firelens.core.data.Preferences
import app.firelens.core.designsystem.BarItem
import app.firelens.core.designsystem.BarList
import app.firelens.core.designsystem.ChartSeries
import app.firelens.core.designsystem.ChoiceChips
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.LineChart
import app.firelens.core.designsystem.LoadSection
import app.firelens.core.designsystem.SectionCard
import app.firelens.core.designsystem.StatusPill
import app.firelens.core.designsystem.UtilizationBar
import app.firelens.core.platform.PlatformActions
import app.firelens.core.ui.ProjectViewModel
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.ui.rememberProblemActions
import app.firelens.core.util.compact
import app.firelens.core.util.formatRelative
import app.firelens.core.util.percent
import app.firelens.feature.analytics.AnalyticsRepository
import app.firelens.feature.analytics.PropertyQuota
import app.firelens.feature.projects.ProjectContext
import app.firelens.feature.projects.ProjectRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

class UsageViewModel(
    projects: ProjectRepository,
    private val repo: UsageRepository,
    private val analytics: AnalyticsRepository,
    prefs: Preferences,
) : ProjectViewModel(projects) {
    private val _days = MutableStateFlow(7)
    val days = _days.asStateFlow()
    val usage = MutableStateFlow<Load<UsageSnapshot>>(Load.Idle)
    val gaQuota = MutableStateFlow<Load<PropertyQuota>>(Load.Idle)
    val settings = prefs.observeAlertSettings().stateIn(viewModelScope, SharingStarted.Eagerly, AlertSettings())

    fun setDays(d: Int) {
        _days.value = d
        refresh(false)
    }

    override suspend fun load(ctx: ProjectContext, force: Boolean) {
        into(gaQuota) {
            val q = analytics.lastQuota(ctx) ?: throw IllegalStateException("Open Overview or Analytics once so that a GA4 report returns quota information.")
            DataResult(q.first, q.second, fromCache = true)
        }
        into(usage) { repo.load(ctx, _days.value, force) }
    }
}

@Composable
fun UsageScreen(vm: UsageViewModel = koinViewModel(), platform: PlatformActions = koinInject()) {
    val ctx by vm.context.collectAsState()
    val days by vm.days.collectAsState()
    val usage by vm.usage.collectAsState()
    val gaQuota by vm.gaQuota.collectAsState()
    val settings by vm.settings.collectAsState()
    val actions = rememberProblemActions { vm.refresh() }

    ScreenScaffold("Usage & quotas", ctx, showBack = true, refreshing = (usage as? Load.Ready)?.refreshing == true, onRefresh = { vm.refresh() }) {
        item("days") { ChoiceChips(listOf(7, 30), days, { "$it days" }, vm::setDays) }
        item("rcfetch") {
            SectionCard("Remote Config client fetches", subtitle = "Console fetch usage") {
                Text("Unavailable via public APIs", style = MaterialTheme.typography.titleSmall)
                InfoNote("Firebase does not expose the console's Remote Config fetch counts through an official API. FireLens shows API request telemetry from Cloud Monitoring below; check the Firebase console for authoritative fetch figures.")
                ctx?.let { c ->
                    OutlinedButton(onClick = { platform.openUrl("https://console.firebase.google.com/project/${c.projectId}/config") }) { Text("Open Firebase console") }
                }
            }
        }
        item("ga") {
            SectionCard("Google Analytics Data API quota", subtitle = "Property tokens reported with the most recent report") {
                LoadSection(gaQuota, actions) { q ->
                    (gaQuota as? Load.Ready)?.let { Text("Reported ${formatRelative(it.result.fetchedAt)}", style = MaterialTheme.typography.labelSmall) }
                    listOfNotNull(
                        q.tokensPerDay?.let { "Tokens per day" to it },
                        q.tokensPerHour?.let { "Tokens per hour" to it },
                        q.tokensPerProjectPerHour?.let { "Tokens per project per hour" to it },
                        q.concurrentRequests?.let { "Concurrent requests" to it },
                    ).forEach { (label, s) ->
                        QuotaLine(label, s.consumed.toDouble(), s.limit, s.utilization, settings.quotaThresholds)
                    }
                }
            }
        }
        item("services") {
            SectionCard("API requests by service", subtitle = "Cloud Monitoring · serviceruntime api/request_count") {
                LoadSection(usage, actions, showSync = true) { u ->
                    if (u.services.isEmpty()) Text("No API request data reported for this project in the period.", style = MaterialTheme.typography.bodySmall)
                    BarList(u.services.take(12).map { BarItem(it.service.removeSuffix(".googleapis.com"), it.total) })
                    u.services.firstOrNull { it.service == UsageRepository.RC_SERVICE }?.let { rc ->
                        Text("Remote Config API requests per day", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                        LineChart(listOf(ChartSeries("Requests", rc.daily.map { it.count }, FireLens.colors.chart[0])), rc.daily.map { it.day })
                    }
                    if (u.remoteConfigMethods.isNotEmpty()) {
                        Text("Remote Config requests by method", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                        BarList(u.remoteConfigMethods.map { BarItem(it.method, it.total) })
                    }
                }
            }
        }
        item("quotas") {
            SectionCard("Remote Config API quotas", subtitle = "Service Usage limits vs peak observed usage (Cloud Monitoring)") {
                LoadSection(usage, actions) { u ->
                    u.quotaError?.let { InfoNote("Quota limits unavailable: $it") }
                    if (u.remoteConfigQuotas.isEmpty() && u.quotaError == null) Text("No quota metrics reported.", style = MaterialTheme.typography.bodySmall)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        u.remoteConfigQuotas.forEach { q ->
                            QuotaLine("${q.displayName} (${q.window})", q.peakUsage, q.limit, q.utilization, settings.quotaThresholds)
                            HorizontalDivider()
                        }
                    }
                    InfoNote("Peak usage is the highest per-minute (or per-day) total in the last 1 (or 7) days. Data appears with a few minutes' delay; no polling happens in the background.")
                }
            }
        }
    }
}

@Composable
private fun QuotaLine(label: String, used: Double?, limit: Long?, utilization: Double?, thresholds: List<Int>) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Row {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            QuotaThresholds.crossed(utilization, thresholds)?.let { t ->
                StatusPill("≥$t%", if (t >= 95) FireLens.colors.critical else FireLens.colors.warning)
            }
        }
        val text = buildString {
            append(used?.compact() ?: "usage n/a")
            append(" / ")
            append(limit?.compact() ?: "no limit reported")
            utilization?.let { append(" · ").append(it.percent(1)) }
            if (limit != null && used != null) append(" · ${(limit - used).coerceAtLeast(0.0).compact()} remaining")
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        utilization?.let { UtilizationBar(it, Modifier.padding(top = 4.dp)) }
    }
}
