package app.firelens.feature.crashlytics

/**
 * Cost-conscious SQL for the Crashlytics export schema
 * (https://firebase.google.com/docs/crashlytics/bigquery-dataset-schema).
 * Every query filters on the partitioned event_timestamp column and uses named parameters only.
 */
object CrashSql {
    private const val WHERE = "event_timestamp >= @start AND event_timestamp < @end AND (@version = '' OR application.display_version = @version)"

    fun totals(table: String) = """
        SELECT
          COUNTIF(error_type = 'FATAL') AS fatal,
          COUNTIF(error_type = 'NON_FATAL') AS non_fatal,
          COUNTIF(error_type = 'ANR') AS anr,
          COUNTIF(error_type IS NULL OR error_type NOT IN ('FATAL', 'NON_FATAL', 'ANR')) AS other,
          COUNT(DISTINCT installation_uuid) AS users,
          COUNT(DISTINCT IF(error_type = 'FATAL', installation_uuid, NULL)) AS fatal_users
        FROM $table
        WHERE $WHERE
    """.trimIndent()

    fun trend(table: String) = """
        SELECT
          FORMAT_DATE('%Y-%m-%d', DATE(event_timestamp)) AS day,
          COUNTIF(error_type = 'FATAL') AS fatal,
          COUNTIF(error_type = 'NON_FATAL') AS non_fatal,
          COUNTIF(error_type = 'ANR') AS anr
        FROM $table
        WHERE $WHERE
        GROUP BY day
        ORDER BY day
    """.trimIndent()

    /** Titles are derived from whichever stack columns exist (Android: exceptions; Apple: error/threads). */
    fun titleExpression(columns: Set<String>): String {
        val parts = buildList {
            if ("exceptions" in columns) {
                add(
                    "(SELECT CONCAT(IFNULL(e.type, ''), IF(IFNULL(e.exception_message, '') = '', '', CONCAT(': ', e.exception_message))) " +
                        "FROM UNNEST(exceptions) e WHERE NOT IFNULL(e.nested, FALSE) LIMIT 1)",
                )
            }
            if ("error" in columns) add("(SELECT CONCAT(IFNULL(er.title, ''), ' ', IFNULL(er.subtitle, '')) FROM UNNEST(error) er LIMIT 1)")
            if ("threads" in columns) {
                add("(SELECT CONCAT(IFNULL(t.title, ''), ' ', IFNULL(t.subtitle, '')) FROM UNNEST(threads) t WHERE IFNULL(t.crashed, FALSE) OR IFNULL(t.blamed, FALSE) LIMIT 1)")
            }
            add("'(no title)'")
        }
        return "COALESCE(${parts.joinToString(", ")})"
    }

    fun issues(table: String, columns: Set<String>): String {
        val subtitle = if ("blame_frame" in columns) {
            "CONCAT(IFNULL(blame_frame.symbol, ''), IF(blame_frame.file IS NULL, '', CONCAT(' (', blame_frame.file, IF(blame_frame.line IS NULL, '', CONCAT(':', CAST(blame_frame.line AS STRING))), ')')))"
        } else "CAST(NULL AS STRING)"
        return """
            SELECT * FROM (
              SELECT
                issue_id,
                ANY_VALUE(error_type) AS error_type,
                ANY_VALUE(${titleExpression(columns)}) AS title,
                ANY_VALUE($subtitle) AS subtitle,
                COUNT(*) AS events,
                COUNT(DISTINCT installation_uuid) AS users,
                FORMAT_TIMESTAMP('%Y-%m-%dT%H:%M:%SZ', MIN(event_timestamp)) AS first_seen,
                FORMAT_TIMESTAMP('%Y-%m-%dT%H:%M:%SZ', MAX(event_timestamp)) AS last_seen,
                STRING_AGG(DISTINCT application.display_version, ', ' LIMIT 5) AS versions
              FROM $table
              WHERE $WHERE AND (@type = '' OR error_type = @type) AND issue_id IS NOT NULL
              GROUP BY issue_id
            )
            WHERE @search = ''
              OR STRPOS(LOWER(IFNULL(title, '')), LOWER(@search)) > 0
              OR STRPOS(LOWER(IFNULL(subtitle, '')), LOWER(@search)) > 0
              OR issue_id = @search
            ORDER BY events DESC
            LIMIT 100
        """.trimIndent()
    }

