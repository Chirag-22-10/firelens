package app.firelens.feature.analytics

import app.firelens.core.auth.GoogleScopes
import app.firelens.core.network.GoogleApiClient
import app.firelens.core.util.DateWindow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

@Serializable
data class GaHeader(val name: String, val type: String? = null)

@Serializable
data class GaValue(val value: String? = null)

@Serializable
data class GaRow(val dimensionValues: List<GaValue> = emptyList(), val metricValues: List<GaValue> = emptyList())

@Serializable
data class QuotaStatus(val consumed: Long = 0, val remaining: Long = 0) {
    val limit: Long get() = consumed + remaining
    val utilization: Double? get() = if (limit > 0) consumed.toDouble() / limit else null
}

@Serializable
data class PropertyQuota(
    val tokensPerDay: QuotaStatus? = null,
    val tokensPerHour: QuotaStatus? = null,
    val tokensPerProjectPerHour: QuotaStatus? = null,
    val concurrentRequests: QuotaStatus? = null,
    val serverErrorsPerProjectPerHour: QuotaStatus? = null,
    val potentiallyThresholdedRequestsPerHour: QuotaStatus? = null,
)

@Serializable
data class RunReportResponse(
    val dimensionHeaders: List<GaHeader> = emptyList(),
    val metricHeaders: List<GaHeader> = emptyList(),
    val rows: List<GaRow> = emptyList(),
    val totals: List<GaRow> = emptyList(),
    val rowCount: Int = 0,
    val propertyQuota: PropertyQuota? = null,
)

@Serializable
data class CompatibilityItem(val compatibility: String? = null)

@Serializable
data class DimensionCompatibility(val dimensionMetadata: Meta? = null, val compatibility: String? = null) {
    @Serializable
    data class Meta(val apiName: String? = null)
}

@Serializable
data class MetricCompatibility(val metricMetadata: Meta? = null, val compatibility: String? = null) {
    @Serializable
    data class Meta(val apiName: String? = null)
}

@Serializable
data class CheckCompatibilityResponse(
    val dimensionCompatibilities: List<DimensionCompatibility> = emptyList(),
    val metricCompatibilities: List<MetricCompatibility> = emptyList(),
) {
    val incompatible: List<String>
        get() = dimensionCompatibilities.filter { it.compatibility == "INCOMPATIBLE" }.mapNotNull { it.dimensionMetadata?.apiName } +
            metricCompatibilities.filter { it.compatibility == "INCOMPATIBLE" }.mapNotNull { it.metricMetadata?.apiName }
}

@Serializable
data class PropertySummary(val property: String, val displayName: String? = null, val propertyType: String? = null) {
    val id: String get() = property.substringAfter("properties/")
}

@Serializable
data class AccountSummary(val account: String? = null, val displayName: String? = null, val propertySummaries: List<PropertySummary> = emptyList())

@Serializable
data class AccountSummariesResponse(val accountSummaries: List<AccountSummary> = emptyList(), val nextPageToken: String? = null)

