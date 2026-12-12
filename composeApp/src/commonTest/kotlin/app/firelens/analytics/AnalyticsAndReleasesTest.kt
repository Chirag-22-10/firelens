package app.firelens.analytics

import app.firelens.core.util.VersionComparator
import app.firelens.feature.analytics.AnalyticsCalculations
import app.firelens.feature.analytics.ReportRow
import app.firelens.feature.analytics.ReportTable
import app.firelens.feature.usage.QuotaThresholds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnalyticsCalculationsTest {
    @Test
    fun perMinuteFillsQuietMinutesAndOrdersOldestFirst() {
        val table = ReportTable(
            listOf("minutesAgo"),
            listOf("activeUsers"),
            listOf(ReportRow(listOf("00"), listOf(2.0)), ReportRow(listOf("03"), listOf(1.0)), ReportRow(listOf("29"), listOf(4.0))),
        )
        val series = AnalyticsCalculations.perMinute(table)
        assertEquals(30, series.size)
        assertEquals(4.0, series.first())
        assertEquals(1.0, series[26])
        assertEquals(2.0, series.last())
        assertEquals(7.0, series.sum())
        assertTrue(AnalyticsCalculations.perMinute(ReportTable(emptyList(), listOf("activeUsers"), emptyList())).isEmpty())
    }

    @Test
    fun percentChangeNeedsABaseline() {
        assertEquals(0.5, AnalyticsCalculations.percentChange(150.0, 100.0))
        assertEquals(-0.25, AnalyticsCalculations.percentChange(75.0, 100.0))
        // No baseline must never be presented as 0% or infinite growth.
        assertNull(AnalyticsCalculations.percentChange(10.0, 0.0))
        assertNull(AnalyticsCalculations.percentChange(null, 5.0))
        assertNull(AnalyticsCalculations.percentChange(5.0, null))
    }

    @Test
    fun sharesSumToOneAndAreEmptyWithoutData() {
        val shares = AnalyticsCalculations.shares(mapOf("android" to 75.0, "ios" to 25.0))
        assertEquals(0.75, shares["android"])
        assertEquals(1.0, shares.values.sum(), 1e-9)
        assertTrue(AnalyticsCalculations.shares(mapOf("a" to 0.0)).isEmpty())
    }

    @Test
    fun topNMergesTheRestIntoOther() {
        val table = ReportTable(
            dimensions = listOf("country"),
            metrics = listOf("activeUsers"),
            rows = listOf("IN" to 50.0, "US" to 30.0, "DE" to 10.0, "FR" to 6.0, "IN" to 4.0)
                .map { (c, v) -> ReportRow(listOf(c), listOf(v)) },
        )
        assertEquals(
            listOf("IN" to 54.0, "US" to 30.0, "Other" to 16.0),
            AnalyticsCalculations.topN(table, "country", "activeUsers", 2),
        )
        assertTrue(AnalyticsCalculations.topN(table, "missing", "activeUsers", 2).isEmpty())
    }

    @Test
    fun newVsReturningAndDateRanges() {
        val table = ReportTable(
            dimensions = listOf("newVsReturning", "dateRange"),
            metrics = listOf("activeUsers"),
            rows = listOf(
                ReportRow(listOf("new", "current"), listOf(40.0)),
                ReportRow(listOf("returning", "current"), listOf(60.0)),
            ),
        )
        assertEquals(40.0 to 60.0, AnalyticsCalculations.newVsReturning(table))
        assertEquals(40.0, AnalyticsCalculations.forRange(table, "current", "activeUsers"))
        assertNull(AnalyticsCalculations.forRange(table, "previous", "activeUsers"))
    }

    @Test
    fun missingMetricIsNullNotZero() {
        val table = ReportTable(listOf(), listOf("sessions"), rows = emptyList())
        assertNull(table.sum("sessions"))
        assertNull(table.single("activeUsers"))
    }
}

class VersionComparatorTest {
    private fun sorted(vararg v: String) = v.sortedWith(VersionComparator)

    @Test
    fun numericSegmentsCompareNumerically() {
        assertEquals(listOf("1.2", "1.9.3", "1.10.0", "2.0"), sorted("1.10.0", "2.0", "1.2", "1.9.3"))
    }

    @Test
    fun releaseRanksAboveItsPreRelease() {
        assertTrue(VersionComparator.compare("1.2.0", "1.2.0-beta") > 0)
        assertTrue(VersionComparator.compare("1.2.0-beta", "1.2.0") < 0)
        assertTrue(VersionComparator.compare("1.2.0-alpha", "1.2.0-beta") < 0)
        assertTrue(VersionComparator.compare("1.2.1-beta", "1.2.0") > 0)
    }

    @Test
    fun missingTrailingZerosAreEqual() {
        assertEquals(0, VersionComparator.compare("1.2", "1.2.0"))
        assertEquals(0, VersionComparator.compare("1.2.0", "1.2"))
        assertTrue(VersionComparator.compare("1.2", "1.2.1") < 0)
    }
}

class QuotaThresholdsTest {
    private val thresholds = listOf(70, 85, 95, 100)

    @Test
    fun reportsHighestCrossedThreshold() {
        assertNull(QuotaThresholds.crossed(0.5, thresholds))
        assertEquals(70, QuotaThresholds.crossed(0.70, thresholds))
        assertEquals(95, QuotaThresholds.crossed(0.99, thresholds))
        assertEquals(100, QuotaThresholds.crossed(1.3, thresholds))
    }

    @Test
    fun unknownUtilizationIsNeverAThreshold() {
        assertNull(QuotaThresholds.crossed(null, thresholds))
    }
}