    fun issueEvents(table: String, columns: Set<String>): String {
        val exceptions = if ("exceptions" in columns) "TO_JSON_STRING(exceptions)" else "CAST(NULL AS STRING)"
        val errors = if ("error" in columns) "TO_JSON_STRING(error)" else "CAST(NULL AS STRING)"
        val threads = if ("threads" in columns) {
            "TO_JSON_STRING(ARRAY(SELECT AS STRUCT t.thread_name, t.title, t.subtitle, t.blamed, t.frames FROM UNNEST(threads) t WHERE IFNULL(t.crashed, FALSE) OR IFNULL(t.blamed, FALSE)))"
        } else "CAST(NULL AS STRING)"
        val processState = if ("process_state" in columns) "process_state" else "CAST(NULL AS STRING)"
        return """
            SELECT
              event_id,
              FORMAT_TIMESTAMP('%Y-%m-%dT%H:%M:%SZ', event_timestamp) AS ts,
              error_type,
              application.display_version AS version,
              application.build_version AS build,
              device.manufacturer AS manufacturer,
              device.model AS model,
              operating_system.display_version AS os_version,
              $processState AS process_state,
              $exceptions AS exceptions_json,
              $errors AS errors_json,
              $threads AS threads_json
            FROM $table
            WHERE $WHERE AND issue_id = @issueId
            ORDER BY event_timestamp DESC
            LIMIT 20
        """.trimIndent()
    }

    fun issueBreakdowns(table: String) = """
        WITH ev AS (
          SELECT device.manufacturer AS manufacturer, device.model AS model,
                 operating_system.display_version AS os, application.display_version AS version
          FROM $table
          WHERE $WHERE AND issue_id = @issueId
        )
        SELECT * FROM (
          (SELECT 'device' AS kind, CONCAT(IFNULL(manufacturer, '?'), ' ', IFNULL(model, '?')) AS label, COUNT(*) AS c FROM ev GROUP BY label ORDER BY c DESC LIMIT 8)
          UNION ALL
          (SELECT 'os' AS kind, IFNULL(os, '?') AS label, COUNT(*) AS c FROM ev GROUP BY label ORDER BY c DESC LIMIT 8)
          UNION ALL
          (SELECT 'version' AS kind, IFNULL(version, '?') AS label, COUNT(*) AS c FROM ev GROUP BY label ORDER BY c DESC LIMIT 8)
        )
    """.trimIndent()

    fun versionStats(table: String) = """
        SELECT
          IFNULL(application.display_version, '(unknown)') AS version,
          COUNTIF(error_type = 'FATAL') AS fatal,
          COUNTIF(error_type = 'NON_FATAL') AS non_fatal,
          COUNTIF(error_type = 'ANR') AS anr,
          COUNT(DISTINCT installation_uuid) AS users
        FROM $table
        WHERE $WHERE
        GROUP BY version
        ORDER BY fatal DESC
        LIMIT 50
    """.trimIndent()

    // --- parsing ---

    private fun QueryResult.long(row: List<String?>, name: String) = value(row, name)?.toLongOrNull() ?: 0L

    fun parseTotals(r: QueryResult): CrashTotals {
        val row = r.rows.firstOrNull() ?: return CrashTotals(0, 0, 0, 0, 0, 0)
        return CrashTotals(
            fatalEvents = r.long(row, "fatal"),
            nonFatalEvents = r.long(row, "non_fatal"),
            anrEvents = r.long(row, "anr"),
            otherEvents = r.long(row, "other"),
            affectedInstallations = r.long(row, "users"),
            fatalAffectedInstallations = r.long(row, "fatal_users"),
        )
    }

    fun parseTrend(r: QueryResult) = r.rows.map { row ->
        CrashDayPoint(r.value(row, "day").orEmpty(), r.long(row, "fatal"), r.long(row, "non_fatal"), r.long(row, "anr"))
    }

    fun parseIssues(r: QueryResult) = r.rows.map { row ->
        CrashIssue(
            issueId = r.value(row, "issue_id").orEmpty(),
            type = r.value(row, "error_type"),
            title = r.value(row, "title")?.trim()?.ifBlank { null } ?: "(no title)",
            subtitle = r.value(row, "subtitle")?.trim()?.ifBlank { null },
            events = r.long(row, "events"),
            affectedInstallations = r.long(row, "users"),
            firstSeen = r.value(row, "first_seen"),
            lastSeen = r.value(row, "last_seen"),
            versions = r.value(row, "versions"),
        )
    }

    fun parseBreakdowns(r: QueryResult) = r.rows.map { row ->
        Breakdown(r.value(row, "kind").orEmpty(), r.value(row, "label").orEmpty(), r.long(row, "c"))
    }

    fun parseVersionStats(r: QueryResult) = r.rows.map { row ->
        VersionCrashStat(r.value(row, "version").orEmpty(), r.long(row, "fatal"), r.long(row, "non_fatal"), r.long(row, "anr"), r.long(row, "users"))
    }
}
