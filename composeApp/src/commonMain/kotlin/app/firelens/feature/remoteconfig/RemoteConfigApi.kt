package app.firelens.feature.remoteconfig

import app.firelens.core.network.ApiError
import app.firelens.core.network.ApiRequest
import app.firelens.core.network.GoogleApiClient
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

data class TemplateWithEtag(val template: RcTemplate, val etag: String)

data class VersionsPage(val versions: List<RcVersionInfo>, val nextPageToken: String?)

/**
 * Firebase Remote Config REST API v1 (client template, namespace "firebase").
 * https://firebase.google.com/docs/reference/remote-config/rest
 *
 * Writes use If-Match with the ETag of the template that was loaded, so a concurrent publish
 * in the console yields HTTP 412 instead of being overwritten. Writes are never retried automatically.
 */
class RemoteConfigApi(private val client: GoogleApiClient) {
    private fun url(projectId: String) = "https://firebaseremoteconfig.googleapis.com/v1/projects/$projectId/remoteConfig"

    suspend fun getTemplate(projectId: String, scopes: Set<String>, versionNumber: String? = null): TemplateWithEtag {
        val response = client.execute(
            ApiRequest(
                HttpMethod.Get,
                url(projectId),
                scopes,
                query = listOfNotNull(versionNumber?.let { "versionNumber" to it }),
            ),
        )
        return TemplateWithEtag(parse(response.body), response.header("ETag") ?: "*")
    }

    /** Server-side validation without publishing (`validateOnly=true`). */
    suspend fun validate(projectId: String, scopes: Set<String>, body: JsonObject, etag: String): RcTemplate {
        val response = client.execute(
            ApiRequest(
                HttpMethod.Put,
                url(projectId),
                scopes,
                query = listOf("validateOnly" to "true"),
                body = body,
                headers = mapOf("If-Match" to etag),
                retryable = false,
            ),
        )
        return parse(response.body)
    }

    /** PRODUCTION WRITE. Publishes [body] only if the server template still matches [etag]. */
    suspend fun publish(projectId: String, scopes: Set<String>, body: JsonObject, etag: String): TemplateWithEtag {
        require(etag.isNotBlank() && etag != "*") { "Refusing to publish without a concrete ETag" }
        val response = client.execute(
            ApiRequest(
                HttpMethod.Put,
                url(projectId),
                scopes,
                body = body,
                headers = mapOf("If-Match" to etag),
                retryable = false,
            ),
        )
        return TemplateWithEtag(parse(response.body), response.header("ETag") ?: "*")
    }

    /** PRODUCTION WRITE. Rolls back by publishing a copy of an earlier version as a new version. */
    suspend fun rollback(projectId: String, scopes: Set<String>, versionNumber: String): TemplateWithEtag {
        val response = client.execute(
            ApiRequest(
                HttpMethod.Post,
                "${url(projectId)}:rollback",
                scopes,
                body = JsonObject(mapOf("versionNumber" to JsonPrimitive(versionNumber))),
                retryable = false,
            ),
        )
        return TemplateWithEtag(parse(response.body), response.header("ETag") ?: "*")
    }

    suspend fun listVersions(projectId: String, scopes: Set<String>, pageToken: String?, pageSize: Int = 50): VersionsPage {
        val response = client.execute(
            ApiRequest(
                HttpMethod.Get,
                "${url(projectId)}:listVersions",
                scopes,
                query = buildList {
                    add("pageSize" to pageSize.toString())
                    pageToken?.let { add("pageToken" to it) }
                },
            ),
        )
        val obj = client.json.parseToJsonElement(response.body).jsonObject
        val versions = (obj["versions"] as? JsonArray).orEmpty().mapNotNull { RcVersionInfo.from(it as? JsonObject) }
        return VersionsPage(versions, (obj["nextPageToken"] as? JsonPrimitive)?.contentOrNull)
    }

    private fun parse(body: String): RcTemplate = try {
        RcTemplate(client.json.parseToJsonElement(body).jsonObject)
    } catch (e: Exception) {
        throw ApiError.Unknown(null, "Unexpected Remote Config response format")
    }
}
