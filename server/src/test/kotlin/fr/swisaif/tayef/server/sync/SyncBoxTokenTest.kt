package fr.swisaif.tayef.server.sync

import fr.swisaif.tayef.server.Database
import fr.swisaif.tayef.server.TestDatabase
import fr.swisaif.tayef.server.auth.AccountStatus
import fr.swisaif.tayef.server.auth.AccountStore
import fr.swisaif.tayef.server.auth.Argon2Params
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.LoginResult
import fr.swisaif.tayef.server.auth.LoginThrottle
import fr.swisaif.tayef.server.auth.PasswordHasher
import fr.swisaif.tayef.server.auth.SESSION_COOKIE
import fr.swisaif.tayef.server.auth.TestClock
import fr.swisaif.tayef.server.device.ApproveResult
import fr.swisaif.tayef.server.device.CodeResult
import fr.swisaif.tayef.server.device.DeviceService
import fr.swisaif.tayef.server.device.DeviceStore
import fr.swisaif.tayef.server.device.TokenResult
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import javax.sql.DataSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #171 : la box se sert de son jeton (`Authorization: Bearer`) pour la reprise et les favoris du ticket #170, sur
 * le même compte que la session web ; jeton inconnu, révoqué ou compte suspendu → refusé tout de suite. PostgreSQL réel.
 */
class SyncBoxTokenTest {

    private val origin = "https://example.invalid"
    private val password = "fixture_account_password_not_real"
    private val clock = TestClock()
    private val sources = HashMap<Long, String>()

    private class Server(val dataSource: DataSource, val auth: AuthService, val devices: DeviceService)

