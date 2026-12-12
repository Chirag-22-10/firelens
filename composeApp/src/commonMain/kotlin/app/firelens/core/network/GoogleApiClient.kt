package app.firelens.core.network

import app.firelens.core.util.nowMillis
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.content.TextContent
import io.ktor.http.takeFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.random.Random

/** Supplies OAuth access tokens. Implemented by the session manager. */
interface AccessTokenProvider {
    /** Returns a valid token covering [scopes]; throws [ApiError.ConsentRequired] if consent is missing. */
    suspend fun accessToken(scopes: Set<String>, forceRefresh: Boolean = false): String

    /** Drops a token the server rejected so that the next call fetches a fresh one. */
    suspend fun invalidate(token: String)
}

data class ApiRequest(
    val method: HttpMethod,
    val url: String,
    val scopes: Set<String>,
    val query: List<Pair<String, String>> = emptyList(),
    val body: JsonElement? = null,
    val headers: Map<String, String> = emptyMap(),
    /**
     * Whether transient failures may be retried. Defaults to true only for GET.
     * Production writes (Remote Config publish/rollback) must never set this.
     */
    val retryable: Boolean = method == HttpMethod.Get,
)

data class ApiResponse(val status: Int, val body: String, val headers: Map<String, String>) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
}

data class RetryPolicy(val maxRetries: Int = 3, val baseDelayMs: Long = 500, val maxDelayMs: Long = 8_000) {
    fun delayFor(attempt: Int, retryAfterSeconds: Long?): Long {
        retryAfterSeconds?.let { return (it * 1000).coerceAtMost(maxDelayMs * 4) }
        val exp = baseDelayMs * (1L shl attempt.coerceAtMost(10))
        return exp.coerceAtMost(maxDelayMs) + Random.nextLong(0, baseDelayMs.coerceAtLeast(1))
    }
}

/**
 * Centralised client for Google REST APIs: bearer auth, token refresh on 401,
 * exponential backoff for idempotent requests, structured errors and redacted logging.
 * Cancellation propagates from the calling coroutine (ViewModel scope).
 */
class GoogleApiClient(
    private val http: HttpClient,
    private val tokens: AccessTokenProvider,
    private val logger: SecureLogger,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
) {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    suspend fun execute(request: ApiRequest): ApiResponse {
        var attempt = 0
        var refreshedToken = false
        while (true) {
            val token = tokens.accessToken(request.scopes, forceRefresh = false)
            val started = nowMillis()
            val response = try {
                val resp = http.request {
                    method = request.method
                    url {
                        takeFrom(URLBuilder(request.url))
                        request.query.forEach { (k, v) -> parameters.append(k, v) }
                    }
                    header(HttpHeaders.Authorization, "Bearer $token")
                    header(HttpHeaders.Accept, "application/json")
                    request.headers.forEach { (k, v) -> header(k, v) }
                    request.body?.let { setBody(TextContent(it.toString(), ContentType.Application.Json)) }
                }
                ApiResponse(
                    status = resp.status.value,
                    body = resp.bodyAsText(),
                    headers = resp.headers.entries().associate { it.key to it.value.joinToString(",") },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logger.log(request.method, request.url, null, nowMillis() - started)
                if (request.retryable && attempt < retryPolicy.maxRetries) {
                    delay(retryPolicy.delayFor(attempt++, null))
                    continue
                }
                throw ApiError.Network(e)
            }
            logger.log(request.method, request.url, response.status, nowMillis() - started, response.takeIf { it.status !in 200..299 }?.body)

            when {
                response.status in 200..299 -> return response
                response.status == 401 && !refreshedToken -> {
                    // A 401 means the request was rejected before being applied, so one retry is safe even for writes.
                    refreshedToken = true
                    tokens.invalidate(token)
                }
                request.retryable && attempt < retryPolicy.maxRetries && response.status in RETRYABLE -> {
                    val retryAfter = response.header(HttpHeaders.RetryAfter)?.trim()?.toLongOrNull()
                    delay(retryPolicy.delayFor(attempt++, retryAfter))
                }
                else -> throw ApiError.fromResponse(response.status, response.body, response.header(HttpHeaders.RetryAfter))
            }
        }
    }

    suspend fun <T> get(
        url: String,
        scopes: Set<String>,
        deserializer: DeserializationStrategy<T>,
        query: List<Pair<String, String>> = emptyList(),
    ): T = json.decodeFromString(deserializer, execute(ApiRequest(HttpMethod.Get, url, scopes, query)).body)

    suspend fun <T> post(
        url: String,
        scopes: Set<String>,
        body: JsonElement,
        deserializer: DeserializationStrategy<T>,
        retryable: Boolean,
        query: List<Pair<String, String>> = emptyList(),
    ): T = json.decodeFromString(
        deserializer,
        execute(ApiRequest(HttpMethod.Post, url, scopes, query, body, retryable = retryable)).body,
    )

    /** Follows `nextPageToken` pagination up to [maxPages] pages. */
    suspend fun <P, T> paginate(
        maxPages: Int = 20,
        fetch: suspend (pageToken: String?) -> P,
        items: (P) -> List<T>,
        nextToken: (P) -> String?,
    ): List<T> {
        val all = mutableListOf<T>()
        var token: String? = null
        var pages = 0
        do {
            val page = fetch(token)
            all += items(page)
            token = nextToken(page)?.takeIf { it.isNotBlank() }
            pages++
        } while (token != null && pages < maxPages)
        return all
    }

    companion object {
        private val RETRYABLE = setOf(429, 500, 502, 503, 504)
    }
}

/** Logs request metadata only: never headers, bodies, tokens or query strings. */
class SecureLogger(private val enabled: Boolean) {
    /** For failures, [errorBody] contributes only Google's error reason and message, never the request. */
    fun log(method: HttpMethod, url: String, status: Int?, durationMs: Long, errorBody: String? = null) {
        if (!enabled) return
        val safe = url.substringBefore('?')
        val why = if (status != null && errorBody != null) {
            ApiError.fromResponse(status, errorBody).let { e ->
                val reason = (e as? ApiError.Forbidden)?.reason ?: (e as? ApiError.BadRequest)?.reason
                " [" + listOfNotNull(reason, e.message?.take(240)).joinToString(": ") + "]"
            }
        } else ""
        println("FireLens HTTP ${method.value} $safe -> ${status ?: "network error"} (${durationMs}ms)$why")
    }
}
