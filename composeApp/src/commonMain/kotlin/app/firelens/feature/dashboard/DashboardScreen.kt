package app.firelens.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.firelens.core.data.Load
import app.firelens.core.designsystem.ChartSeries
import app.firelens.core.designsystem.ChoiceChips
import app.firelens.core.designsystem.FireLens
import app.firelens.core.designsystem.HeroMetric
import app.firelens.core.designsystem.InfoNote
import app.firelens.core.designsystem.LineChart
import app.firelens.core.designsystem.ListRow
import app.firelens.core.designsystem.LoadSection
import app.firelens.core.designsystem.MetricCard
import app.firelens.core.designsystem.MetricGrid
import app.firelens.core.designsystem.ProblemCard
import app.firelens.core.designsystem.SectionCard
import app.firelens.core.designsystem.StatusPill
import app.firelens.core.designsystem.SyncStatus
import app.firelens.core.designsystem.UtilizationBar
import app.firelens.core.navigation.Routes
import app.firelens.core.ui.LocalNavigator
import app.firelens.core.ui.ScreenScaffold
import app.firelens.core.ui.rememberProblemActions
import app.firelens.core.util.RangePreset
import app.firelens.core.util.compact
import app.firelens.core.util.formatDateTime
import app.firelens.core.util.formatRelative
import app.firelens.core.util.parseRfc3339
import app.firelens.core.util.percent
import app.firelens.feature.analytics.AnalyticsCalculations
import app.firelens.feature.crashlytics.CrashIssue
import app.firelens.feature.crashlytics.CrashType
import kotlinx.serialization.json.Json
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun DashboardScreen(vm: DashboardViewModel = koinViewModel()) {
    val ctx by vm.context.collectAsState()
    val range by vm.range.collectAsState()
    val ga by vm.ga.collectAsState()
    val crashes by vm.crashes.collectAsState()
    val issues by vm.issues.collectAsState()
    val release by vm.release.collectAsState()
    val rc by vm.rc.collectAsState()
    val quota by vm.quota.collectAsState()
    val nav = LocalNavigator.current
    val actions = rememberProblemActions { vm.refresh() }
    val refreshing = listOf(ga, crashes, release).any { it is Load.Ready && it.refreshing }

    ScreenScaffold("Overview", ctx, refreshing = refreshing, onRefresh = { vm.refresh() }) {
        item("range") {
            ChoiceChips(RangePreset.entries, range, { it.label }, vm::setRange)
        }

        item("hero") {
            LoadSection(ga, actions, showSync = true) { g ->
                HeroMetric(
                    label = "Active users · ${range.label}",
                    value = g.activeUsers?.compact(),
                    change = AnalyticsCalculations.percentChange(g.activeUsers, g.previousActiveUsers),
                    trend = g.trendUsers,
                    footnote = "Google Analytics 4" + if (!g.filteredToApp && ctx?.app != null) " · whole property (no stream mapped to this app)" else "",
                    unavailableReason = "Not reported by Analytics for this period",
                )
            }
        }

        if (ga !is Load.Problem) item("users") {
            SectionCard("Audience", subtitle = "Google Analytics 4") {
                LoadSection(ga, actions) { g ->
                    MetricGrid {
                        MetricCard("Daily active", g.dau?.compact(), icon = Icons.Default.People, caption = "Last day in range", unavailableReason = "Not reported")
                        MetricCard("Weekly active", g.wau?.compact(), icon = Icons.Default.Group, accent = FireLens.colors.chart[1], unavailableReason = "Not reported")
                        MetricCard("Monthly active", g.mau?.compact(), icon = Icons.Default.Group, accent = FireLens.colors.chart[2], caption = "28 days", unavailableReason = "Not reported")
                        MetricCard("New users", g.newUsers?.compact(), icon = Icons.Default.PersonAdd, accent = FireLens.colors.chart[3], unavailableReason = "Not reported")
                    }
                }
            }
        }

        item("stability") {
            SectionCard("Stability", subtitle = "Crashlytics BigQuery export (batch, typically up to a day behind) and GA4") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val g = ga.dataOrNull
                    when (val c = crashes) {
                        is Load.Problem -> ProblemCard(c.problem, actions)
                        is Load.Ready -> SyncStatus(c.result, c.refreshing)
                        else -> Unit
                    }
                    val totals = crashes.dataOrNull?.totals
                    val crashReason = if (crashes is Load.Problem) "Crashlytics export not available" else "Loading"
                    MetricGrid {
                        MetricCard("Total crash events", totals?.totalEvents?.compact(), icon = Icons.Default.BugReport, accent = FireLens.colors.critical, unavailableReason = crashReason)
                        MetricCard("Fatal crashes", totals?.fatalEvents?.compact(), icon = Icons.Default.Warning, accent = FireLens.colors.critical, unavailableReason = crashReason)
                        MetricCard("Non-fatal", totals?.nonFatalEvents?.compact(), icon = Icons.Default.BugReport, accent = FireLens.colors.warning, unavailableReason = crashReason)
                        MetricCard(
                            "ANRs",
                            totals?.anrEvents?.compact(),
                            icon = Icons.Default.HourglassBottom,
                            accent = FireLens.colors.warning,
                            unavailableReason = if (ctx?.app?.appPlatform == app.firelens.feature.projects.AppPlatform.IOS) "Android only" else crashReason,
                        )
                        MetricCard("Affected installations", totals?.affectedInstallations?.compact(), icon = Icons.Default.People, caption = "Distinct installation IDs", unavailableReason = crashReason)
                        MetricCard(
                            "Crash-free users",
                            g?.crashFreeUsersRate?.percent(2),
                            icon = Icons.Default.Shield,
                            accent = FireLens.colors.success,
                            caption = "GA4 · fatal crashes",
                            unavailableReason = if (ga is Load.Problem) "Analytics unavailable" else "Not reported by GA4 for this property",
                        )
                        MetricCard("Crash-free sessions", null, icon = Icons.Default.Shield, unavailableReason = "Not exposed by any public API (Firebase console only)")
                    }
                    crashes.dataOrNull?.trend?.takeIf { it.isNotEmpty() }?.let { trend ->
                        LineChart(
                            listOf(
                                ChartSeries("Fatal", trend.map { it.fatal.toDouble() }, FireLens.colors.critical),
                                ChartSeries("Non-fatal", trend.map { it.nonFatal.toDouble() }, FireLens.colors.warning),
                                ChartSeries("ANR", trend.map { it.anr.toDouble() }, FireLens.colors.info),
                            ),
                            trend.map { it.day },
                            filled = false,
                        )
                    }
                }
            }
        }

        item("issues") {
            SectionCard("Recent critical issues", subtitle = "Top issues by events in range") {
                LoadSection(issues, actions, skeletonLines = 4) { list ->
                    if (list.isEmpty()) Text("No crash issues in this period.", style = MaterialTheme.typography.bodySmall)
                    list.forEach { issue -> IssueLine(issue) { nav.navigate(Routes.CrashIssue(Json.encodeToString(CrashIssue.serializer(), issue))) } }
                }
            }
        }

        item("release") {
            SectionCard("Latest release", subtitle = "Latest version observed in Analytics (not necessarily the latest published)") {
                LoadSection(release, actions) { r ->
                    MetricGrid {
                        MetricCard("Latest observed version", r.latestObserved, icon = Icons.Default.NewReleases, unavailableReason = "No app version data")
                        MetricCard("Adoption", r.latestShare?.percent(1), caption = "Share of active users by version", unavailableReason = "No data")
                        MetricCard("On older versions", r.olderShare?.percent(1), unavailableReason = "No data")
                    }
                }
            }
        }

        item("rc") {
            SectionCard("Remote Config", subtitle = "Live template status") {
                LoadSection(rc, actions) { s ->
                    ListRow(
                        s.version?.let { "Version ${it.versionNumber}" } ?: "No version info",
                        subtitle = listOfNotNull(
                            s.version?.updateTime?.let { parseRfc3339(it) }?.let(::formatDateTime),
                            s.version?.updateUserEmail,
                            "${s.parameters} parameters · ${s.conditions} conditions",
                        ).joinToString(" · "),
                        onClick = { nav.navigate(Routes.RemoteConfig) },
                    )
                }
            }
        }

        item("quota") {
            SectionCard("Quota usage", subtitle = "GA4 Data API property quota (from the last report)") {
                when (val q = quota) {
                    is Load.Ready -> {
                        val p = q.result.data
                        listOfNotNull(p.tokensPerDay?.let { "Tokens per day" to it }, p.tokensPerHour?.let { "Tokens per hour" to it }).forEach { (label, s) ->
                            Text("$label: ${s.consumed} / ${s.limit}", style = MaterialTheme.typography.bodySmall)
                            s.utilization?.let { UtilizationBar(it, Modifier.padding(vertical = 4.dp)) }
                        }
                        ListRow("All usage and quotas", onClick = { nav.navigate(Routes.Usage) })
                    }
                    is Load.Problem -> Text("Quota is reported once Analytics data has loaded.", style = MaterialTheme.typography.bodySmall)
                    else -> Text("—")
                }
            }
        }
        item("spacer") { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
fun IssueLine(issue: CrashIssue, onClick: () -> Unit) {
    val type = CrashType.parse(issue.type)
    val color = when (type) {
        CrashType.FATAL -> FireLens.colors.critical
        CrashType.ANR -> FireLens.colors.info
        else -> FireLens.colors.warning
    }
    ListRow(
        issue.title,
        subtitle = listOfNotNull(issue.subtitle, "${issue.events.compact()} events · ${issue.affectedInstallations.compact()} installs", issue.versions?.let { "v: $it" }).joinToString("\n"),
        leading = { StatusPill(type?.label ?: (issue.type ?: "?"), color) },
        onClick = onClick,
    )
    HorizontalDivider(Modifier.fillMaxWidth())
}