    private fun flow(maxBearerCallsPerMinute: Int = 120, block: suspend ApplicationTestBuilder.(Server) -> Unit) {
        val (_, dataSource) = TestDatabase.fresh()
        Database.migrate(dataSource)
        val auth = AuthService(AccountStore(dataSource), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val devices = DeviceService(DeviceStore(dataSource), clock, approvals = LoginThrottle(clock), maxBearerCallsPerMinute = maxBearerCallsPerMinute)
        val sync = SyncService({ id -> sources[id] }, SyncStore(dataSource), clock)
        val server = Server(dataSource, auth, devices)
        testApplication {
            application { tayefModule(server.dataSource, server.auth, origin, sync = sync, devices = devices) }
            block(server)
        }
    }

    /** Compte actif avec un abonnement ; rend son numéro et une session web. */
    private fun account(server: Server, email: String): Pair<Long, String> = runBlocking {
        server.auth.request(email, password)
        val id = server.auth.accounts(AccountStatus.PENDING).items.single { it.email == email }.id
        server.auth.decide(id, AccountStatus.ACTIVE)
        sources[id] = "source-$email"
        id to (server.auth.login(email, password) as LoginResult.Success).token
    }

    /** Jeton d'une box connectée au compte [accountId] (code créé, validé, sondé). */
    private fun box(server: Server, accountId: Long): String = runBlocking {
        val code = (server.devices.createCode("Salon") as CodeResult.Created).code
        assertTrue(server.devices.approve(accountId, code.userCode) is ApproveResult.Approved)
        (server.devices.poll(code.deviceCode) as TokenResult.Granted).token
    }

    private suspend fun HttpClient.read(path: String, bearer: String? = null, session: String? = null): HttpResponse = get(path) {
        bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        session?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
    }

    private suspend fun HttpClient.send(path: String, body: String, bearer: String? = null, from: String? = null): HttpResponse = put(path) {
        from?.let { header(HttpHeaders.Origin, it) }
        bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private fun episode(position: Long, updatedAt: Long) =
        """{"type":"EPISODE","contentId":"1201","seriesId":"77","season":1,"episode":3,"positionMs":$position,"durationMs":2400000,"updatedAt":$updatedAt}"""

    private fun items(vararg item: String) = item.joinToString(",", """{"items":[""", "]}")

    @Test
    fun `a box writes with its token and the web session of the same account reads it, and the other way round`() = flow { server ->
        val (id, web) = account(server, "ami@example.invalid")
        val token = box(server, id)
        val t = clock.now - 60_000

        val written = client.send("/api/me/progress", items(episode(90_000, t)), bearer = token)
        assertEquals(written.bodyAsText(), HttpStatusCode.OK, written.status)
        assertEquals("""{"accepted":1,"ignored":0}""", written.bodyAsText())
        val seenByWeb = client.read("/api/me/progress", session = web)
        assertEquals(HttpStatusCode.OK, seenByWeb.status)
        assertTrue(seenByWeb.bodyAsText(), seenByWeb.bodyAsText().contains("\"positionMs\":90000"))

        val favorite = items("""{"type":"MOVIE","id":"9","title":"Film","updatedAt":1}""")
        assertEquals(HttpStatusCode.OK, client.send("/api/me/favorites", favorite, bearer = token).status)
        val seenByBox = client.read("/api/me/favorites", bearer = token)
        assertEquals(HttpStatusCode.OK, seenByBox.status)
        assertTrue(seenByBox.bodyAsText(), seenByBox.bodyAsText().contains("\"id\":\"9\""))
        assertTrue("la box lit aussi la reprise", client.read("/api/me/progress", bearer = token).bodyAsText().contains("\"positionMs\":90000"))
    }

    @Test
    fun `a box only reaches its own account, and a token beats a cookie`() = flow { server ->
        val (mine, _) = account(server, "ami@example.invalid")
        val (_, otherWeb) = account(server, "autre@example.invalid")
        val token = box(server, mine)
        val t = clock.now - 60_000
        assertEquals(HttpStatusCode.OK, client.send("/api/me/progress", items(episode(30_000, t)), bearer = token).status)

        val both = client.read("/api/me/progress", bearer = token, session = otherWeb)
        assertEquals("le jeton prime : les données de son compte", HttpStatusCode.OK, both.status)
        assertTrue(both.bodyAsText(), both.bodyAsText().contains("\"positionMs\":30000"))
        assertEquals(
            "un jeton inconnu ne se rabat pas sur la session du cookie",
            HttpStatusCode.Unauthorized,
            client.read("/api/me/progress", bearer = "jeton_inconnu", session = otherWeb).status,
        )
        assertFalse("l'autre compte ne voit rien", client.read("/api/me/progress", session = otherWeb).bodyAsText().contains("30000"))
    }

    @Test
    fun `unknown, malformed, revoked and suspended tokens are refused at once`() = flow { server ->
        val (id, _) = account(server, "ami@example.invalid")
        val token = box(server, id)
        assertEquals(HttpStatusCode.OK, client.read("/api/me/progress", bearer = token).status)

        assertEquals(HttpStatusCode.Unauthorized, client.read("/api/me/progress").status)
        assertEquals(HttpStatusCode.Unauthorized, client.read("/api/me/progress", bearer = "jeton_inconnu").status)
        assertEquals(HttpStatusCode.Unauthorized, client.send("/api/me/favorites", items(), bearer = "jeton_inconnu").status)

        server.auth.decide(id, AccountStatus.SUSPENDED)
        assertEquals("compte suspendu : refusé tout de suite", HttpStatusCode.Unauthorized, client.read("/api/me/progress", bearer = token).status)
        assertEquals(HttpStatusCode.Unauthorized, client.send("/api/me/progress", items(episode(1, 1)), bearer = token).status)
        server.auth.decide(id, AccountStatus.ACTIVE)
        assertEquals("l'ancien jeton reste révoqué après réactivation", HttpStatusCode.Unauthorized, client.read("/api/me/progress", bearer = token).status)
    }

    @Test
    fun `a revoked box loses access, and a write from another site is still refused`() = flow { server ->
        val (id, _) = account(server, "ami@example.invalid")
        val token = box(server, id)
        val crossSite = client.send("/api/me/progress", items(episode(1, clock.now - 1_000)), bearer = token, from = "https://evil.example.invalid")
        assertEquals(HttpStatusCode.Forbidden, crossSite.status)

        val deviceId = server.devices.devices(id).single().id
        assertTrue(server.devices.revoke(id, deviceId))
        assertEquals(HttpStatusCode.Unauthorized, client.read("/api/me/progress", bearer = token).status)
    }

    @Test
    fun `a token is limited in calls per minute`() = flow(maxBearerCallsPerMinute = 2) { server ->
        val (id, _) = account(server, "ami@example.invalid")
        val token = box(server, id)
        assertEquals(HttpStatusCode.OK, client.read("/api/me/progress", bearer = token).status)
        assertEquals(HttpStatusCode.OK, client.read("/api/me/favorites", bearer = token).status)
        val limited = client.read("/api/me/progress", bearer = token)
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertEquals("60", limited.headers[HttpHeaders.RetryAfter])
        clock.now += 60_000
        assertEquals(HttpStatusCode.OK, client.read("/api/me/progress", bearer = token).status)
    }
}
