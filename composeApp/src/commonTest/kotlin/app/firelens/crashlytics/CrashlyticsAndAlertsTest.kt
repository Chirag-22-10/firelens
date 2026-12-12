package app.firelens.crashlytics

import app.firelens.core.data.AlertSettings
import app.firelens.feature.alerts.AlertRules
import app.firelens.feature.alerts.AlertSeverity
import app.firelens.feature.alerts.AlertSignals
import app.firelens.feature.alerts.AlertType
import app.firelens.feature.crashlytics.CrashIssue
import app.firelens.feature.crashlytics.CrashSql
import app.firelens.feature.crashlytics.QueryResult
import app.firelens.feature.releases.VersionStat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrashSqlTest {
    private val table = "`proj.firebase_crashlytics.com_example_app_ANDROID`"

    @Test
    fun queriesUseNamedParametersNotInterpolatedValues() {
        listOf(
            CrashSql.totals(table),
            CrashSql.trend(table),
            CrashSql.issues(table, setOf("exceptions", "blame_frame")),
        ).forEach { sql ->
            assertTrue("@start" in sql && "@end" in sql && "@version" in sql, sql)
            assertTrue(table in sql)
        }
    }

    @Test
    fun titleExpressionOnlyReferencesColumnsThatExist() {
        val android = CrashSql.titleExpression(setOf("exceptions"))
        assertTrue("UNNEST(exceptions)" in android)
        assertFalse("UNNEST(threads)" in android)

        val apple = CrashSql.titleExpression(setOf("error", "threads"))
        assertTrue("UNNEST(error)" in apple && "UNNEST(threads)" in apple)
        assertFalse("UNNEST(exceptions)" in apple)

        assertEquals("COALESCE('(no title)')", CrashSql.titleExpression(emptySet()))
    }

    @Test
    fun issuesQueryOmitsBlameFrameWhenTheSchemaLacksIt() {
        assertFalse("blame_frame" in CrashSql.issues(table, setOf("exceptions")))
        assertTrue("blame_frame" in CrashSql.issues(table, setOf("exceptions", "blame_frame")))
    }

    @Test
    fun parsesTotalsByColumnNameNotPosition() {
        val result = QueryResult(
            columns = listOf("users", "fatal", "non_fatal", "anr", "other", "fatal_users"),
            rows = listOf(listOf("120", "7", "30", "2", "1", "5")),
            totalBytesProcessed = 1024,
            cacheHit = false,
        )
        val totals = CrashSql.parseTotals(result)
        assertEquals(7, totals.fatalEvents)
        assertEquals(30, totals.nonFatalEvents)
        assertEquals(2, totals.anrEvents)
        assertEquals(120, totals.affectedInstallations)
        assertEquals(5, totals.fatalAffectedInstallations)
    }
}

class AlertRulesTest {
    private val settings = AlertSettings()

    private fun issue(id: String, users: Long, type: String = "FATAL") =
        CrashIssue(id, type, "NullPointerException in $id", null, events = users * 2, affectedInstallations = users, null, null, null)

    @Test
    fun crashIncreaseNeedsEnoughEventsAndABigEnoughJump() {
        fun eval(cur: Long?, prev: Long?) =
            AlertRules.evaluate(AlertSignals("2026-12-12", crashEventsCurrent = cur, crashEventsPrevious = prev), settings)
                .filter { it.type == AlertType.CRASH_INCREASE }

        assertTrue(eval(30, 10).single().severity == AlertSeverity.CRITICAL) // +200%
        assertTrue(eval(16, 10).single().severity == AlertSeverity.WARNING) // +60%
        assertTrue(eval(12, 10).isEmpty()) // +20% is below the 50% threshold
        assertTrue(eval(5, 1).isEmpty()) // too few events to matter
        assertTrue(eval(null, 10).isEmpty()) // unavailable data never alerts
        assertTrue(eval(20, null).isEmpty())
    }

    @Test
    fun criticalIssuesAreFatalAndWidespread() {
        val alerts = AlertRules.evaluate(
            AlertSignals("p", topIssues = listOf(issue("a", 50), issue("b", 3), issue("c", 80, type = "NON_FATAL"))),
            settings,
        ).filter { it.type == AlertType.CRITICAL_ISSUE }
        assertEquals(listOf("critical-issue:a:p"), alerts.map { it.dedupKey })
    }

    @Test
    fun releaseStabilityUsesCrashFreeRateWhenKnown() {
        fun version(v: String, rate: Double?, users: Double = 500.0) = VersionStat(v, users, 0.5, null, rate, null)
        val alerts = AlertRules.evaluate(
            AlertSignals("p", versions = listOf(version("2.0", 0.95), version("1.9", 0.995), version("1.8", null), version("1.7", 0.5, users = 10.0))),
            settings,
        ).filter { it.type == AlertType.RELEASE_STABILITY }
        assertEquals(listOf("stability:2.0:p"), alerts.map { it.dedupKey })
        assertEquals(AlertSeverity.CRITICAL, alerts.single().severity)
    }

    @Test
    fun remoteConfigChangeOnlyAfterAKnownBaseline() {
        fun eval(current: String?, last: String?) =
            AlertRules.evaluate(AlertSignals("p", remoteConfigVersion = current, lastSeenRemoteConfigVersion = last), settings)
                .filter { it.type == AlertType.REMOTE_CONFIG_CHANGE }
        assertEquals("rc-version:43", eval("43", "42").single().dedupKey)
        assertTrue(eval("42", "42").isEmpty())
        assertTrue(eval("42", null).isEmpty())
    }

    @Test
    fun dedupKeysAreStableForTheSamePeriod() {
        val signals = AlertSignals("2026-12-12", crashEventsCurrent = 40, crashEventsPrevious = 10, quotaUtilization = mapOf("GA4 tokens/day" to 0.9))
        assertEquals(AlertRules.evaluate(signals, settings).map { it.dedupKey }, AlertRules.evaluate(signals, settings).map { it.dedupKey })
        assertTrue(AlertRules.evaluate(signals, settings).any { it.dedupKey == "quota:GA4 tokens/day:85:2026-12-12" })
    }
}
