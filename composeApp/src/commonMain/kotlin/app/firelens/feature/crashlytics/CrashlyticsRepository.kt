package app.firelens.feature.crashlytics

import app.firelens.core.data.BigQueryConfig
import app.firelens.core.data.CacheStore
import app.firelens.core.data.DataResult
import app.firelens.core.data.Preferences
import app.firelens.core.network.ApiError
import app.firelens.core.util.DateWindow
import app.firelens.feature.projects.AppPlatform
import app.firelens.feature.projects.ProjectContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

data class TableLocation(val project: String, val dataset: String, val table: String, val config: BigQueryConfig) {
    val fqn: String get() = "`$project.$dataset.$table`"
}

/**
 * Crashlytics via its official BigQuery export (there is no public Crashlytics REST API for events).
 * Batch export arrives roughly daily; the optional _REALTIME table needs streaming export (Blaze plan).
 */
class CrashlyticsRepository(
    private val bigQuery: BigQueryApi,
    private val prefs: Preferences,
    private val cache: CacheStore,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun config(ctx: ProjectContext): BigQueryConfig = prefs.bigQueryConfig(ctx.accountId, ctx.projectId)

    suspend fun saveConfig(ctx: ProjectContext, config: BigQueryConfig) = prefs.setBigQueryConfig(ctx.accountId, ctx.projectId, config)

    fun expectedTable(ctx: ProjectContext, config: BigQueryConfig): String {
        config.tableOverride?.takeIf { it.isNotBlank() }?.let { return it }
        val app = ctx.app ?: throw CrashlyticsSetupException.NoAppSelected()
        val suffix = when (app.appPlatform) {
            AppPlatform.ANDROID -> "ANDROID"
            AppPlatform.IOS -> "IOS"
            else -> throw CrashlyticsSetupException.WebAppUnsupported()
        }
        val ns = app.namespace ?: throw CrashlyticsSetupException.NoAppSelected()
        return ns.replace('.', '_') + "_" + suffix + if (config.useRealtimeTable) "_REALTIME" else ""
    }

    suspend fun location(ctx: ProjectContext): TableLocation {
        val config = config(ctx)
        val table = expectedTable(ctx, config)
        listOf(ctx.projectId, config.datasetId, table).forEach { require(SAFE_ID.matches(it)) { "Invalid BigQuery identifier: $it" } }
        return TableLocation(ctx.projectId, config.datasetId, table, config)
    }

    /** Lists the dataset's tables; turns "not found" into a setup explanation. */
    suspend fun verify(ctx: ProjectContext, loc: TableLocation): Set<String> {
        val tables = try {
            bigQuery.listTables(loc.project, loc.dataset)
        } catch (e: ApiError.NotFound) {
            throw CrashlyticsSetupException.DatasetMissing(loc.dataset, loc.project)
        }
        if (loc.table !in tables) throw CrashlyticsSetupException.TableMissing(loc.table, tables.sorted())
        return cache.fetch(ctx.cacheScope, "bqColumns", loc.table, SetSerializer(String.serializer()), preferCacheMaxAgeMs = 24 * 3600_000L) {
            bigQuery.columns(loc.project, loc.dataset, loc.table)
        }.data
    }

    suspend fun overview(ctx: ProjectContext, window: DateWindow, version: String?, force: Boolean): DataResult<CrashOverview> {
        val loc = location(ctx)
        return cache.fetch(ctx.cacheScope, "crashOverview", "${loc.table}|$window|$version", CrashOverview.serializer(), force, 30 * 60_000) {
            verify(ctx, loc)
            val filters = baseParams(window, version)
            val totals = run(loc, CrashSql.totals(loc.fqn), filters)
            val trend = run(loc, CrashSql.trend(loc.fqn), filters)
            CrashOverview(loc.table, CrashSql.parseTotals(totals), CrashSql.parseTrend(trend), (totals.totalBytesProcessed ?: 0) + (trend.totalBytesProcessed ?: 0))
        }
    }

    suspend fun issues(ctx: ProjectContext, window: DateWindow, filter: IssueFilter, force: Boolean): DataResult<List<CrashIssue>> {
        val loc = location(ctx)
        return cache.fetch(ctx.cacheScope, "crashIssues", "${loc.table}|$window|$filter", ListSerializer(CrashIssue.serializer()), force, 30 * 60_000) {
            val columns = verify(ctx, loc)
            val params = baseParams(window, filter.version) + listOf(
                QueryParam("type", "STRING", filter.type?.bq.orEmpty()),
                QueryParam("search", "STRING", filter.search.trim()),
            )
            CrashSql.parseIssues(run(loc, CrashSql.issues(loc.fqn, columns), params))
        }
    }

    suspend fun issueDetail(ctx: ProjectContext, window: DateWindow, issue: CrashIssue, force: Boolean): DataResult<IssueDetail> {
        val loc = location(ctx)
        return cache.fetch(ctx.cacheScope, "crashIssue", "${loc.table}|$window|${issue.issueId}", IssueDetail.serializer(), force, 30 * 60_000) {
            val columns = verify(ctx, loc)
            val params = baseParams(window, null) + QueryParam("issueId", "STRING", issue.issueId)
            val events = run(loc, CrashSql.issueEvents(loc.fqn, columns), params)
            val breakdowns = run(loc, CrashSql.issueBreakdowns(loc.fqn), params)
            IssueDetail(issue, parseEvents(events), CrashSql.parseBreakdowns(breakdowns))
        }
    }

    suspend fun versionStats(ctx: ProjectContext, window: DateWindow, force: Boolean): DataResult<List<VersionCrashStat>> {
        val loc = location(ctx)
        return cache.fetch(ctx.cacheScope, "crashVersions", "${loc.table}|$window", ListSerializer(VersionCrashStat.serializer()), force, 30 * 60_000) {
            verify(ctx, loc)
            CrashSql.parseVersionStats(run(loc, CrashSql.versionStats(loc.fqn), baseParams(window, null)))
        }
    }

    private suspend fun run(loc: TableLocation, sql: String, params: List<QueryParam>): QueryResult =
        bigQuery.query(
            billingProjectId = loc.config.billingProjectId?.takeIf { it.isNotBlank() } ?: loc.project,
            sql = sql,
            params = params,
            maxBytesBilled = loc.config.maxBytesBilled,
            location = loc.config.location,
        )

    private fun baseParams(window: DateWindow, version: String?) = listOf(
        QueryParam("start", "TIMESTAMP", "${window.start} 00:00:00 UTC"),
        QueryParam("end", "TIMESTAMP", "${window.end.plus(DatePeriod(days = 1))} 00:00:00 UTC"),
        QueryParam("version", "STRING", version.orEmpty()),
    )

    private fun parseEvents(result: QueryResult): List<CrashEvent> = result.rows.map { row ->
        fun v(n: String) = result.value(row, n)
        val sections = buildList {
            addAll(parseSections(v("exceptions_json"), titleKeys = listOf("type", "exception_message")))
            addAll(parseSections(v("errors_json"), titleKeys = listOf("title", "subtitle")))
            addAll(parseSections(v("threads_json"), titleKeys = listOf("thread_name", "title", "subtitle")))
        }
        CrashEvent(
            eventId = v("event_id"),
            timestamp = v("ts"),
            type = v("error_type"),
            appVersion = v("version"),
            buildVersion = v("build"),
            manufacturer = v("manufacturer"),
            model = v("model"),
            osVersion = v("os_version"),
            processState = v("process_state"),
            sections = sections,
        )
    }

    private fun parseSections(raw: String?, titleKeys: List<String>): List<StackSection> {
        if (raw.isNullOrBlank() || raw == "null") return emptyList()
        val arr = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val title = titleKeys.mapNotNull { (o[it] as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }
                .joinToString(": ").ifBlank { "Stack trace" }
            val frames = (o["frames"] as? JsonArray).orEmpty().mapNotNull { f ->
                val fo = f as? JsonObject ?: return@mapNotNull null
                StackFrame(
                    symbol = (fo["symbol"] as? JsonPrimitive)?.contentOrNull,
                    file = (fo["file"] as? JsonPrimitive)?.contentOrNull,
                    line = (fo["line"] as? JsonPrimitive)?.longOrNull,
                    library = (fo["library"] as? JsonPrimitive)?.contentOrNull,
                    owner = (fo["owner"] as? JsonPrimitive)?.contentOrNull,
                    blamed = (fo["blamed"] as? JsonPrimitive)?.booleanOrNull,
                )
            }
            StackSection(title, frames, (o["blamed"] as? JsonPrimitive)?.booleanOrNull == true)
        }
    }

    companion object {
        private val SAFE_ID = Regex("^[A-Za-z0-9_\\-.:]+$")
    }
}
