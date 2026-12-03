package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.server.TestDatabase
import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.HttpClient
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.sql.DataSource

/**
 * Ticket #157 : parcours complet des comptes contre une vraie base PostgreSQL — demande, décision de l'administrateur,
 * connexion, session, suspension, droits, origine des requêtes, limite d'essais, et rien de secret dans les réponses ni
 * le journal.
 */
class AccountFlowTest {

    private val origin = "https://example.invalid"
    private val password = "fixture_password_not_real"
    private val adminPassword = "fixture_admin_password_not_real"
    private val clock = TestClock()

    private class Server(val dataSource: DataSource, val auth: AuthService, val verifications: () -> Int)

    /** Hachage peu coûteux pour la vitesse des tests (le coût de production est vérifié dans PasswordHasherTest). */
    private fun server(): Server {
        val (_, dataSource) = TestDatabase.fresh()
        fr.swisaif.tayef.server.Database.migrate(dataSource)
        var verified = 0
        val hasher = PasswordHasher(Argon2Params(64, 1, 1))
        val counting = CountingHasher(hasher) { verified++ }
        val auth = AuthService(AccountStore(dataSource), counting, LoginThrottle(clock), clock)
        return Server(dataSource, auth) { verified }
    }

    private fun flow(block: suspend ApplicationTestBuilder.(Server) -> Unit) {
        val server = server()
        testApplication {
            application { tayefModule(server.dataSource, server.auth, origin) }
            block(server)
        }
    }

