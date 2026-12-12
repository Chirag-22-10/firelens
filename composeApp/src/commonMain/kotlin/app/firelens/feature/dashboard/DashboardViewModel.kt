package app.firelens.feature.dashboard

import androidx.lifecycle.viewModelScope
import app.firelens.core.data.DataResult
import app.firelens.core.data.Load
import app.firelens.core.data.Preferences
import app.firelens.core.ui.ProjectViewModel
import app.firelens.core.util.DateWindow
import app.firelens.core.util.RangePreset
import app.firelens.feature.alerts.AlertEngine
import app.firelens.feature.alerts.AlertSignals
import app.firelens.feature.analytics.AnalyticsCalculations
import app.firelens.feature.analytics.AnalyticsRepository
import app.firelens.feature.analytics.PropertyQuota
import app.firelens.feature.analytics.ReportSpec
import app.firelens.feature.crashlytics.CrashIssue
import app.firelens.feature.crashlytics.CrashOverview
import app.firelens.feature.crashlytics.CrashlyticsRepository
import app.firelens.feature.crashlytics.IssueFilter
import app.firelens.feature.projects.ProjectContext
import app.firelens.feature.projects.ProjectRepository
import app.firelens.feature.releases.ReleaseRepository
import app.firelens.feature.releases.ReleaseSummary
import app.firelens.feature.remoteconfig.RcVersionInfo
import app.firelens.feature.remoteconfig.RemoteConfigRepository
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data class GaOverview(
    val dau: Double?,
    val wau: Double?,
    val mau: Double?,
    val activeUsers: Double?,
    val previousActiveUsers: Double?,
    val newUsers: Double?,
    val sessions: Double?,
    val crashAffectedUsers: Double?,
    val crashFreeUsersRate: Double?,
    val trendDays: List<String>,
    val trendUsers: List<Double>,
    val propertyId: String,
    val filteredToApp: Boolean,
)

data class RcStatus(val version: RcVersionInfo?, val parameters: Int, val conditions: Int)

class DashboardViewModel(
    projects: ProjectRepository,
    private val analytics: AnalyticsRepository,
    private val crashlytics: CrashlyticsRepository,
    private val releases: ReleaseRepository,
    private val remoteConfig: RemoteConfigRepository,
    private val alerts: AlertEngine,
    private val prefs: Preferences,
) : ProjectViewModel(projects) {

    val range: StateFlow<RangePreset> = prefs.observeRangePreset().stateIn(viewModelScope, SharingStarted.Eagerly, RangePreset.LAST_28)

    val ga = MutableStateFlow<Load<GaOverview>>(Load.Idle)
    val crashes = MutableStateFlow<Load<CrashOverview>>(Load.Idle)
    val issues = MutableStateFlow<Load<List<CrashIssue>>>(Load.Idle)
    val release = MutableStateFlow<Load<ReleaseSummary>>(Load.Idle)
    val rc = MutableStateFlow<Load<RcStatus>>(Load.Idle)
    val quota = MutableStateFlow<Load<PropertyQuota>>(Load.Idle)
    private val _lastSync = MutableStateFlow<Long?>(null)
    val lastSync = _lastSync.asStateFlow()

    init {
        viewModelScope.launch { range.drop(1).collect { refresh(force = false) } }
    }

    fun setRange(preset: RangePreset) = viewModelScope.launch { prefs.setRangePreset(preset) }

    override suspend fun load(ctx: ProjectContext, force: Boolean) {
        val window = DateWindow.of(range.value)
        var previousCrash: Long? = null
        coroutineScope {
            launch { into(ga) { loadGa(ctx, window, force) } }
            launch { into(crashes) { crashlytics.overview(ctx, window, null, force) } }
            launch {
                previousCrash = runCatching { crashlytics.overview(ctx, window.previous(), null, force).data.totals.fatalEvents }.getOrNull()
            }
            launch { into(issues) { crashlytics.issues(ctx, window, IssueFilter(), force).map { it.take(5) } } }
            launch { into(release) { releases.load(ctx, window, force).summary } }
            launch {
                into(rc) {
                    remoteConfig.loadTemplate(ctx, force).map { RcStatus(it.template.version, it.template.parameters.size, it.template.conditions.size) }
                }
            }
        }
        into(quota) {
            val q = analytics.lastQuota(ctx) ?: throw IllegalStateException("No Analytics request has reported quota yet.")
            DataResult(q.first, q.second, fromCache = true)
        }
        _lastSync.value = app.firelens.core.util.nowMillis()

        val signals = AlertSignals(
            periodKey = "${window.end}-${range.value.name}",
            crashEventsCurrent = crashes.value.dataOrNull?.totals?.fatalEvents,
            crashEventsPrevious = previousCrash,
            topIssues = issues.value.dataOrNull.orEmpty(),
            versions = release.value.dataOrNull?.versions.orEmpty(),
            quotaUtilization = buildMap {
                quota.value.dataOrNull?.tokensPerDay?.utilization?.let { put("GA4 tokens per day", it) }
                quota.value.dataOrNull?.tokensPerHour?.utilization?.let { put("GA4 tokens per hour", it) }
            },
            remoteConfigVersion = rc.value.dataOrNull?.version?.versionNumber,
            lastSeenRemoteConfigVersion = prefs.lastSeenRemoteConfigVersion(ctx.accountId, ctx.projectId),
            remoteConfigUpdatedBy = rc.value.dataOrNull?.version?.updateUserEmail,
        )
        runCatching { alerts.process(ctx, signals) }
    }

    private suspend fun loadGa(ctx: ProjectContext, window: DateWindow, force: Boolean): DataResult<GaOverview> {
        val binding = analytics.binding(ctx)
        val totals = analytics.report(
            ctx,
            ReportSpec(emptyList(), listOf("activeUsers", "newUsers", "sessions", "crashAffectedUsers", "crashFreeUsersRate"), listOf(window, window.previous())),
            force,
        )
        val actives = analytics.report(
            ctx,
            ReportSpec(emptyList(), listOf("active1DayUsers", "active7DayUsers", "active28DayUsers"), listOf(DateWindow(window.end, window.end))),
            force,
        ).data
        val trend = analytics.report(ctx, ReportSpec(listOf("date"), listOf("activeUsers"), listOf(window), orderByDimension = "date", descending = false), force).data
        val t = totals.data
        fun cur(m: String) = AnalyticsCalculations.forRange(t, "range_0", m)
        val di = trend.dimensionIndex("date")
        val points = trend.rows.map { it.dims[di] to (it.metrics.firstOrNull() ?: 0.0) }.sortedBy { it.first }
        return totals.map {
            GaOverview(
                dau = actives.single("active1DayUsers"),
                wau = actives.single("active7DayUsers"),
                mau = actives.single("active28DayUsers"),
                activeUsers = cur("activeUsers"),
                previousActiveUsers = AnalyticsCalculations.forRange(t, "range_1", "activeUsers"),
                newUsers = cur("newUsers"),
                sessions = cur("sessions"),
                crashAffectedUsers = cur("crashAffectedUsers"),
                crashFreeUsersRate = cur("crashFreeUsersRate"),
                trendDays = points.map { (d, _) -> if (d.length == 8) "${d.substring(0, 4)}-${d.substring(4, 6)}-${d.substring(6)}" else d },
                trendUsers = points.map { it.second },
                propertyId = binding.propertyId,
                filteredToApp = binding.streamId != null,
            )
        }
    }
}
