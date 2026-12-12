package app.firelens.network

import app.firelens.core.connection.ConnectionProblem
import app.firelens.core.data.ProblemKind
import app.firelens.core.data.toProblem
import app.firelens.core.network.AccessTokenProvider
import app.firelens.core.network.ApiError
import app.firelens.core.network.ApiRequest
import app.firelens.core.network.GoogleApiClient
import app.firelens.core.network.SecureLogger
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class FakeTokens : AccessTokenProvider {
    var issued = 0
    val invalidated = mutableListOf<String>()
    override suspend fun accessToken(scopes: Set<String>, forceRefresh: Boolean) = "token-${++issued}"
    override suspend fun invalidate(token: String) { invalidated += token }
}

/** Serves [statuses] in order (repeating the last) and records every request. */
private class Server(vararg val statuses: Int) {
    val seen = mutableListOf<Pair<HttpMethod, String?>>()
    val engine = MockEngine { request ->
        seen += request.method to request.headers[HttpHeaders.Authorization]
        val status = statuses[(seen.size - 1).coerceAtMost(statuses.size - 1)]
        respond("""{"ok": true}""", HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))
    }
}

private fun client(server: Server, tokens: AccessTokenProvider = FakeTokens()) =
    GoogleApiClient(HttpClient(server.engine), tokens, SecureLogger(enabled = false))

private const val URL = "https://firebaseremoteconfig.googleapis.com/v1/projects/p/remoteConfig"

class GoogleApiClientTest {
    @Test
    fun productionWritesAreNeverRetriedAutomatically() = runTest {
        val server = Server(503)
        val error = assertFailsWith<ApiError.Server> {
            client(server).execute(ApiRequest(HttpMethod.Put, URL, emptySet(), body = JsonObject(emptyMap())))
        }
        assertEquals(503, error.httpStatus)
        assertEquals(1, server.seen.size, "a PUT must be sent exactly once")
    }

    @Test
    fun postIsNotRetriedOnRateLimitEither() = runTest {
        val server = Server(429)
        assertFailsWith<ApiError.RateLimited> { client(server).execute(ApiRequest(HttpMethod.Post, URL, emptySet())) }
        assertEquals(1, server.seen.size)
    }

    @Test
    fun readsRetryTransientFailures() = runTest {
        val server = Server(503, 500, 200)
        val response = client(server).execute(ApiRequest(HttpMethod.Get, URL, emptySet()))
        assertEquals(200, response.status)
        assertEquals(3, server.seen.size)
    }

    @Test
    fun readsGiveUpAfterTheRetryBudget() = runTest {
        val server = Server(503)
        assertFailsWith<ApiError.Server> { client(server).execute(ApiRequest(HttpMethod.Get, URL, emptySet())) }
        assertEquals(4, server.seen.size, "1 attempt + 3 retries")
    }

    @Test
    fun expiredTokenIsRefreshedOnceEvenForWrites() = runTest {
        val tokens = FakeTokens()
        val server = Server(401, 200)
        client(server, tokens).execute(ApiRequest(HttpMethod.Put, URL, emptySet()))
        assertEquals(listOf("Bearer token-1", "Bearer token-2"), server.seen.map { it.second })
        assertEquals(listOf("token-1"), tokens.invalidated)
    }

    @Test
    fun repeated401SurfacesAsUnauthorized() = runTest {
        val server = Server(401)
        assertFailsWith<ApiError.Unauthorized> { client(server).execute(ApiRequest(HttpMethod.Get, URL, emptySet())) }
        assertEquals(2, server.seen.size)
    }

    @Test
    fun staleETagIsAConflictNotARetry() = runTest {
        val server = Server(412)
        assertFailsWith<ApiError.PreconditionFailed> {
            client(server).execute(ApiRequest(HttpMethod.Put, URL, emptySet(), headers = mapOf(HttpHeaders.IfMatch to "etag-1")))
        }
        assertEquals(1, server.seen.size)
    }
}

class ApiErrorMappingTest {
    @Test
    fun disabledApiCarriesItsActivationLink() {
        val body = """
            {"error": {"code": 403, "message": "Firebase Remote Config API has not been used in project 1 before or it is disabled.",
              "status": "PERMISSION_DENIED",
              "details": [{"@type": "type.googleapis.com/google.rpc.ErrorInfo", "reason": "SERVICE_DISABLED",
                "metadata": {"activationUrl": "https://console.developers.google.com/apis/api/firebaseremoteconfig.googleapis.com/overview?project=1"}}]}}
        """.trimIndent()
        val error = assertIs<ApiError.Forbidden>(ApiError.fromResponse(403, body))
        assertTrue(error.isApiDisabled)
        assertEquals("API not enabled", error.title)
        val problem = error.toProblem()
        assertEquals(ProblemKind.API_DISABLED, problem.kind)
        assertTrue(problem.url!!.contains("firebaseremoteconfig"))
    }

    @Test
    fun insufficientScopeIsDistinguishedFromIam() {
        val scope = ApiError.fromResponse(403, """{"error": {"code": 403, "message": "Request had insufficient authentication scopes.", "details": [{"reason": "ACCESS_TOKEN_SCOPE_INSUFFICIENT"}]}}""")
        assertTrue(assertIs<ApiError.Forbidden>(scope).isScopeInsufficient)
        val iam = assertIs<ApiError.Forbidden>(ApiError.fromResponse(403, """{"error": {"code": 403, "message": "The caller does not have permission"}}"""))
        assertTrue(!iam.isScopeInsufficient && !iam.isApiDisabled)
    }

    @Test
    fun nonJsonBodiesStillMap() {
        assertIs<ApiError.Server>(ApiError.fromResponse(502, "<html>Bad gateway</html>"))
        assertEquals(30L, assertIs<ApiError.RateLimited>(ApiError.fromResponse(429, "", retryAfter = "30")).retryAfterSeconds)
    }

    @Test
    fun connectionProblemsMapToRemedies() {
        assertEquals(ProblemKind.RECONNECT, ConnectionProblem.AccountMismatch("dev@example.com").toProblem().kind)
        assertEquals(ProblemKind.NO_CONNECTION, ConnectionProblem.None().toProblem().kind)
        assertEquals(ProblemKind.CONSENT, ApiError.ConsentRequired(setOf("scope")).toProblem().kind)
    }
}
