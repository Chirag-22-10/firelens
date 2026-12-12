package app.firelens.core.util

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Instant

fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

fun today(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

fun formatRelative(millis: Long, now: Long = nowMillis()): String {
    val diff = (now - millis).coerceAtLeast(0) / 1000
    return when {
        diff < 45 -> "just now"
        diff < 3600 -> "${diff / 60} min ago"
        diff < 86_400 -> "${diff / 3600} h ago"
        diff < 7 * 86_400 -> "${diff / 86_400} d ago"
        else -> formatDateTime(millis)
    }
}

fun formatDateTime(millis: Long): String {
    val dt = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault())
    return "${dt.date} ${dt.hour.pad()}:${dt.minute.pad()}"
}

/** Parses an RFC 3339 timestamp (as returned by Google APIs) to epoch millis, or null. */
fun parseRfc3339(value: String?): Long? = value?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }

private fun Int.pad() = toString().padStart(2, '0')

@Serializable
enum class RangePreset(val days: Int, val label: String) {
    LAST_7(7, "7 days"),
    LAST_28(28, "28 days"),
    LAST_90(90, "90 days"),
}

/** An inclusive date window. */
@Serializable
data class DateWindow(val start: LocalDate, val end: LocalDate) {
    val days: Int get() = (end.toEpochDays() - start.toEpochDays()).toInt() + 1

    /** The window of equal length immediately preceding this one. */
    fun previous(): DateWindow {
        val prevEnd = start.minus(DatePeriod(days = 1))
        return DateWindow(prevEnd.minus(DatePeriod(days = days - 1)), prevEnd)
    }

    val label: String get() = "$start – $end"

    companion object {
        fun of(preset: RangePreset, end: LocalDate = today()): DateWindow =
            DateWindow(end.minus(DatePeriod(days = preset.days - 1)), end)
    }
}

/** Formats large counts compactly: 12345 -> 12.3K. */
fun Number.compact(): String {
    val v = toDouble()
    val abs = kotlin.math.abs(v)
    return when {
        abs >= 1_000_000_000 -> "${(v / 1_000_000_000).oneDecimal()}B"
        abs >= 1_000_000 -> "${(v / 1_000_000).oneDecimal()}M"
        abs >= 10_000 -> "${(v / 1_000).oneDecimal()}K"
        v == kotlin.math.floor(v) -> v.toLong().toString()
        else -> v.oneDecimal()
    }
}

fun Double.oneDecimal(): String {
    val r = kotlin.math.round(this * 10) / 10.0
    return if (r == kotlin.math.floor(r)) r.toLong().toString() else r.toString()
}

/** Formats a ratio (0.0–1.0) as a percentage string. */
fun Double.percent(decimals: Int = 1): String {
    var factor = 1.0
    repeat(decimals) { factor *= 10 }
    val r = kotlin.math.round(this * 100 * factor) / factor
    return "$r%"
}

fun Long.bytesLabel(): String = when {
    this >= 1L shl 30 -> "${(this / (1L shl 30).toDouble()).oneDecimal()} GB"
    this >= 1L shl 20 -> "${(this / (1L shl 20).toDouble()).oneDecimal()} MB"
    this >= 1L shl 10 -> "${(this / (1L shl 10).toDouble()).oneDecimal()} KB"
    else -> "$this B"
}
