package fr.swisaif.tayef.server.device

import fr.swisaif.tayef.server.TestDatabase
import fr.swisaif.tayef.server.auth.AccountStatus
import fr.swisaif.tayef.server.auth.AccountStore
import fr.swisaif.tayef.server.auth.Argon2Params
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.LoginThrottle
import fr.swisaif.tayef.server.auth.PasswordHasher
import fr.swisaif.tayef.server.auth.SESSION_COOKIE
import fr.swisaif.tayef.server.auth.TestClock
import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.request.delete
import io.ktor.client.request.get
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
import javax.sql.DataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #171 : connexion de la box par code affiché, contre une vraie base PostgreSQL — code, validation par le
 * navigateur, jeton rendu une seule fois, expiration, essais limités, compte suspendu, révocation, et rien de secret en base,
 * dans les réponses de liste ni dans le journal. Adresses et mots de passe fictifs.
 */
class DeviceFlowTest {

    private val origin = "https://example.invalid"
    private val adminPassword = "fixture_admin_password_not_real"
    private val userPassword = "fixture_password_not_real"
    private val clock = TestClock()

    private class Server(val dataSource: DataSource, val auth: AuthService, val store: AccountStore, val devices: DeviceService)

    private fun newServer(
        maxCodesPerWindow: Int = 60,
        maxPending: Int = 1_000,
        maxBearerCallsPerMinute: Int = 120,
    ): Server {
        val (_, dataSource) = TestDatabase.fresh()
        fr.swisaif.tayef.server.Database.migrate(dataSource)
        val store = AccountStore(dataSource)
        // Hachage peu coûteux : seul le parcours des codes est testé ici.
        val auth = AuthService(store, PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val devices = DeviceService(
            DeviceStore(dataSource), clock, approvals = LoginThrottle(clock),
            maxCodesPerWindow = maxCodesPerWindow, maxPending = maxPending, maxBearerCallsPerMinute = maxBearerCallsPerMinute,
        )
        return Server(dataSource, auth, store, devices)
    }

    private fun flow(server: Server = newServer(), block: suspend ApplicationTestBuilder.(Server) -> Unit) {
        testApplication {
            application { tayefModule(server.dataSource, server.auth, origin, devices = server.devices) }
            block(server)
        }
    }

    private suspend fun ApplicationTestBuilder.post(
        path: String,
        body: String,
        cookie: String? = null,
        from: String? = null,
    ): HttpResponse = client.post(path) {
        contentType(ContentType.Application.Json)
        from?.let { header(HttpHeaders.Origin, it) }
        cookie?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
        setBody(body)
    }

    private suspend fun ApplicationTestBuilder.login(email: String, password: String): String {
        val response = post("/api/session", """{"email":"$email","password":"$password"}""", from = origin)
        assertEquals(response.bodyAsText(), HttpStatusCode.OK, response.status)
        val cookie = response.headers.getAll(HttpHeaders.SetCookie).orEmpty().single { it.startsWith("$SESSION_COOKIE=") }
        return cookie.substringAfter("=").substringBefore(";")
    }

    /** Un compte actif (demande, puis décision directe en base) et sa session web. */
    private suspend fun ApplicationTestBuilder.activeUser(server: Server, email: String): Pair<Long, String> {
        assertEquals(AuthService.RequestResult.ACCEPTED, server.auth.request(email, userPassword))
        val id = checkNotNull(server.store.byEmailKey(email)).id
        server.store.decide(id, AccountStatus.ACTIVE, clock.now)
        return id to login(email, userPassword)
    }

    private class Code(val deviceCode: String, val userCode: String)

    private suspend fun ApplicationTestBuilder.newCode(name: String = "Xiaomi TV Box"): Code {
        val response = post("/api/device/code", """{"name":"$name"}""")
        assertEquals(response.bodyAsText(), HttpStatusCode.OK, response.status)
        val json = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        assertEquals(600, json.getValue("expiresIn").jsonPrimitive.int)
        assertEquals(5, json.getValue("interval").jsonPrimitive.int)
        return Code(json.getValue("deviceCode").jsonPrimitive.content, json.getValue("userCode").jsonPrimitive.content)
    }

    private suspend fun ApplicationTestBuilder.approve(code: String, session: String?, from: String? = origin) =
        post("/api/device/approve", """{"userCode":"$code"}""", cookie = session, from = from)

    private suspend fun ApplicationTestBuilder.poll(deviceCode: String) = post("/api/device/token", """{"deviceCode":"$deviceCode"}""")

    private fun HttpResponse.error(body: String): String = Json.parseToJsonElement(body).jsonObject.getValue("error").jsonPrimitive.content

    private suspend fun ApplicationTestBuilder.me(token: String) = client.get("/api/device/me") { header(HttpHeaders.Authorization, "Bearer $token") }

    private suspend fun ApplicationTestBuilder.tokenOf(response: HttpResponse): String =
        Json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("token").jsonPrimitive.content

    /** Code créé, validé par [session], puis sondé jusqu'au jeton : le jeton de la box. */
    private suspend fun ApplicationTestBuilder.connect(session: String, name: String = "Xiaomi TV Box"): String {
        val code = newCode(name)
        assertEquals(HttpStatusCode.OK, approve(code.userCode, session).status)
        val granted = poll(code.deviceCode)
        assertEquals(granted.bodyAsText(), HttpStatusCode.OK, granted.status)
        return tokenOf(granted)
    }

    @Test
    fun `a box connects with a displayed code, gets its token once, and the token works`() = flow { server ->
        val (_, session) = activeUser(server, "ami@example.invalid")
        val code = newCode()
        assertEquals(DeviceService.USER_CODE_LENGTH, code.userCode.length)
        assertTrue(code.userCode.all { it in DeviceService.USER_CODE_ALPHABET })

        val pending = poll(code.deviceCode)
        assertEquals(HttpStatusCode.BadRequest, pending.status)
        assertEquals("authorization_pending", pending.error(pending.bodyAsText()))

        // Saisie tolérante : minuscules, tiret, espace.
        val typed = code.userCode.take(4).lowercase() + "-" + code.userCode.drop(4)
        val approved = approve(typed, session)
        assertEquals(approved.bodyAsText(), HttpStatusCode.OK, approved.status)
        assertEquals("""{"device":"Xiaomi TV Box"}""", approved.bodyAsText())

        clock.now += 5_000
        val granted = poll(code.deviceCode)
        assertEquals(granted.bodyAsText(), HttpStatusCode.OK, granted.status)
        assertEquals("no-store", granted.headers[HttpHeaders.CacheControl])
        val token = tokenOf(granted)

        val identity = me(token)
        assertEquals(HttpStatusCode.OK, identity.status)
        assertTrue(identity.bodyAsText(), identity.bodyAsText().contains("\"email\":\"ami@example.invalid\""))
        assertTrue(identity.bodyAsText().contains("\"device\":\"Xiaomi TV Box\""))

        clock.now += 5_000
        val again = poll(code.deviceCode)
        assertEquals("le jeton n'est rendu qu'une fois : le code est consommé", "expired_token", again.error(again.bodyAsText()))
        assertFalse(again.bodyAsText().contains(token))
    }

    @Test
    fun `polling faster than the announced interval is told to slow down`() = flow { _ ->
        val code = newCode()
        assertEquals("authorization_pending", poll(code.deviceCode).let { it.error(it.bodyAsText()) })
        clock.now += 2_000
        assertEquals("slow_down", poll(code.deviceCode).let { it.error(it.bodyAsText()) })
        clock.now += 5_000
        assertEquals("authorization_pending", poll(code.deviceCode).let { it.error(it.bodyAsText()) })
    }

    @Test
    fun `an expired code is refused for both the approval and the token, and creates nothing`() = flow { server ->
        val (_, session) = activeUser(server, "ami@example.invalid")
        val stale = newCode()
        val approvedInTime = newCode()
        assertEquals(HttpStatusCode.OK, approve(approvedInTime.userCode, session).status)

        clock.now += 10 * 60_000L + 1
        val late = approve(stale.userCode, session)
        assertEquals(HttpStatusCode.NotFound, late.status)
        assertEquals("code_not_found", late.error(late.bodyAsText()))
        assertEquals("expired_token", poll(stale.deviceCode).let { it.error(it.bodyAsText()) })

        // Validé à temps mais sondé trop tard : aucun jeton n'est créé.
        val tooLate = poll(approvedInTime.deviceCode)
        assertEquals("expired_token", tooLate.error(tooLate.bodyAsText()))
        assertEquals("aucune box créée", 0, server.devices.devices(checkNotNull(server.store.byEmailKey("ami@example.invalid")).id).size)
    }

    @Test
    fun `a code validated once cannot be validated again, and a wrong code is not found`() = flow { server ->
        val (_, first) = activeUser(server, "ami@example.invalid")
        val (_, second) = activeUser(server, "autre@example.invalid")
        val code = newCode()

        assertEquals(HttpStatusCode.OK, approve(code.userCode, first).status)
        assertEquals("déjà validé par un autre compte", HttpStatusCode.NotFound, approve(code.userCode, second).status)
        assertEquals(HttpStatusCode.NotFound, approve("AAAAAAAA", second).status)

        clock.now += 5_000
        val token = tokenOf(poll(code.deviceCode))
        val identity = me(token).bodyAsText()
        assertTrue("la box appartient au compte qui a validé", identity.contains("ami@example.invalid"))
    }

    @Test
    fun `wrong codes are counted per account, block it for a while, then it opens again`() = flow { server ->
        val (_, session) = activeUser(server, "ami@example.invalid")
        val code = newCode()

        repeat(5) { assertEquals(HttpStatusCode.NotFound, approve("AAAAAAAA", session).status) }
        val blocked = approve(code.userCode, session)
        assertEquals("même le bon code est refusé pendant le blocage", HttpStatusCode.TooManyRequests, blocked.status)
        assertEquals("60", blocked.headers[HttpHeaders.RetryAfter])

        clock.now += LoginThrottle.MINUTE_MS
        assertEquals(HttpStatusCode.OK, approve(code.userCode, session).status)
    }

    @Test
    fun `a malformed code is refused without counting as an attempt`() = flow { server ->
        val (_, session) = activeUser(server, "ami@example.invalid")
        val code = newCode()
        for (bad in listOf("", "ABC", "ABCDEFGH1", "0O1IABCD", "abcd efgh ijkl mnop qrst uvwx yz")) {
            val response = approve(bad, session)
            assertEquals(bad, HttpStatusCode.BadRequest, response.status)
            assertEquals("invalid_code", response.error(response.bodyAsText()))
        }
        assertEquals("dix refus de forme n'ont pas bloqué le compte", HttpStatusCode.OK, approve(code.userCode, session).status)
    }

    @Test
    fun `approving needs a web session and the site origin`() = flow { server ->
        val (_, session) = activeUser(server, "ami@example.invalid")
        val code = newCode()

        assertEquals(HttpStatusCode.Unauthorized, approve(code.userCode, session = null).status)
        assertEquals(HttpStatusCode.Forbidden, approve(code.userCode, session, from = "https://evil.example.invalid").status)
        assertEquals("cookie sans origine", HttpStatusCode.Forbidden, approve(code.userCode, session, from = null).status)
        assertEquals("rien n'a été validé", "authorization_pending", poll(code.deviceCode).let { it.error(it.bodyAsText()) })

        assertEquals(HttpStatusCode.OK, approve(code.userCode, session).status)
    }

    @Test
    fun `a suspended account loses its boxes at once, and cannot finish a pending connection`() = flow { server ->
        val (id, session) = activeUser(server, "ami@example.invalid")
        val token = connect(session)
        assertEquals(HttpStatusCode.OK, me(token).status)

        val pending = newCode()
        assertEquals(HttpStatusCode.OK, approve(pending.userCode, session).status)

        server.auth.decide(id, AccountStatus.SUSPENDED)

        assertEquals("jeton refusé immédiatement", HttpStatusCode.Unauthorized, me(token).status)
        assertTrue("la box n'est plus listée", server.devices.devices(id).isEmpty())
        clock.now += 5_000
        val denied = poll(pending.deviceCode)
        assertEquals(HttpStatusCode.Forbidden, denied.status)
        assertEquals("access_denied", denied.error(denied.bodyAsText()))
        assertTrue("aucun jeton créé pour un compte suspendu", server.devices.devices(id).isEmpty())

        // Réactivé : l'ancien jeton reste révoqué (il faut reconnecter la box).
        server.auth.decide(id, AccountStatus.ACTIVE)
        assertEquals(HttpStatusCode.Unauthorized, me(token).status)
    }

    @Test
    fun `the list shows the boxes without any secret, and revoking works only on one's own box`() = flow { server ->
        val (_, session) = activeUser(server, "ami@example.invalid")
        val (_, other) = activeUser(server, "autre@example.invalid")
        val token = connect(session, name = "Salon")
        connect(other, name = "Chambre")

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/me/devices").status)
        val list = client.get("/api/me/devices") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$session") }
        assertEquals(HttpStatusCode.OK, list.status)
        val body = list.bodyAsText()
        val items: JsonArray = Json.parseToJsonElement(body).jsonArray
        assertEquals("seulement les box de ce compte", 1, items.size)
        assertEquals("Salon", items[0].jsonObject.getValue("name").jsonPrimitive.content)
        assertFalse("jamais le jeton", body.contains(token))
        assertFalse("ni son empreinte", body.contains("hash", ignoreCase = true))
        val id = items[0].jsonObject.getValue("id").jsonPrimitive.long

        val foreign = client.delete("/api/me/devices/$id") { header(HttpHeaders.Origin, origin); header(HttpHeaders.Cookie, "$SESSION_COOKIE=$other") }
        assertEquals("pas la box d'un autre compte", HttpStatusCode.NotFound, foreign.status)
        val crossSite = client.delete("/api/me/devices/$id") {
            header(HttpHeaders.Origin, "https://evil.example.invalid")
            header(HttpHeaders.Cookie, "$SESSION_COOKIE=$session")
        }
        assertEquals(HttpStatusCode.Forbidden, crossSite.status)
        assertEquals("encore valide", HttpStatusCode.OK, me(token).status)

        val removed = client.delete("/api/me/devices/$id") { header(HttpHeaders.Origin, origin); header(HttpHeaders.Cookie, "$SESSION_COOKIE=$session") }
        assertEquals(HttpStatusCode.NoContent, removed.status)
        assertEquals(HttpStatusCode.Unauthorized, me(token).status)
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/me/devices/$id") { header(HttpHeaders.Origin, origin); header(HttpHeaders.Cookie, "$SESSION_COOKIE=$session") }.status)
    }

    @Test
    fun `a box can unlink itself without a browser session`() = flow { server ->
        val (accountId, session) = activeUser(server, "ami@example.invalid")
        val token = connect(session)

        val removed = client.delete("/api/device/me") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }

        assertEquals(HttpStatusCode.NoContent, removed.status)
        assertEquals(HttpStatusCode.Unauthorized, me(token).status)
        assertTrue(server.devices.devices(accountId).isEmpty())
        assertEquals(HttpStatusCode.Unauthorized, client.delete("/api/device/me").status)
    }

