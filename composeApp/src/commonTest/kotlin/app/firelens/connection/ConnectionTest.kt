package app.firelens.connection

import app.firelens.core.auth.AuthGrant
import app.firelens.core.auth.GoogleScopes
import app.firelens.core.auth.InMemorySecureStore
import app.firelens.core.auth.PlatformAuthorizer
import app.firelens.core.auth.SessionManager
import app.firelens.core.connection.Connection
import app.firelens.core.connection.ConnectionManager
import app.firelens.core.connection.ConnectionProblem
import app.firelens.core.connection.ConnectionRemovalHook
import app.firelens.core.connection.ConnectionStore
import app.firelens.core.network.ApiError
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class NoopAuthorizer : PlatformAuthorizer {
    override val configurationProblem: String? = null
    override suspend fun authorize(scopes: Set<String>, accountEmail: String?, interactive: Boolean, selectAccount: Boolean) =
        AuthGrant("unused", null, scopes)
    override suspend fun invalidate(accessToken: String) = Unit
    override suspend fun revoke(accountEmail: String?, accessToken: String?) = Unit
}

/** A secure store holding a signed-in Google session for [email] with a long-lived token. */
private fun signedInStore(email: String) = InMemorySecureStore().apply {
    put(
        "session",
        """{"account":{"id":"1","email":"$email"},"grantedScopes":["${GoogleScopes.FIREBASE_READONLY}"],""" +
            """"accessToken":"live-token","expiresAt":${Long.MAX_VALUE / 2}}""",
    )
}

private fun manager(store: InMemorySecureStore, hooks: List<ConnectionRemovalHook> = emptyList()): ConnectionManager {
    val session = SessionManager(NoopAuthorizer(), store, HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) }))
    return ConnectionManager(ConnectionStore(store), session, hooks).also { it.restore() }
}

private fun connection(id: String, email: String = "dev@example.com") =
    Connection(id = id, name = "", projectId = "my-app-$id", accountEmail = email)

class ConnectionStoreTest {
    @Test
    fun roundTripsConnectionsAndActiveId() {
        val secure = InMemorySecureStore()
        val store = ConnectionStore(secure)
        store.save(listOf(connection("a"), connection("b")))
        store.setActiveId("b")
        assertEquals(listOf("a", "b"), ConnectionStore(secure).load().map { it.id })
        assertEquals("b", store.activeId())
        store.setActiveId(null)
        assertNull(store.activeId())
    }

    @Test
    fun dropsLegacyPastedTokenConnectionsAndTheirTokens() {
        val secure = InMemorySecureStore()
        secure.put(
            "connections",
            """[{"id":"old","name":"Old","projectId":"p1","method":"MANUAL_TOKEN","tokenExpiresAt":1},""" +
                """{"id":"new","name":"New","projectId":"p2","method":"GOOGLE_OAUTH","accountEmail":"dev@example.com"}]""",
        )
        secure.put("conn:old:token", "ya29.secret")

        val loaded = ConnectionStore(secure).load()
        assertEquals(listOf("new"), loaded.map { it.id })
        assertNull(secure.get("conn:old:token"), "the pasted token must be wiped")
        assertTrue("MANUAL_TOKEN" !in secure.get("connections")!!, "the legacy entry is removed from storage too")
    }

    @Test
    fun corruptStorageLoadsAsEmptyInsteadOfCrashing() {
        val secure = InMemorySecureStore().apply { put("connections", "{not json") }
        assertTrue(ConnectionStore(secure).load().isEmpty())
    }

    @Test
    fun titleAndInitials() {
        assertEquals("my-app-a", connection("a").title)
        assertEquals("MA", connection("a").initials)
        assertEquals("PR", connection("a").copy(name = "Production release").initials)
    }
}

class ConnectionManagerTest {
    @Test
    fun firstSavedConnectionBecomesActive() = runTest {
        val m = manager(signedInStore("dev@example.com"))
        m.save(connection("a"))
        m.save(connection("b"))
        assertEquals("a", m.activeConnection.value?.id)
        m.setActive("b")
        assertEquals("b", m.activeConnection.value?.id)
    }

    @Test
    fun restoreReopensTheLastActiveConnection() = runTest {
        val secure = signedInStore("dev@example.com")
        manager(secure).apply { save(connection("a")); save(connection("b")); setActive("b") }
        assertEquals("b", manager(secure).activeConnection.value?.id)
    }

