package app.firelens.core.connection

import app.firelens.core.auth.GoogleScopes
import app.firelens.core.network.ApiError
import app.firelens.core.util.nowMillis
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

data class TestOutcome(
    val projectDisplayName: String?,
    val report: CapabilityReport,
    val accountEmail: String?,
    val scopes: Set<String>,
)

/**
 * Probes a candidate connection against the real Google APIs before it is saved:
 * one cheap read per feature, so the user sees exactly what these credentials can do.
 */
class ConnectionTester(private val http: HttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun test(projectId: String, token: String, declaredScopes: Set<String>): TestOutcome {
        require(projectId.isNotBlank()) { "Enter the Firebase Project ID." }
        require(PROJECT_ID.matches(projectId)) { "\"$projectId\" is not a valid Project ID (lowercase letters, digits and hyphens)." }

        // All probes are independent read-only GETs, so they run concurrently.
        var displayName: String? = null
        val capabilities = coroutineScope {
            val project = async {
                probe(Feature.PROJECT, declaredScopes) {
                    val response = get("https://firebase.googleapis.com/v1beta1/projects/$projectId", token)
                    val body = response.bodyAsText()
                    if (response.status.value == 200) {
                        displayName = (json.parseToJsonElement(body).jsonObject["displayName"] as? JsonPrimitive)?.contentOrNull
                    }
                    response.status.value to body
                }
            }
            val remoteConfig = async {
                probe(Feature.REMOTE_CONFIG, declaredScopes) {
                    val response = get("https://firebaseremoteconfig.googleapis.com/v1/projects/$projectId/remoteConfig", token)
                    response.status.value to response.bodyAsText()
                }
            }
            val analytics = async {
                probe(Feature.ANALYTICS, declaredScopes) {
                    // Reaching the Analytics Admin API proves the scope works; the property link is resolved later.
                    val response = get("https://analyticsadmin.googleapis.com/v1beta/accountSummaries", token) { parameter("pageSize", "1") }
                    response.status.value to response.bodyAsText()
                }
            }
            val crashlytics = async {
                probe(Feature.CRASHLYTICS, declaredScopes) {
                    val response = get("https://bigquery.googleapis.com/bigquery/v2/projects/$projectId/datasets/firebase_crashlytics", token)
                    if (response.status.value == 404) {
                        404 to "BigQuery export dataset \"firebase_crashlytics\" not found. Link Crashlytics to BigQuery in the Firebase console."
                    } else {
                        response.status.value to response.bodyAsText()
                    }
                }
            }
            val usage = async {
                probe(Feature.USAGE, declaredScopes) {
                    val response = get("https://monitoring.googleapis.com/v3/projects/$projectId/metricDescriptors", token) { parameter("pageSize", "1") }
                    response.status.value to response.bodyAsText()
                }
            }
            listOf(project, remoteConfig, analytics, crashlytics, usage).awaitAll()
        }
        val project = capabilities.first()
        if (project.status != CapabilityStatus.AVAILABLE) {
            throw IllegalStateException(
                "Could not read project \"$projectId\": ${project.detail ?: "access denied"}. " +
                    "Check the Project ID and that this account has access to it.",
            )
        }
        return TestOutcome(displayName, CapabilityReport(nowMillis(), capabilities), null, declaredScopes)
    }

    private suspend fun probe(
        feature: Feature,
        declaredScopes: Set<String>,
        call: suspend () -> Pair<Int, String>,
    ): Capability {
        val needed = feature.scopes
        // Skip the network call when the sign-in demonstrably lacks the scope.
        if (declaredScopes.isNotEmpty() && !declaredScopes.containsAll(needed)) {
            val detail = if (feature == Feature.REMOTE_CONFIG) {
                "FireLens asks for this permission the first time you open Remote Config."
            } else {
                "Sign-in is missing ${needed.joinToString { it.substringAfterLast('/') }}"
            }
            return Capability(feature, CapabilityStatus.NO_PERMISSION, detail)
        }
        return try {
            val (status, body) = call()
            when {
                status in 200..299 -> Capability(feature, CapabilityStatus.AVAILABLE)
                status == 404 -> Capability(feature, CapabilityStatus.NOT_CONFIGURED, shortMessage(body))
                else -> {
                    val error = ApiError.fromResponse(status, body)
                    val kind = when {
                        error is ApiError.Forbidden && error.isApiDisabled -> CapabilityStatus.NOT_CONFIGURED
                        status == 401 || status == 403 -> CapabilityStatus.NO_PERMISSION
                        else -> CapabilityStatus.UNKNOWN
                    }
                    Capability(feature, kind, error.message?.take(300))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Capability(feature, CapabilityStatus.UNKNOWN, e.message?.take(200))
        }
    }

    private fun shortMessage(body: String): String =
        runCatching { ((json.parseToJsonElement(body) as JsonObject)["error"] as JsonObject)["message"]?.jsonPrimitive() }.getOrNull() ?: body.take(200)

    private fun kotlinx.serialization.json.JsonElement.jsonPrimitive(): String? = (this as? JsonPrimitive)?.contentOrNull

    private suspend fun get(url: String, token: String, block: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {}): HttpResponse =
        http.get(url) {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.Accept, "application/json")
            block()
        }

    private companion object {
        val PROJECT_ID = Regex("^[a-z][a-z0-9-]{3,62}[a-z0-9]$")
    }
}
