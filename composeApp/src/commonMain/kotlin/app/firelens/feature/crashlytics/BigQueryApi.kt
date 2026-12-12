package app.firelens.feature.crashlytics

import app.firelens.core.auth.GoogleScopes
import app.firelens.core.network.ApiError
import app.firelens.core.network.GoogleApiClient
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.random.Random

data class QueryParam(val name: String, val type: String, val value: String)

@Serializable
data class QueryResult(
    val columns: List<String>,
    val rows: List<List<String?>>,
    val totalBytesProcessed: Long?,
    val cacheHit: Boolean,
) {
    fun col(name: String) = columns.indexOf(name)
    fun value(row: List<String?>, name: String): String? = col(name).takeIf { it >= 0 }?.let { row.getOrNull(it) }
}

@Serializable
private data class TableRef(val tableId: String? = null)

@Serializable
private data class TableItem(val tableReference: TableRef? = null)

@Serializable
private data class TablesList(val tables: List<TableItem> = emptyList(), val nextPageToken: String? = null)

@Serializable
private data class FieldSchema(val name: String, val type: String? = null, val fields: List<FieldSchema> = emptyList())

@Serializable
private data class TableSchema(val fields: List<FieldSchema> = emptyList())

@Serializable
private data class TableInfo(val schema: TableSchema? = null, val location: String? = null)

/**
 * BigQuery REST v2, used only for read-only SELECTs over the Crashlytics export.
 * Every query carries maximumBytesBilled, so it fails instead of scanning past the cost cap.
 */
class BigQueryApi(private val client: GoogleApiClient) {
    private val base = "https://bigquery.googleapis.com/bigquery/v2"

    suspend fun listTables(projectId: String, datasetId: String): List<String> = client.paginate(
        maxPages = 10,
        fetch = { token ->
            client.get(
                "$base/projects/$projectId/datasets/$datasetId/tables",
                GoogleScopes.CRASHLYTICS_BIGQUERY,
                TablesList.serializer(),
                buildList {
                    add("maxResults" to "500")
                    token?.let { add("pageToken" to it) }
                },
            )
        },
        items = { page -> page.tables.mapNotNull { it.tableReference?.tableId } },
        nextToken = { it.nextPageToken },
    )

    /** Top-level and nested column paths, e.g. "exceptions", "application.display_version". */
    suspend fun columns(projectId: String, datasetId: String, tableId: String): Set<String> {
        val info = client.get("$base/projects/$projectId/datasets/$datasetId/tables/$tableId", GoogleScopes.CRASHLYTICS_BIGQUERY, TableInfo.serializer())
        val out = mutableSetOf<String>()
        fun walk(prefix: String, fields: List<FieldSchema>) {
            fields.forEach { f ->
                val path = if (prefix.isEmpty()) f.name else "$prefix.${f.name}"
                out += path
                walk(path, f.fields)
            }
        }
        walk("", info.schema?.fields.orEmpty())
        return out
    }

    suspend fun query(
        billingProjectId: String,
        sql: String,
        params: List<QueryParam>,
        maxBytesBilled: Long,
        location: String?,
    ): QueryResult {
        val body = buildJsonObject {
            put("query", sql)
            put("useLegacySql", false)
            put("parameterMode", "NAMED")
            put("maximumBytesBilled", maxBytesBilled.toString())
            put("timeoutMs", 30_000)
            put("maxResults", 1000)
            put("useQueryCache", true)
            // A requestId makes the call idempotent, so it is safe to retry on transient errors.
            put("requestId", "firelens-" + Random.nextLong().toULong().toString(16))
            location?.let { put("location", it) }
            putJsonObject("labels") { put("client", "firelens") }
            putJsonArray("queryParameters") {
                params.forEach { p ->
                    add(buildJsonObject {
                        put("name", p.name)
                        putJsonObject("parameterType") { put("type", p.type) }
                        putJsonObject("parameterValue") { put("value", p.value) }
                    })
                }
            }
        }
        var response = client.post("$base/projects/$billingProjectId/queries", GoogleScopes.CRASHLYTICS_BIGQUERY, body, JsonObject.serializer(), retryable = true)
        var polls = 0
        while ((response["jobComplete"] as? JsonPrimitive)?.contentOrNull == "false" && polls < 20) {
            val ref = response["jobReference"] as? JsonObject ?: break
            val jobId = (ref["jobId"] as? JsonPrimitive)?.contentOrNull ?: break
            val loc = (ref["location"] as? JsonPrimitive)?.contentOrNull
            delay(1500)
            response = client.get(
                "$base/projects/$billingProjectId/queries/$jobId",
                GoogleScopes.CRASHLYTICS_BIGQUERY,
                JsonObject.serializer(),
                listOfNotNull("timeoutMs" to "10000", "maxResults" to "1000", loc?.let { "location" to it }),
            )
            polls++
        }
        if ((response["jobComplete"] as? JsonPrimitive)?.contentOrNull == "false") {
            throw ApiError.Server(504, "BigQuery query did not finish in time. Try a shorter date range.")
        }
        return parse(response)
    }

    private fun parse(obj: JsonObject): QueryResult {
        val fields = ((obj["schema"] as? JsonObject)?.get("fields") as? JsonArray).orEmpty()
            .mapNotNull { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull }
        val rows = (obj["rows"] as? JsonArray).orEmpty().map { row ->
            ((row as? JsonObject)?.get("f") as? JsonArray).orEmpty().map { cell -> cellValue((cell as? JsonObject)?.get("v")) }
        }
        return QueryResult(
            columns = fields,
            rows = rows,
            totalBytesProcessed = (obj["totalBytesProcessed"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull(),
            cacheHit = (obj["cacheHit"] as? JsonPrimitive)?.contentOrNull == "true",
        )
    }

    private fun cellValue(v: JsonElement?): String? = when (v) {
        null, JsonNull -> null
        is JsonPrimitive -> v.contentOrNull
        else -> v.toString()
    }
}
