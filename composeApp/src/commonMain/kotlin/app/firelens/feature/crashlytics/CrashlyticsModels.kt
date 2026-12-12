package app.firelens.feature.crashlytics

import kotlinx.serialization.Serializable

enum class CrashType(val bq: String, val label: String) {
    FATAL("FATAL", "Fatal"),
    NON_FATAL("NON_FATAL", "Non-fatal"),
    ANR("ANR", "ANR"),
    ;

    companion object {
        fun parse(v: String?) = entries.firstOrNull { it.bq == v }
    }
}

@Serializable
data class CrashTotals(
    val fatalEvents: Long,
    val nonFatalEvents: Long,
    val anrEvents: Long,
    val otherEvents: Long,
    /** Distinct installations with at least one event (installation_uuid). */
    val affectedInstallations: Long,
    val fatalAffectedInstallations: Long,
) {
    val totalEvents: Long get() = fatalEvents + nonFatalEvents + anrEvents + otherEvents
}

@Serializable
data class CrashDayPoint(val day: String, val fatal: Long, val nonFatal: Long, val anr: Long)

@Serializable
data class CrashIssue(
    val issueId: String,
    val type: String?,
    val title: String,
    val subtitle: String?,
    val events: Long,
    val affectedInstallations: Long,
    val firstSeen: String?,
    val lastSeen: String?,
    val versions: String?,
)

@Serializable
data class StackFrame(
    val symbol: String? = null,
    val file: String? = null,
    val line: Long? = null,
    val library: String? = null,
    val owner: String? = null,
    val blamed: Boolean? = null,
)

@Serializable
data class StackSection(val title: String, val frames: List<StackFrame>, val blamed: Boolean = false)

@Serializable
data class CrashEvent(
    val eventId: String?,
    val timestamp: String?,
    val type: String?,
    val appVersion: String?,
    val buildVersion: String?,
    val manufacturer: String?,
    val model: String?,
    val osVersion: String?,
    val processState: String?,
    val sections: List<StackSection>,
) {
    /** Plain-text stack trace for copying. */
    fun stackTraceText(): String = buildString {
        sections.forEachIndexed { i, s ->
            if (i > 0) append("Caused by / related: ")
            appendLine(s.title)
            s.frames.forEach { f ->
                append("    at ").append(f.symbol ?: "<unknown>")
                if (f.file != null) append(" (").append(f.file).append(f.line?.let { ":$it" } ?: "").append(')')
                if (f.library != null && f.file == null) append(" [").append(f.library).append(']')
                appendLine()
            }
        }
    }
}

@Serializable
data class Breakdown(val kind: String, val label: String, val count: Long)

@Serializable
data class IssueDetail(val issue: CrashIssue?, val events: List<CrashEvent>, val breakdowns: List<Breakdown>)

@Serializable
data class VersionCrashStat(val version: String, val fatal: Long, val nonFatal: Long, val anr: Long, val affectedInstallations: Long)

@Serializable
data class CrashOverview(
    val table: String,
    val totals: CrashTotals,
    val trend: List<CrashDayPoint>,
    val bytesProcessed: Long?,
)

data class IssueFilter(
    val type: CrashType? = null,
    val version: String? = null,
    val search: String = "",
)

/** Why Crashlytics data cannot be shown, with what the user can do about it. */
sealed class CrashlyticsSetupException(message: String) : IllegalStateException(message) {
    class NoAppSelected : CrashlyticsSetupException("Select an Android or iOS app to view Crashlytics data.")
    class WebAppUnsupported : CrashlyticsSetupException("Crashlytics BigQuery export is not available for web apps.")
    class DatasetMissing(val dataset: String, val project: String) :
        CrashlyticsSetupException("BigQuery dataset \"$dataset\" was not found in project \"$project\". Enable Crashlytics BigQuery export in the Firebase console (Project settings > Integrations > BigQuery).")
    class TableMissing(val expected: String, val available: List<String>) :
        CrashlyticsSetupException("Table \"$expected\" was not found. Export may not have run yet (batch export lands daily), or the app is excluded from export.")
}