    @Test
    fun tokenComesFromTheSignedInAccount() = runTest {
        val m = manager(signedInStore("Dev@Example.com"))
        // During onboarding (no connection yet) the signed-in account lists its projects.
        assertEquals("live-token", m.accessToken(setOf(GoogleScopes.FIREBASE_READONLY), false))
        m.save(connection("a", email = "dev@example.com"))
        assertEquals("live-token", m.accessToken(setOf(GoogleScopes.FIREBASE_READONLY), false))
    }

    @Test
    fun connectionFromAnotherAccountAsksToSignInAgain() = runTest {
        val m = manager(signedInStore("someone@else.com"))
        m.save(connection("a", email = "dev@example.com"))
        val problem = assertFailsWith<ConnectionProblem.AccountMismatch> { m.accessToken(emptySet(), false) }
        assertEquals("dev@example.com", problem.expected)
    }

    @Test
    fun signedOutStates() = runTest {
        val m = manager(InMemorySecureStore())
        assertFailsWith<ApiError.NotSignedIn> { m.accessToken(emptySet(), false) }
        m.save(connection("a"))
        assertFailsWith<ConnectionProblem.AccountMismatch> { m.accessToken(emptySet(), false) }
    }

    @Test
    fun missingScopeRequiresConsentInsteadOfFailingSilently() = runTest {
        val m = manager(signedInStore("dev@example.com"))
        m.save(connection("a"))
        val error = assertFailsWith<ApiError.ConsentRequired> { m.accessToken(GoogleScopes.ANALYTICS, false) }
        assertEquals(GoogleScopes.ANALYTICS, error.scopes)
    }

    @Test
    fun removingClearsCachedDataAndSwitchesToAnotherConnection() = runTest {
        val wiped = mutableListOf<String>()
        val m = manager(signedInStore("dev@example.com"), hooks = listOf(ConnectionRemovalHook { wiped += it }))
        m.save(connection("a"))
        m.save(connection("b"))
        m.remove("a")
        assertEquals(listOf("a"), wiped)
        assertEquals("b", m.activeConnection.value?.id)
        m.remove("b")
        assertNull(m.activeConnection.value)
    }

    @Test
    fun signOutRemovesEverythingInMemoryAndOnDisk() = runTest {
        val secure = signedInStore("dev@example.com")
        val wiped = mutableListOf<String>()
        val m = manager(secure, hooks = listOf(ConnectionRemovalHook { wiped += it }))
        m.save(connection("a"))
        m.save(connection("b"))

        m.signOut()

        assertTrue(m.connections.value.isEmpty())
        assertNull(m.activeConnection.value)
        assertEquals(listOf("a", "b"), wiped, "cached data of every project is cleared")
        assertNull(secure.get("session"))
        // A fresh launch must agree with what the UI showed: nothing saved, signed out.
        val relaunched = manager(secure)
        assertTrue(relaunched.connections.value.isEmpty())
        assertFailsWith<ApiError.NotSignedIn> { relaunched.accessToken(emptySet(), false) }
    }

    @Test
    fun deselectReturnsToTheListWithoutDeleting() = runTest {
        val m = manager(signedInStore("dev@example.com"))
        m.save(connection("a"))
        m.deselect()
        assertNull(m.activeConnection.value)
        assertEquals(1, m.connections.value.size)
    }
}

class GoogleScopesTest {
    @Test
    fun signInRequestsOnlyReadOnlyScopes() {
        val scopes = GoogleScopes.DASHBOARD
        assertTrue(scopes.containsAll(GoogleScopes.SIGN_IN + GoogleScopes.ANALYTICS + GoogleScopes.USAGE + GoogleScopes.CRASHLYTICS_BIGQUERY))
        val notReadOnly = scopes.filterNot { it.endsWith("readonly") || it.endsWith("read-only") || it.endsWith(".read") || it in GoogleScopes.SIGN_IN }
        assertTrue(notReadOnly.isEmpty(), "write-capable scopes at sign-in: $notReadOnly")
        assertTrue(GoogleScopes.CLOUD_PLATFORM !in scopes, "Remote Config's broad scope is requested on first use only")
    }

    @Test
    fun remoteConfigUsesTheOnlyScopeItsApiAccepts() {
        // firebase.remoteconfig is rejected for user sign-in with "Error 400: invalid_scope".
        assertEquals(setOf("https://www.googleapis.com/auth/cloud-platform"), GoogleScopes.REMOTE_CONFIG)
        assertTrue(GoogleScopes.DASHBOARD.none { it.endsWith("firebase.remoteconfig") })
    }
}
