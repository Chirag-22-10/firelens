package app.firelens.feature.analytics

/** Pure helpers for analytics math (unit-tested). */
object AnalyticsCalculations {
    /** Relative change from [previous] to [current]; null when there is no meaningful baseline. */
    fun percentChange(current: Double?, previous: Double?): Double? {
        if (current == null || previous == null || previous == 0.0) return null
        return (current - previous) / previous
    }

    /** Each value's share of the total; empty if the total is zero. */
    fun <K> shares(values: Map<K, Double>): Map<K, Double> {
        val total = values.values.sum()
        if (total <= 0.0) return emptyMap()
        return values.mapValues { it.value / total }
    }

    /** Returning users = active users with newVsReturning == "returning". */
    fun newVsReturning(table: ReportTable): Pair<Double?, Double?> {
        val di = table.dimensionIndex("newVsReturning")
        if (di < 0) return null to null
        fun v(key: String) = table.single("activeUsers") { it.dims.getOrNull(di) == key }
        return v("new") to v("returning")
    }

    /** Values for a specific named date range in a multi-range report (GA adds a "dateRange" dimension). */
    fun forRange(table: ReportTable, rangeName: String, metric: String): Double? {
        val di = table.dimensionIndex("dateRange")
        return if (di < 0) table.single(metric) else table.single(metric) { it.dims.getOrNull(di) == rangeName }
    }

    /** Top N rows for a dimension, with the rest merged into "Other". */
    fun topN(table: ReportTable, dimension: String, metric: String, n: Int): List<Pair<String, Double>> {
        val di = table.dimensionIndex(dimension)
        val mi = table.metricIndex(metric)
        if (di < 0 || mi < 0) return emptyList()
        val all = table.rows.groupBy { it.dims[di] }
            .mapValues { (_, rows) -> rows.sumOf { it.metrics[mi] ?: 0.0 } }
            .toList().sortedByDescending { it.second }
        if (all.size <= n) return all
        return all.take(n) + ("Other" to all.drop(n).sumOf { it.second })
    }

    /**
     * Realtime per-minute series, oldest first: index 0 = [minutes]-1 minutes ago, last = this minute.
     * Minutes absent from the report had no activity, so they are genuinely 0 (not unavailable).
     */
    fun perMinute(table: ReportTable, metric: String = "activeUsers", minutes: Int = 30): List<Double> {
        val di = table.dimensionIndex("minutesAgo")
        val mi = table.metricIndex(metric)
        if (di < 0 || mi < 0) return emptyList()
        val byAgo = table.rows.mapNotNull { r -> r.dims[di].toIntOrNull()?.let { it to (r.metrics[mi] ?: 0.0) } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
        return (minutes - 1 downTo 0).map { byAgo[it] ?: 0.0 }
    }
}