    private suspend fun HttpClient.json(path: String, body: String, cookie: String? = null, from: String? = origin): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json)
            from?.let { header(HttpHeaders.Origin, it) }
            cookie?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
            setBody(body)
        }

    private suspend fun HttpClient.login(email: String, pass: String) = json("/api/session", """{"email":"$email","password":"$pass"}""")

    private suspend fun HttpClient.me(token: String) = get("/api/me") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$token") }

    private fun HttpResponse.sessionToken(): String {
        val cookie = headers.getAll(HttpHeaders.SetCookie).orEmpty().single { it.startsWith("$SESSION_COOKIE=") }
        return cookie.substringAfter("=").substringBefore(";")
    }

    private suspend fun ApplicationTestBuilder.adminToken(server: Server): String {
        assertNotNull(server.auth.bootstrapAdmin("admin@example.invalid", adminPassword))
        return client.login("admin@example.invalid", adminPassword).sessionToken()
    }

    @Test
    fun `request, approval, login, me and logout`() = flow { server ->
        val requested = client.json("/api/accounts", """{"email":"Ami@Example.invalid","password":"$password"}""")
        assertEquals(HttpStatusCode.Accepted, requested.status)
        assertEquals("""{"status":"requested"}""", requested.bodyAsText())

        val pending = client.login("ami@example.invalid", password)
        assertEquals(HttpStatusCode.Forbidden, pending.status)
        assertEquals("""{"error":"pending"}""", pending.bodyAsText())

        val admin = adminToken(server)
        val list = client.get("/api/admin/accounts?status=pending") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$admin") }
        assertEquals(HttpStatusCode.OK, list.status)
        assertTrue(list.bodyAsText(), list.bodyAsText().contains("\"email\":\"Ami@Example.invalid\""))
        assertFalse("jamais d'empreinte de mot de passe", list.bodyAsText().contains("argon2"))
        val id = server.auth.accounts(AccountStatus.PENDING).items.single().id

        val approved = client.json("/api/admin/accounts/$id/approve", "{}", cookie = admin)
        assertEquals(HttpStatusCode.OK, approved.status)
        assertTrue(approved.bodyAsText().contains("\"status\":\"active\""))

        val login = client.login("AMI@example.invalid", password)
        assertEquals(HttpStatusCode.OK, login.status)
        val setCookie = login.headers.getAll(HttpHeaders.SetCookie).orEmpty().single()
        listOf("HttpOnly", "Secure", "SameSite=Strict", "Path=/").forEach { assertTrue("$it : $setCookie", setCookie.contains(it, ignoreCase = true)) }
        assertFalse("aucun domaine (préfixe __Host-)", setCookie.contains("Domain=", ignoreCase = true))
        val token = login.sessionToken()
        assertFalse("le jeton n'est que dans le cookie", login.bodyAsText().contains(token))

        assertEquals(HttpStatusCode.OK, client.me(token).status)
        val logout = client.delete("/api/session") {
            header(HttpHeaders.Origin, origin)
            header(HttpHeaders.Cookie, "$SESSION_COOKIE=$token")
        }
        assertEquals(HttpStatusCode.NoContent, logout.status)
        assertEquals(HttpStatusCode.Unauthorized, client.me(token).status)
    }

    @Test
    fun `no hint whether an address exists`() = flow { server ->
        val first = client.json("/api/accounts", """{"email":"ami@example.invalid","password":"$password"}""")
        val again = client.json("/api/accounts", """{"email":"AMI@example.invalid","password":"another_fixture_password"}""")
        assertEquals(first.status, again.status)
        assertEquals(first.bodyAsText(), again.bodyAsText())
        assertEquals("une seule demande, mot de passe inchangé", 1, server.auth.accounts(null).items.size)

        val before = server.verifications()
        val unknown = client.login("inconnu@example.invalid", password)
        val wrong = client.login("ami@example.invalid", "wrong_fixture_password")
        assertEquals(HttpStatusCode.Unauthorized, unknown.status)
        assertEquals(unknown.status, wrong.status)
        assertEquals(unknown.bodyAsText(), wrong.bodyAsText())
        assertEquals("un calcul de mot de passe dans les deux cas", 2, server.verifications() - before)
    }

    @Test
    fun `an address with a null or control character is refused, never a server error`() = flow { server ->
        // PostgreSQL refuse le caractère nul dans un texte : sans garde, la demande et la connexion donnaient une erreur 500 (#221).
        // Les chaînes ci-dessous sont des séquences JSON (`\u0000`) : le serveur reçoit bien le caractère.
        val odd = listOf(
            """a\u0000b@example.invalid""", """\u0000@example.invalid""", """ami@exam\u0000ple.invalid""", """ami@example.invalid\u0000""",
            """a\u0001b@example.invalid""", """a\u007fb@example.invalid""", """a\u0085b@example.invalid""",
        )
        odd.forEach { raw ->
            val answer = client.json("/api/accounts", """{"email":"$raw","password":"$password"}""")
            assertEquals(raw, HttpStatusCode.BadRequest, answer.status)
            assertEquals("""{"error":"invalid_account_request"}""", answer.bodyAsText())
        }
        assertEquals("aucun compte n'a été créé", 0, server.auth.accounts(null).items.size)

        // Connexion : même réponse qu'une adresse inconnue (aucun indice), avec le même calcul d'empreinte (aucune différence de durée).
        val before = server.verifications()
        val unknown = client.login("inconnu@example.invalid", password)
        odd.forEach { raw ->
            val answer = client.login(raw, password)
            assertEquals(raw, HttpStatusCode.Unauthorized, answer.status)
            assertEquals(unknown.bodyAsText(), answer.bodyAsText())
        }
        assertEquals("un calcul de mot de passe pour chaque tentative, comme pour une adresse inconnue", 1 + odd.size, server.verifications() - before)
    }

    @Test
    fun `a suspended account loses its live session at once, and the last admin stays`() = flow { server ->
        val admin = adminToken(server)
        client.json("/api/accounts", """{"email":"ami@example.invalid","password":"$password"}""")
        val id = server.auth.accounts(AccountStatus.PENDING).items.single().id
        client.json("/api/admin/accounts/$id/approve", "{}", cookie = admin)
        val token = client.login("ami@example.invalid", password).sessionToken()
        assertEquals(HttpStatusCode.OK, client.me(token).status)

        assertEquals(HttpStatusCode.OK, client.json("/api/admin/accounts/$id/suspend", "{}", cookie = admin).status)
        assertEquals("même cookie, compte suspendu", HttpStatusCode.Unauthorized, client.me(token).status)
        assertEquals(HttpStatusCode.Forbidden, client.login("ami@example.invalid", password).status)

        // Statut changé sans coupure des sessions (autre chemin, défaut futur) : la session est refusée quand même.
        server.dataSource.connection.use { it.createStatement().execute("UPDATE account SET status = 'active' WHERE id = $id") }
        val second = client.login("ami@example.invalid", password).sessionToken()
        server.dataSource.connection.use { it.createStatement().execute("UPDATE account SET status = 'suspended' WHERE id = $id") }
        assertEquals("statut vérifié à chaque requête", HttpStatusCode.Unauthorized, client.me(second).status)

        val adminId = server.auth.accounts(null).items.single { it.role == AccountRole.ADMIN }.id
        val last = client.json("/api/admin/accounts/$adminId/suspend", "{}", cookie = admin)
        assertEquals(HttpStatusCode.Conflict, last.status)
        assertEquals("""{"error":"last_admin"}""", last.bodyAsText())
        assertEquals(HttpStatusCode.OK, client.me(admin).status)
    }

    @Test
    fun `admin routes - anonymous 401, user 403, admin 200`() = flow { server ->
        val admin = adminToken(server)
        client.json("/api/accounts", """{"email":"ami@example.invalid","password":"$password"}""")
        val id = server.auth.accounts(AccountStatus.PENDING).items.single().id
        client.json("/api/admin/accounts/$id/approve", "{}", cookie = admin)
        val user = client.login("ami@example.invalid", password).sessionToken()

        val routes = listOf("/api/admin/accounts/$id/approve", "/api/admin/accounts/$id/refuse", "/api/admin/accounts/$id/suspend", "/api/admin/accounts/$id/sessions/revoke")
        for (route in routes) {
            assertEquals(route, HttpStatusCode.Unauthorized, client.json(route, "{}", cookie = null).status)
            assertEquals(route, HttpStatusCode.Forbidden, client.json(route, "{}", cookie = user).status)
        }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/admin/accounts").status)
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/admin/accounts") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$user") }.status)
        assertEquals(HttpStatusCode.OK, client.get("/api/admin/accounts") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$admin") }.status)

        val revoked = client.json("/api/admin/accounts/$id/sessions/revoke", "{}", cookie = admin)
        assertEquals("""{"revoked":1}""", revoked.bodyAsText())
        assertEquals(HttpStatusCode.Unauthorized, client.me(user).status)
        assertEquals(HttpStatusCode.NotFound, client.json("/api/admin/accounts/999999/approve", "{}", cookie = admin).status)
    }

    @Test
    fun `a request from another site is refused`() = flow { server ->
        val admin = adminToken(server)
        client.json("/api/accounts", """{"email":"ami@example.invalid","password":"$password"}""")
        val id = server.auth.accounts(AccountStatus.PENDING).items.single().id

        val forged = client.json("/api/admin/accounts/$id/approve", "{}", cookie = admin, from = "https://evil.example.invalid")
        assertEquals(HttpStatusCode.Forbidden, forged.status)
        val noOrigin = client.json("/api/admin/accounts/$id/approve", "{}", cookie = admin, from = null)
        assertEquals("cookie sans origine", HttpStatusCode.Forbidden, noOrigin.status)
        assertEquals(AccountStatus.PENDING, server.auth.account(id)!!.status)
        assertEquals(HttpStatusCode.Forbidden, client.json("/api/session", """{"email":"ami@example.invalid","password":"$password"}""", from = "https://evil.example.invalid").status)

        assertEquals(HttpStatusCode.OK, client.json("/api/admin/accounts/$id/approve", "{}", cookie = admin).status)
    }

    @Test
    fun `too many attempts block the address before any hashing, then it opens again`() = flow { server ->
        val admin = adminToken(server)
        client.json("/api/accounts", """{"email":"ami@example.invalid","password":"$password"}""")
        client.json("/api/admin/accounts/${server.auth.accounts(AccountStatus.PENDING).items.single().id}/approve", "{}", cookie = admin)

        repeat(5) { assertEquals(HttpStatusCode.Unauthorized, client.login("ami@example.invalid", "wrong_fixture_password").status) }
        val before = server.verifications()
        val blocked = client.login("ami@example.invalid", password)
        assertEquals(HttpStatusCode.TooManyRequests, blocked.status)
        assertEquals("60", blocked.headers[HttpHeaders.RetryAfter])
        assertEquals("aucun calcul pendant le blocage", before, server.verifications())

        clock.now += LoginThrottle.MINUTE_MS
        assertEquals(HttpStatusCode.OK, client.login("ami@example.invalid", password).status)
    }

    @Test
    fun `invalid input, wrong body type and oversized body`() = flow { _ ->
        assertEquals(HttpStatusCode.BadRequest, client.json("/api/accounts", """{"email":"pas-une-adresse","password":"$password"}""").status)
        assertEquals(HttpStatusCode.BadRequest, client.json("/api/accounts", """{"email":"ami@example.invalid","password":"court"}""").status)
        assertEquals(HttpStatusCode.BadRequest, client.json("/api/accounts", """{"email":"ami@example.invalid"""").status)
        val form = client.post("/api/accounts") {
            header(HttpHeaders.Origin, origin)
            contentType(ContentType.Application.FormUrlEncoded)
            setBody("email=ami%40example.invalid&password=$password")
        }
        assertEquals(HttpStatusCode.UnsupportedMediaType, form.status)
        val huge = client.json("/api/accounts", """{"email":"ami@example.invalid","password":"${"x".repeat(40_000)}"}""")
        assertEquals(HttpStatusCode.PayloadTooLarge, huge.status)
    }

    @Test
    fun `passwords and session tokens never appear in answers nor in the log`() {
        var token = ""
        val bodies = mutableListOf<String>()
        val logs = captureLogs {
            flow { server ->
                val admin = adminToken(server)
                bodies += client.json("/api/accounts", """{"email":"ami@example.invalid","password":"$password"}""").bodyAsText()
                val id = server.auth.accounts(AccountStatus.PENDING).items.single().id
                bodies += client.json("/api/admin/accounts/$id/approve", "{}", cookie = admin).bodyAsText()
                val login = client.login("ami@example.invalid", password)
                bodies += login.bodyAsText()
                token = login.sessionToken()
                bodies += client.me(token).bodyAsText()
                bodies += client.get("/api/admin/accounts") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$admin") }.bodyAsText()
                bodies += client.login("ami@example.invalid", "wrong_fixture_password").bodyAsText()
            }
        }
        val secrets = listOf(password, adminPassword, "wrong_fixture_password", token)
        for (secret in secrets) {
            assertTrue("réponse : $secret", bodies.none { it.contains(secret) })
            assertTrue("journal : $secret", logs.none { it.contains(secret) })
        }
        assertTrue("des requêtes ont bien été journalisées", logs.any { it.contains("POST /api/session -> 200") })
    }

    @Test
    fun `a session expires after its lifetime`() = flow { server ->
        val admin = adminToken(server)
        assertEquals(HttpStatusCode.OK, client.me(admin).status)
        clock.now += server.auth.sessionTtlMs
        assertEquals(HttpStatusCode.Unauthorized, client.me(admin).status)
    }

    @Test
    fun `a full login pool answers busy, and account requests never take the login pool`() {
        val (_, dataSource) = TestDatabase.fresh()
        fr.swisaif.tayef.server.Database.migrate(dataSource)
        val gate = java.util.concurrent.CountDownLatch(1)
        val entered = java.util.concurrent.CountDownLatch(1)
        val blocking = object : PasswordHasher(Argon2Params(64, 1, 1)) {
            @Volatile var block = false
            override fun hash(password: String): String {
                if (block) { entered.countDown(); gate.await() }
                return super.hash(password)
            }
            override fun verify(password: String, encoded: String): Boolean {
                if (block) { entered.countDown(); gate.await() }
                return super.verify(password, encoded)
            }
        }
        val auth = AuthService(AccountStore(dataSource), blocking, LoginThrottle(clock), clock, maxConcurrentLogins = 1, maxConcurrentRequests = 1)
        assertNotNull(auth.bootstrapAdmin("admin@example.invalid", adminPassword))
        runBlocking {
            blocking.block = true
            val held = kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) { auth.request("spam@example.invalid", password) }
            entered.await()
            blocking.block = false
            assertTrue("une demande en cours n'occupe pas les connexions", auth.login("admin@example.invalid", adminPassword) is LoginResult.Success)
            assertEquals("demandes : réserve pleine", AuthService.RequestResult.BUSY, auth.request("autre@example.invalid", password))
            gate.countDown()
            held.join()
        }
        val gate2 = java.util.concurrent.CountDownLatch(1)
        val entered2 = java.util.concurrent.CountDownLatch(1)
        val slow = object : PasswordHasher(Argon2Params(64, 1, 1)) {
            @Volatile var block = true
            override fun verify(password: String, encoded: String): Boolean {
                if (block) { block = false; entered2.countDown(); gate2.await() }
                return super.verify(password, encoded)
            }
        }
        val auth2 = AuthService(AccountStore(dataSource), slow, LoginThrottle(clock), clock, maxConcurrentLogins = 1)
        runBlocking {
            val held = kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) { auth2.login("inconnu@example.invalid", password) }
            entered2.await()
            assertEquals("connexions : réserve pleine", LoginResult.Busy, auth2.login("admin@example.invalid", adminPassword))
            gate2.countDown()
            held.join()
        }
    }

    @Test
    fun `account requests are capped for everyone together`() = flow { _ ->
        repeat(30) { i -> assertEquals(HttpStatusCode.Accepted, client.json("/api/accounts", """{"email":"ami$i@example.invalid","password":"$password"}""").status) }
        val over = client.json("/api/accounts", """{"email":"encore@example.invalid","password":"$password"}""")
        assertEquals(HttpStatusCode.TooManyRequests, over.status)
        clock.now += 10 * LoginThrottle.MINUTE_MS
        assertEquals(HttpStatusCode.Accepted, client.json("/api/accounts", """{"email":"encore@example.invalid","password":"$password"}""").status)
    }

    @Test
    fun `the create-admin command reads the password, never prints it`() {
        val server = server()
        val out = mutableListOf<String>()
        val logs = captureLogs {
            assertEquals(2, fr.swisaif.tayef.server.createAdmin(server.auth, emptyList(), { adminPassword }, { out += it }, { out += it }))
            assertEquals(1, fr.swisaif.tayef.server.createAdmin(server.auth, listOf("admin@example.invalid"), { "court" }, { out += it }, { out += it }))
            assertEquals(1, fr.swisaif.tayef.server.createAdmin(server.auth, listOf("admin@example.invalid"), { null }, { out += it }, { out += it }))
            assertEquals(0, fr.swisaif.tayef.server.createAdmin(server.auth, listOf("admin@example.invalid"), { adminPassword }, { out += it }, { out += it }))
        }
        assertTrue(out.last(), out.last().startsWith("Administrateur prêt"))
        assertTrue((out + logs).none { it.contains(adminPassword) })
        runBlocking { assertTrue(server.auth.login("admin@example.invalid", adminPassword) is LoginResult.Success) }
    }

    @Test
    fun `the first admin is created from the server, with a valid password only`() {
        val server = server()
        assertNull(server.auth.bootstrapAdmin("admin@example.invalid", "court"))
        val id = server.auth.bootstrapAdmin("Admin@example.invalid", adminPassword)
        assertNotNull(id)
        val admin = runBlocking { server.auth.account(id!!) }!!
        assertEquals(AccountRole.ADMIN, admin.role)
        assertEquals(AccountStatus.ACTIVE, admin.status)
        assertEquals("même adresse : le compte est repris, pas dupliqué", id, server.auth.bootstrapAdmin("admin@EXAMPLE.invalid", adminPassword))
        runBlocking { assertTrue(server.auth.login("admin@example.invalid", adminPassword) is LoginResult.Success) }
    }
}

/** Compte les vérifications de mot de passe (preuve qu'une adresse inconnue coûte un calcul, et qu'un blocage n'en coûte aucun). */
private class CountingHasher(private val inner: PasswordHasher, private val onVerify: () -> Unit) : PasswordHasher(inner.params) {
    override fun verify(password: String, encoded: String): Boolean {
        onVerify()
        return inner.verify(password, encoded)
    }
}
