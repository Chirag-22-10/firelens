package app.firelens.feature.alerts

import app.firelens.core.data.AlertSettings
import app.firelens.core.util.percent
import app.firelens.feature.crashlytics.CrashIssue
import app.firelens.feature.releases.VersionStat
import app.firelens.feature.usage.QuotaThresholds

enum class AlertType { CRASH_INCREASE, CRITICAL_ISSUE, RELEASE_STABILITY, QUOTA, REMOTE_CONFIG_CHANGE }

enum class AlertSeverity { INFO, WARNING, CRITICAL }

data class AlertCandidate(
    val dedupKey: String,
    val type: AlertType,
    val severity: AlertSeverity,
    val title: String,
    val message: String,
)

/** Inputs gathered during a foreground sync. Null means "not available", never zero. */
data class AlertSignals(
    val periodKey: String,
    val crashEventsCurrent: Long? = null,
    val crashEventsPrevious: Long? = null,
    val topIssues: List<CrashIssue> = emptyList(),
    val versions: List<VersionStat> = emptyList(),
    /** Named utilization ratios (0..1+), e.g. "GA4 tokens per day" -> 0.72. */
    val quotaUtilization: Map<String, Double> = emptyMap(),
    val remoteConfigVersion: String? = null,
    val lastSeenRemoteConfigVersion: String? = null,
    val remoteConfigUpdatedBy: String? = null,
)

/** Pure rule evaluation (unit-tested). Dedup keys include the period so the same alert is not repeated. */
object AlertRules {
    fun evaluate(s: AlertSignals, settings: AlertSettings): List<AlertCandidate> = buildList {
        val cur = s.crashEventsCurrent
        val prev = s.crashEventsPrevious
        if (cur != null && prev != null && cur >= settings.crashIncreaseMinEvents) {
            val increase = if (prev == 0L) Double.POSITIVE_INFINITY else (cur - prev).toDouble() / prev
            if (increase * 100 >= settings.crashIncreasePercent) {
                val pct = if (increase.isInfinite()) "from zero" else "+${increase.percent(0)}"
                add(
                    AlertCandidate(
                        "crash-increase:${s.periodKey}",
                        AlertType.CRASH_INCREASE,
                        if (increase >= 1.0) AlertSeverity.CRITICAL else AlertSeverity.WARNING,
                        "Crash events increased ($pct)",
                        "$cur fatal events vs $prev in the previous period.",
                    ),
                )
            }
        }

        s.topIssues.filter { it.type == "FATAL" && it.affectedInstallations >= CRITICAL_ISSUE_USERS }.take(3).forEach { issue ->
            add(
                AlertCandidate(
                    "critical-issue:${issue.issueId}:${s.periodKey}",
                    AlertType.CRITICAL_ISSUE,
                    AlertSeverity.CRITICAL,
                    "Critical crash: ${issue.title.take(80)}",
                    "${issue.events} events affecting ${issue.affectedInstallations} installations.",
                ),
            )
        }

        s.versions.take(3).forEach { v ->
            val rate = v.crashFreeRate ?: return@forEach
            if (rate < settings.stabilityWarningCrashFreeRate && v.activeUsers >= MIN_USERS_FOR_STABILITY) {
                add(
                    AlertCandidate(
                        "stability:${v.version}:${s.periodKey}",
                        AlertType.RELEASE_STABILITY,
                        if (rate < settings.stabilityWarningCrashFreeRate - 0.02) AlertSeverity.CRITICAL else AlertSeverity.WARNING,
                        "Version ${v.version} stability ${rate.percent(2)}",
                        "Crash-free users are below ${settings.stabilityWarningCrashFreeRate.percent(1)} (GA4, fatal crashes).",
                    ),
                )
            }
        }

        s.quotaUtilization.forEach { (name, utilization) ->
            val threshold = QuotaThresholds.crossed(utilization, settings.quotaThresholds) ?: return@forEach
            add(
                AlertCandidate(
                    "quota:$name:$threshold:${s.periodKey}",
                    AlertType.QUOTA,
                    when {
                        threshold >= 100 -> AlertSeverity.CRITICAL
                        threshold >= 85 -> AlertSeverity.WARNING
                        else -> AlertSeverity.INFO
                    },
                    "$name at ${utilization.percent(0)}",
                    "Crossed the $threshold% warning threshold.",
                ),
            )
        }

        val v = s.remoteConfigVersion
        val last = s.lastSeenRemoteConfigVersion
        if (v != null && last != null && v != last) {
            add(
                AlertCandidate(
                    "rc-version:$v",
                    AlertType.REMOTE_CONFIG_CHANGE,
                    AlertSeverity.INFO,
                    "Remote Config changed to version $v",
                    "Previously seen version $last" + (s.remoteConfigUpdatedBy?.let { ". Updated by $it." } ?: "."),
                ),
            )
        }
    }

    const val CRITICAL_ISSUE_USERS = 10L
    const val MIN_USERS_FOR_STABILITY = 50.0
}
