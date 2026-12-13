package org.stuvvion.stuvfact.core

import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.stuvvion.stuvfact.core.auth.AuthApi
import org.stuvvion.stuvfact.core.auth.AuthTokens
import org.stuvvion.stuvfact.core.auth.SessionManager
import org.stuvvion.stuvfact.core.auth.SessionState
import org.stuvvion.stuvfact.core.auth.TokenStore
import org.stuvvion.stuvfact.core.auth.b64url
import org.stuvvion.stuvfact.core.storage.InMemorySecureStorage

class SessionManagerTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val customerJwt = "h.${b64url("""{"sub":"c1","email":"ana@acme.ec","org_id":"o1","role":"OWNER"}""".encodeToByteArray())}.s"
    private val tokens = """{"accessToken":"$customerJwt","refreshToken":"r2","tokenType":"Bearer","expiresInSeconds":900}"""

    private fun manager(store: TokenStore, now: () -> Long = { 1_000L }, handler: MockRequestHandler): SessionManager =
        SessionManager(AuthApi(testConfig, mockClient(handler), now), store, now)

    @Test
    fun restoreWithoutTokensIsSignedOut() = runTest {
        val m = manager(TokenStore(InMemorySecureStorage())) { error("no network expected") }
        m.restore()
        assertIs<SessionState.SignedOut>(m.state.value)
    }

    @Test
    fun restoreKeepsValidTokensWithoutNetwork() = runTest {
        val store = TokenStore(InMemorySecureStorage()).apply { save(AuthTokens(customerJwt, "r1", expiresAtMs = 10_000_000L)) }
        val m = manager(store) { error("no network expected") }
        m.restore()
        assertEquals("o1", assertIs<SessionState.SignedIn>(m.state.value).user.organizationId)
    }

    @Test
    fun restoreRefreshesExpiredTokenAgainstManagementCustomerRealm() = runTest {
        val store = TokenStore(InMemorySecureStorage()).apply { save(AuthTokens("old", "r1", expiresAtMs = 500L)) }
        var url = ""
        val m = manager(store) { req -> url = req.url.toString(); respond(tokens, HttpStatusCode.OK, json) }
        m.restore()
        assertIs<SessionState.SignedIn>(m.state.value)
        assertEquals("http://management.test/api/v1/tenant/auth/refresh", url)
        assertEquals("r2", store.load()?.refreshToken)
        assertEquals(1_000L + 900_000L, store.load()?.expiresAtMs)
    }

    @Test
    fun rejectedRefreshClearsSession() = runTest {
        val store = TokenStore(InMemorySecureStorage()).apply { save(AuthTokens("old", "r1", expiresAtMs = 500L)) }
        val m = manager(store) { respond("""{"title":"Unauthorized","status":401}""", HttpStatusCode.Unauthorized, json) }
        m.restore()
        assertIs<SessionState.SignedOut>(m.state.value)
        assertNull(store.load())
    }

    @Test
    fun transientRefreshFailureKeepsTokens() = runTest {
        val store = TokenStore(InMemorySecureStorage()).apply { save(AuthTokens("old", "r1", expiresAtMs = 500L)) }
        val m = manager(store) { respond("""{"status":503}""", HttpStatusCode.ServiceUnavailable, json) }
        m.restore()
        assertIs<SessionState.SignedOut>(m.state.value)
        assertNotNull(store.load())
    }

    @Test
    fun signInStoresTokensAndSendsCredentials() = runTest {
        val store = TokenStore(InMemorySecureStorage())
        var body = ""
        var url = ""
        val m = manager(store) { req ->
            url = req.url.toString(); body = req.body.toByteArray().decodeToString()
            respond(tokens, HttpStatusCode.OK, json)
        }
        m.signIn(" ana@acme.ec ", "secret")
        val s = assertIs<SessionState.SignedIn>(m.state.value)
        assertEquals("ana@acme.ec", s.user.username)
        assertEquals("http://management.test/api/v1/tenant/auth/login", url)
        assertTrue(body.contains("\"email\":\"ana@acme.ec\""))
        assertNotNull(store.load())
    }

    @Test
    fun wrongCredentialsGiveGenericMessage() = runTest {
        val m = manager(TokenStore(InMemorySecureStorage())) { respond("""{"status":401}""", HttpStatusCode.Unauthorized, json) }
        m.signIn("ana@acme.ec", "bad")
        assertEquals("Correo o contraseña incorrectos", assertIs<SessionState.SignedOut>(m.state.value).message)
    }

    @Test
    fun blankCredentialsDoNotCallServer() = runTest {
        val m = manager(TokenStore(InMemorySecureStorage())) { error("no network expected") }
        m.signIn("", "")
        assertIs<SessionState.SignedOut>(m.state.value)
    }

    @Test
    fun signOutClearsLocalSessionEvenIfServerFails() = runTest {
        val store = TokenStore(InMemorySecureStorage()).apply { save(AuthTokens(customerJwt, "r1", expiresAtMs = 10_000_000L)) }
        var url = ""
        val m = manager(store) { req -> url = req.url.toString(); respond("", HttpStatusCode.InternalServerError) }
        m.restore()
        m.signOut()
        assertIs<SessionState.SignedOut>(m.state.value)
        assertNull(store.load())
        assertEquals("http://management.test/api/v1/tenant/auth/logout", url)
    }

    @Test
    fun concurrent401RefreshesOnlyOnce() = runTest {
        val store = TokenStore(InMemorySecureStorage()).apply { save(AuthTokens("a1", "r1", expiresAtMs = 10_000_000L)) }
        var calls = 0
        val m = manager(store) { calls++; respond(tokens, HttpStatusCode.OK, json) }
        val first = m.refreshAfterUnauthorized("a1")
        val second = m.refreshAfterUnauthorized("a1") // stale token already replaced: no second refresh
        assertEquals(1, calls)
        assertEquals(first?.accessToken, second?.accessToken)
    }
}