    @Test
    fun `codes, pending codes and bearer calls are limited`() {
        flow(newServer(maxCodesPerWindow = 3)) { _ ->
            repeat(3) { newCode() }
            val refused = post("/api/device/code", "{}")
            assertEquals(HttpStatusCode.TooManyRequests, refused.status)
            assertEquals("60", refused.headers[HttpHeaders.RetryAfter])
            clock.now += 10 * 60_000L
            assertEquals("la fenêtre est passée", HttpStatusCode.OK, post("/api/device/code", "{}").status)
        }
        flow(newServer(maxPending = 2)) { _ ->
            newCode()
            newCode()
            assertEquals(HttpStatusCode.TooManyRequests, post("/api/device/code", "{}").status)
            clock.now += 10 * 60_000L + 1
            assertEquals("les codes expirés ne comptent plus", HttpStatusCode.OK, post("/api/device/code", "{}").status)
        }
        flow(newServer(maxBearerCallsPerMinute = 2)) { server ->
            val (_, session) = activeUser(server, "ami@example.invalid")
            val token = connect(session)
            assertEquals(HttpStatusCode.OK, me(token).status)
            assertEquals(HttpStatusCode.OK, me(token).status)
            assertEquals(HttpStatusCode.TooManyRequests, me(token).status)
            clock.now += 60_000
            assertEquals(HttpStatusCode.OK, me(token).status)
        }
    }