/** A typed report request. Converted to the Data API JSON format by [toJson]. */
@Serializable
data class ReportSpec(
    val dimensions: List<String>,
    val metrics: List<String>,
    val windows: List<DateWindow>,
    /** GA4 data stream to restrict to (the selected Firebase app); null = whole property. */
    val streamId: String? = null,
    val orderByMetric: String? = null,
    val orderByDimension: String? = null,
    val descending: Boolean = true,
    val limit: Int = 10_000,
    val dimensionEquals: Map<String, String> = emptyMap(),
) {
    val cacheKey: String get() = toString()

    fun toJson(offset: Int = 0): JsonObject = buildJsonObject {
        putJsonArray("dateRanges") {
            windows.forEachIndexed { i, w ->
                add(buildJsonObject {
                    put("startDate", w.start.toString())
                    put("endDate", w.end.toString())
                    put("name", "range_$i")
                })
            }
        }
        putJsonArray("dimensions") { dimensions.forEach { add(buildJsonObject { put("name", it) }) } }
        putJsonArray("metrics") { metrics.forEach { add(buildJsonObject { put("name", it) }) } }
        val filters = buildList {
            streamId?.let { add("streamId" to it) }
            addAll(dimensionEquals.toList())
        }
        if (filters.isNotEmpty()) {
            putJsonObject("dimensionFilter") {
                val expressions = filters.map { (field, value) ->
                    buildJsonObject {
                        putJsonObject("filter") {
                            put("fieldName", field)
                            putJsonObject("stringFilter") {
                                put("matchType", "EXACT")
                                put("value", value)
                            }
                        }
                    }
                }
                if (expressions.size == 1) {
                    expressions.first().forEach { (k, v) -> put(k, v) }
                } else {
                    putJsonObject("andGroup") { put("expressions", JsonArray(expressions)) }
                }
            }
        }
        if (orderByMetric != null || orderByDimension != null) {
            put(
                "orderBys",
                buildJsonArray {
                    add(buildJsonObject {
                        orderByMetric?.let { putJsonObject("metric") { put("metricName", it) } }
                        orderByDimension?.let { putJsonObject("dimension") { put("dimensionName", it) } }
                        put("desc", descending)
                    })
                },
            )
        }
        put("limit", limit.toString())
        if (offset > 0) put("offset", offset.toString())
        put("returnPropertyQuota", true)
        put("keepEmptyRows", false)
    }
}

/** Google Analytics Data API v1beta + Admin API v1beta (read-only). */
class AnalyticsApi(private val client: GoogleApiClient) {
    private val data = "https://analyticsdata.googleapis.com/v1beta"
    private val admin = "https://analyticsadmin.googleapis.com/v1beta"

    suspend fun runReport(propertyId: String, spec: ReportSpec, offset: Int = 0): RunReportResponse =
        client.post("$data/properties/$propertyId:runReport", GoogleScopes.ANALYTICS, spec.toJson(offset), RunReportResponse.serializer(), retryable = true)

    /**
     * Realtime report: events from the last 30 minutes, available within seconds of being sent
     * (standard reports lag hours). Same response shape as runReport.
     */
    suspend fun runRealtimeReport(propertyId: String, dimensions: List<String>, metrics: List<String>, streamId: String?, limit: Int = 100): RunReportResponse {
        val body = buildJsonObject {
            putJsonArray("dimensions") { dimensions.forEach { add(buildJsonObject { put("name", it) }) } }
            putJsonArray("metrics") { metrics.forEach { add(buildJsonObject { put("name", it) }) } }
            if (streamId != null) {
                putJsonObject("dimensionFilter") {
                    putJsonObject("filter") {
                        put("fieldName", "streamId")
                        putJsonObject("stringFilter") {
                            put("matchType", "EXACT")
                            put("value", streamId)
                        }
                    }
                }
            }
            put("limit", limit.toString())
            put("returnPropertyQuota", true)
        }
        return client.post("$data/properties/$propertyId:runRealtimeReport", GoogleScopes.ANALYTICS, body, RunReportResponse.serializer(), retryable = true)
    }

    suspend fun checkCompatibility(propertyId: String, dimensions: List<String>, metrics: List<String>): CheckCompatibilityResponse {
        val body = buildJsonObject {
            putJsonArray("dimensions") { dimensions.forEach { add(buildJsonObject { put("name", it) }) } }
            putJsonArray("metrics") { metrics.forEach { add(buildJsonObject { put("name", it) }) } }
        }
        return client.post("$data/properties/$propertyId:checkCompatibility", GoogleScopes.ANALYTICS, body, CheckCompatibilityResponse.serializer(), retryable = true)
    }

    suspend fun accountSummaries(): List<AccountSummary> = client.paginate(
        maxPages = 10,
        fetch = { token ->
            client.get(
                "$admin/accountSummaries",
                GoogleScopes.ANALYTICS,
                AccountSummariesResponse.serializer(),
                buildList {
                    add("pageSize" to "200")
                    token?.let { add("pageToken" to it) }
                },
            )
        },
        items = { it.accountSummaries },
        nextToken = { it.nextPageToken },
    )
}
