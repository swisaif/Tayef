package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.server.Database
import fr.swisaif.tayef.server.TestDatabase
import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #162 : limites par client réel derrière Caddy, contre PostgreSQL réel. Il n'y a pas de vraie connexion dans les
 * essais : le pair direct est fixé (« Caddy » = 172.30.0.10), le client vient de `X-Forwarded-For` comme en production.
 */
class ClientLimitTest {

    private val origin = "https://example.invalid"
    private val clock = TestClock()
    private val caddy = "172.30.0.10"

    private fun flow(trusted: String?, block: suspend ApplicationTestBuilder.(AuthService) -> Unit) {
        val (_, dataSource) = TestDatabase.fresh()
        Database.migrate(dataSource)
        val auth = AuthService(AccountStore(dataSource), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val guard = ClientGuard(TrustedProxies.parse(trusted), clock, peerOf = { caddy })
        testApplication {
            application { tayefModule(dataSource, auth, origin, clientGuard = guard) }
            block(auth)
        }
    }

    private suspend fun HttpClient.login(email: String, password: String, forwardedFor: String?): HttpResponse = post("/api/session") {
        header(HttpHeaders.Origin, origin)
        forwardedFor?.let { header("X-Forwarded-For", it) }
        contentType(ContentType.Application.Json)
        setBody("""{"email":"$email","password":"$password"}""")
    }

    private suspend fun HttpClient.request(email: String, forwardedFor: String): HttpResponse = post("/api/accounts") {
        header(HttpHeaders.Origin, origin)
        header("X-Forwarded-For", forwardedFor)
        contentType(ContentType.Application.Json)
        setBody("""{"email":"$email","password":"fixture_account_password_not_real"}""")
    }

    @Test
    fun `twenty failures from one client block it, whatever the address tried, and another client still passes`() = flow(caddy) {
        repeat(20) { i -> assertEquals(HttpStatusCode.Unauthorized, client.login("essai$i@example.invalid", "mauvais_mot_de_passe", "198.51.100.7").status) }
        val blocked = client.login("encore@example.invalid", "mauvais_mot_de_passe", "198.51.100.7")
        assertEquals(HttpStatusCode.TooManyRequests, blocked.status)
        assertEquals("""{"error":"too_many_attempts"}""", blocked.bodyAsText())
        assertEquals("900", blocked.headers[HttpHeaders.RetryAfter])
        assertEquals(HttpStatusCode.Unauthorized, client.login("autre@example.invalid", "mauvais_mot_de_passe", "203.0.113.9").status)

        clock.now += 15 * 60 * 1000L
        assertEquals(HttpStatusCode.Unauthorized, client.login("encore@example.invalid", "mauvais_mot_de_passe", "198.51.100.7").status)
    }

    @Test
    fun `a client cannot escape the limit by writing its own X-Forwarded-For`() = flow(caddy) {
        // Le client écrit une fausse adresse à gauche ; Caddy ajoute la vraie à droite.
        repeat(20) { i -> client.login("essai$i@example.invalid", "mauvais_mot_de_passe", "192.0.2.$i, 198.51.100.7") }
        assertEquals(HttpStatusCode.TooManyRequests, client.login("encore@example.invalid", "mauvais_mot_de_passe", "192.0.2.200, 198.51.100.7").status)
    }

    @Test
    fun `without trusted proxy the header is ignored and the peer is the client`() = flow(null) {
        repeat(20) { i -> client.login("essai$i@example.invalid", "mauvais_mot_de_passe", "203.0.113.$i") }
        assertEquals(HttpStatusCode.TooManyRequests, client.login("encore@example.invalid", "mauvais_mot_de_passe", "203.0.113.250").status)
    }

    @Test
    fun `an IPv6 client is limited by its 64-bit prefix`() = flow(caddy) {
        repeat(20) { i -> client.login("essai$i@example.invalid", "mauvais_mot_de_passe", "2001:db8:1:2::${i + 1}") }
        assertEquals(HttpStatusCode.TooManyRequests, client.login("encore@example.invalid", "mauvais_mot_de_passe", "2001:db8:1:2:ffff::1").status)
        assertEquals(HttpStatusCode.Unauthorized, client.login("encore@example.invalid", "mauvais_mot_de_passe", "2001:db8:1:3::1").status)
    }

    @Test
    fun `a successful login is not a failure`() = flow(caddy) { auth ->
        runBlocking { auth.bootstrapAdmin("admin@example.invalid", "fixture_admin_password_not_real") }
        repeat(25) { assertEquals(HttpStatusCode.OK, client.login("admin@example.invalid", "fixture_admin_password_not_real", "198.51.100.7").status) }
    }

    @Test
    fun `five account requests per hour and per client, same answer as the global cap`() = flow(caddy) {
        repeat(5) { i -> assertEquals(HttpStatusCode.Accepted, client.request("demande$i@example.invalid", "198.51.100.7").status) }
        val sixth = client.request("demande6@example.invalid", "198.51.100.7")
        assertEquals(HttpStatusCode.TooManyRequests, sixth.status)
        assertEquals("""{"error":"too_many_requests"}""", sixth.bodyAsText())
        assertEquals("3600", sixth.headers[HttpHeaders.RetryAfter])
        assertEquals(HttpStatusCode.Accepted, client.request("demande7@example.invalid", "203.0.113.9").status)
        clock.now += 60 * 60 * 1000L
        assertEquals(HttpStatusCode.Accepted, client.request("demande8@example.invalid", "198.51.100.7").status)
    }

    @Test
    fun `the client address is never written in the log`() = flow(caddy) {
        val logs = captureLogs {
            runBlocking {
                repeat(21) { i -> client.login("essai$i@example.invalid", "mauvais_mot_de_passe", "198.51.100.7") }
                repeat(6) { i -> client.request("demande$i@example.invalid", "203.0.113.9") }
            }
        }
        assertTrue(logs.any { it.contains("/api/session -> 429") })
        assertFalse(logs.joinToString("\n"), logs.any { it.contains("198.51.100.7") || it.contains("203.0.113.9") || it.contains(caddy) })
    }

    @Test
    fun `the limiter forgets the oldest keys beyond its size`() {
        val window = RateWindow(clock, max = 1, windowMs = 60_000, maxKeys = 3)
        listOf("a", "b", "c", "d").forEach(window::hit)
        assertEquals(3, window.size())
        assertEquals(0L, window.waitMs("a"))
        assertEquals(60_000L, window.waitMs("d"))
    }
}