    @Test
    fun `unknown tokens and unreadable bodies are refused`() = flow { _ ->
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/device/me").status)
        assertEquals(HttpStatusCode.Unauthorized, me("jeton_inconnu").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/device/me") { header(HttpHeaders.Authorization, "Basic abc") }.status)
        assertEquals("expired_token", poll("code_inconnu").let { it.error(it.bodyAsText()) })
        assertEquals("expired_token", poll("x".repeat(500)).let { it.error(it.bodyAsText()) })
        assertEquals(HttpStatusCode.BadRequest, post("/api/device/token", """{"pas":"le bon champ"}""").status)
    }

    @Test
    fun `two simultaneous polls of a validated code give exactly one token`() = flow { server ->
        val (_, session) = activeUser(server, "ami@example.invalid")
        val code = newCode()
        assertEquals(HttpStatusCode.OK, approve(code.userCode, session).status)

        val results = runBlocking {
            List(4) { async(Dispatchers.IO) { server.devices.poll(code.deviceCode) } }.awaitAll()
        }
        assertEquals("un seul jeton", 1, results.count { it is TokenResult.Granted })
        assertEquals(1, server.devices.devices(checkNotNull(server.store.byEmailKey("ami@example.invalid")).id).size)
    }

    @Test
    fun `only fingerprints are stored, and no code nor token appears in the log`() {
        var secrets = emptyList<String>()
        val logs = captureLogs {
            flow { server ->
                val (_, session) = activeUser(server, "ami@example.invalid")
                val code = newCode()
                approve(code.userCode, session)
                clock.now += 5_000
                val token = tokenOf(poll(code.deviceCode))
                me(token)
                approve("AAAAAAAA", session)
                secrets = listOf(code.deviceCode, code.userCode, token)
                server.dataSource.connection.use { c ->
                    c.createStatement().executeQuery("SELECT device_code_hash, user_code_hash FROM device_code").use { rs ->
                        assertTrue(rs.next())
                        assertArrayEquals(DeviceService.fingerprint(code.deviceCode), rs.getBytes(1))
                        assertArrayEquals(DeviceService.fingerprint(code.userCode), rs.getBytes(2))
                    }
                    c.createStatement().executeQuery("SELECT token_hash FROM device_token").use { rs ->
                        assertTrue(rs.next())
                        assertArrayEquals(DeviceService.fingerprint(token), rs.getBytes(1))
                        assertFalse("une seule box", rs.next())
                    }
                }
            }
        }
        assertEquals(3, secrets.size)
        for (secret in secrets) assertTrue("journal : $secret", logs.none { it.contains(secret) })
        assertTrue("des requêtes ont bien été journalisées", logs.any { it.contains("POST /api/device/token -> ") })
        // Les objets qui portent un secret ne l'affichent jamais (toString masqué).
        val printed = listOf(
            DeviceCode("secret_device_fictif", "secret_user_fictif", 1, 1).toString(),
            TokenResult.Granted("secret_token_fictif").toString(),
            DeviceCodeResponse("secret_device_fictif", "secret_user_fictif", 1, 1).toString(),
            DeviceTokenResponse("secret_token_fictif").toString(),
            DeviceTokenRequest("secret_device_fictif").toString(),
            DeviceApproveRequest("secret_user_fictif").toString(),
        )
        assertTrue(printed.toString(), printed.none { it.contains("secret_") })
    }

    @Test
    fun `typed codes are normalised, device names are cleaned`() {
        assertEquals("ABCDEFGH", DeviceService.normalizeUserCode("abcd-efgh"))
        assertEquals("ABCDEFGH", DeviceService.normalizeUserCode(" ABCD EFGH "))
        for (bad in listOf("ABCDEFG", "ABCDEFGHJ", "ABCDEFG0", "ABCDEFGO", "ABCDEFG1", "ABCDEFGI", "ABCD-EFG!")) {
            assertNull(bad, DeviceService.normalizeUserCode(bad))
        }
        assertEquals("Appareil", DeviceService.cleanName(null))
        assertEquals("Appareil", DeviceService.cleanName("  \u0000\n "))
        assertEquals("Salon", DeviceService.cleanName("\u0007Salon\n"))
        assertEquals(DeviceService.MAX_NAME_LENGTH, DeviceService.cleanName("x".repeat(500)).length)
    }

    @Test
    fun `generated displayed codes only use the readable alphabet`() = flow(newServer(maxCodesPerWindow = 1_000)) { server ->
        repeat(40) {
            val created = server.devices.createCode("Test")
            val code = (created as CodeResult.Created).code
            assertEquals(DeviceService.USER_CODE_LENGTH, code.userCode.length)
            assertTrue(code.userCode, code.userCode.all { c -> c in DeviceService.USER_CODE_ALPHABET })
            assertNotNull(DeviceService.normalizeUserCode(code.userCode))
        }
        assertEquals("sans 0, O, 1 ni I", 32, DeviceService.USER_CODE_ALPHABET.length)
        assertTrue("0O1I".none { it in DeviceService.USER_CODE_ALPHABET })
    }
}




