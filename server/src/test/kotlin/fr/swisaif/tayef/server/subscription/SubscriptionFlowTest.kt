package fr.swisaif.tayef.server.subscription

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
import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.TestResolver
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respondText
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.sql.DataSource

/**
 * Ticket #160 : abonnement Xtream chiffré, de bout en bout contre une vraie base PostgreSQL — droits, origine, une ligne
 * par compte, remplacement, suppression, lien avec le compte, et rien en clair en base, dans les réponses ni le journal.
 */
class SubscriptionFlowTest {

    private val origin = "https://example.invalid"
    private val password = "fixture_account_password_not_real"
    private val user = FakeXtream.USER
    private val pass = FakeXtream.PASSWORD
    private val clock = TestClock()
    private val NOT_CONFIGURED = """{"configured":false,"updatedAt":null,"checkedAt":null,"expiresAt":null,"maxConnections":null}"""

    /** Faux serveur Xtream local (#163) : l'abonnement est vérifié chez lui avant d'être enregistré. */
    private val fake = FakeXtream()
    private val url get() = "http://example.invalid:${fake.port}"
    private val fixtures get() = listOf(url, "example.invalid", user, pass)

    @After
    fun stopFake() = fake.close()

    private class Server(val dataSource: DataSource, val auth: AuthService, val subscriptions: SubscriptionService)

    private fun server(maxChecks: Int = 1000): Server {
        val (_, dataSource) = TestDatabase.fresh()
        fr.swisaif.tayef.server.Database.migrate(dataSource)
        val auth = AuthService(AccountStore(dataSource), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val key = CredentialKey.parse(Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() }))
        val xtream = XtreamClient(GuardedClient(TestResolver, allowLoopback = true))
        return Server(dataSource, auth, SubscriptionService(SubscriptionStore(dataSource), CredentialCipher(key), xtream, clock, maxChecksPerWindow = maxChecks))
    }

    private fun flow(maxChecks: Int = 1000, block: suspend ApplicationTestBuilder.(Server) -> Unit) {
        val server = server(maxChecks)
        testApplication {
            application { tayefModule(server.dataSource, server.auth, origin, server.subscriptions) }
            block(server)
        }
    }

    /** Compte actif (validé) et son jeton de session. */
    private fun activeAccount(server: Server, email: String): Pair<Long, String> = runBlocking {
        server.auth.request(email, password)
        val id = server.auth.accounts(AccountStatus.PENDING).items.single { it.email == email }.id
        server.auth.decide(id, AccountStatus.ACTIVE)
        id to (server.auth.login(email, password) as LoginResult.Success).token
    }

    private fun body(u: String = this.url, name: String = user, secret: String = pass) = """{"serverUrl":"$u","username":"$name","password":"$secret"}"""

    private suspend fun HttpClient.putSubscription(token: String?, json: String = body(), from: String? = origin): HttpResponse = put("/api/subscription") {
        contentType(ContentType.Application.Json)
        from?.let { header(HttpHeaders.Origin, it) }
        token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
        setBody(json)
    }

    private suspend fun HttpClient.getSubscription(token: String?) = get("/api/subscription") {
        token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
    }

    private suspend fun HttpClient.deleteSubscription(token: String?, from: String? = origin) = delete("/api/subscription") {
        from?.let { header(HttpHeaders.Origin, it) }
        token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
    }

    private fun rows(dataSource: DataSource, accountId: Long): List<ByteArray> = dataSource.connection.use { c ->
        c.prepareStatement("SELECT nonce, ciphertext FROM xtream_subscription WHERE account_id = ?").use { st ->
            st.setLong(1, accountId)
            st.executeQuery().use { rs -> buildList { while (rs.next()) { add(rs.getBytes(1)); add(rs.getBytes(2)) } } }
        }
    }

    private fun count(dataSource: DataSource) = dataSource.connection.use { c ->
        c.createStatement().use { st -> st.executeQuery("SELECT count(*) FROM xtream_subscription").use { rs -> rs.next(); rs.getInt(1) } }
    }

    private fun leaks(text: String) = fixtures.any { text.contains(it) }

    @Test
    fun `save, read, replace and delete - one subscription per account, never readable`() = flow { server ->
        val (id, token) = activeAccount(server, "ami@example.invalid")
        assertEquals(NOT_CONFIGURED, client.getSubscription(token).bodyAsText())

        val saved = client.putSubscription(token)
        assertEquals(HttpStatusCode.OK, saved.status)
        assertTrue(saved.bodyAsText().startsWith("""{"configured":true,"updatedAt":"""))
        val got = client.getSubscription(token)
        assertTrue(got.bodyAsText(), got.bodyAsText().startsWith("""{"configured":true"""))
        assertFalse(leaks(saved.bodyAsText() + got.bodyAsText()))

        // En base : une ligne, rien de lisible (ni dans le texte chiffré ni dans le nonce).
        val first = rows(server.dataSource, id)
        assertEquals(2, first.size)
        first.forEach { raw -> assertFalse(fixtures.any { String(raw, Charsets.ISO_8859_1).contains(it) }) }
        // Le serveur, lui, relit les identifiants.
        val opened = runBlocking { server.subscriptions.credentials(id) }!!
        assertEquals(url, opened.serverUrl)
        assertEquals(user, opened.username)
        assertEquals(pass, opened.password)

        // Remplacer : toujours une seule ligne, nonce neuf, nouvelles valeurs.
        assertEquals(HttpStatusCode.OK, client.putSubscription(token, body(url, "fixture_user_2", "fixture_password_two_not_real")).status)
        assertEquals(1, count(server.dataSource))
        val second = rows(server.dataSource, id)
        assertFalse("nonce repris", first[0].contentEquals(second[0]))
        assertEquals("fixture_user_2", runBlocking { server.subscriptions.credentials(id) }!!.username)

        assertEquals(HttpStatusCode.NoContent, client.deleteSubscription(token).status)
        assertEquals(0, count(server.dataSource))
        assertEquals(NOT_CONFIGURED, client.getSubscription(token).bodyAsText())
        assertNull(runBlocking { server.subscriptions.credentials(id) })
    }

    @Test
    fun `each account has its own subscription`() = flow { server ->
        val (a, tokenA) = activeAccount(server, "a@example.invalid")
        val (b, tokenB) = activeAccount(server, "b@example.invalid")
        client.putSubscription(tokenA)
        assertEquals(NOT_CONFIGURED, client.getSubscription(tokenB).bodyAsText())
        client.putSubscription(tokenB, body(name = "fixture_user_b"))
        assertEquals(2, count(server.dataSource))
        assertEquals(user, runBlocking { server.subscriptions.credentials(a) }!!.username)
        assertEquals("fixture_user_b", runBlocking { server.subscriptions.credentials(b) }!!.username)
        client.deleteSubscription(tokenA)
        assertEquals(1, count(server.dataSource))
        assertNotNull(runBlocking { server.subscriptions.credentials(b) })
    }

    @Test
    fun `anonymous, suspended and foreign-origin requests are refused`() = flow { server ->
        val (id, token) = activeAccount(server, "ami@example.invalid")
        assertEquals(HttpStatusCode.Unauthorized, client.getSubscription(null).status)
        assertEquals(HttpStatusCode.Unauthorized, client.putSubscription(null).status)
        assertEquals(HttpStatusCode.Unauthorized, client.deleteSubscription(null).status)
        assertEquals(HttpStatusCode.Unauthorized, client.getSubscription("jeton_inconnu").status)

        // Un autre site, ou aucune origine avec le cookie de session : refusé, rien n'est écrit.
        assertEquals(HttpStatusCode.Forbidden, client.putSubscription(token, from = "https://autre.example.invalid").status)
        assertEquals(HttpStatusCode.Forbidden, client.putSubscription(token, from = null).status)
        assertEquals(HttpStatusCode.Forbidden, client.deleteSubscription(token, from = "https://autre.example.invalid").status)
        assertEquals(0, count(server.dataSource))

        client.putSubscription(token)
        assertEquals(1, count(server.dataSource))
        assertEquals(HttpStatusCode.Forbidden, client.deleteSubscription(token, from = "https://autre.example.invalid").status)
        assertEquals(1, count(server.dataSource))

        // Compte suspendu : il perd ses sessions, donc plus aucun accès.
        runBlocking { server.auth.decide(id, AccountStatus.SUSPENDED) }
        assertEquals(HttpStatusCode.Unauthorized, client.getSubscription(token).status)
        assertEquals(HttpStatusCode.Unauthorized, client.putSubscription(token, body(name = "fixture_user_2")).status)
        assertEquals(HttpStatusCode.Unauthorized, client.deleteSubscription(token).status)
        assertEquals(user, runBlocking { server.subscriptions.credentials(id) }!!.username)
    }

    @Test
    fun `invalid subscriptions are refused and nothing is written`() = flow { server ->
        val (_, token) = activeAccount(server, "ami@example.invalid")
        listOf(
            body(u = "ftp://example.invalid"),
            body(u = "http://$user:$pass@example.invalid"),
            body(u = "http://example.invalid/?username=$user&password=$pass"),
            body(name = ""),
            body(secret = ""),
        ).forEach { json ->
            val response = client.putSubscription(token, json)
            assertEquals(json, HttpStatusCode.BadRequest, response.status)
            assertEquals("""{"error":"invalid_subscription"}""", response.bodyAsText())
        }
        assertEquals(0, count(server.dataSource))
        assertTrue("le fournisseur n'a pas été appelé : ${fake.requests}", fake.requests.isEmpty())
    }

    @Test
    fun `a copied row cannot be read under another account, and deleting the account deletes its subscription`() = flow { server ->
        val (a, tokenA) = activeAccount(server, "a@example.invalid")
        val (b, _) = activeAccount(server, "b@example.invalid")
        client.putSubscription(tokenA)
        server.dataSource.connection.use { c ->
            c.prepareStatement("UPDATE xtream_subscription SET account_id = ? WHERE account_id = ?").use { st ->
                st.setLong(1, b); st.setLong(2, a); st.executeUpdate()
            }
        }
        val e = assertThrows(CredentialException::class.java) { runBlocking { server.subscriptions.credentials(b) } }
        assertNull(e.message)
        server.dataSource.connection.use { c ->
            c.prepareStatement("DELETE FROM account WHERE id = ?").use { st -> st.setLong(1, b); st.executeUpdate() }
        }
        assertEquals(0, count(server.dataSource))
    }

    @Test
    fun `identifiers never appear in an answer nor in the log, even for bad requests`() {
        val answers = mutableListOf<String>()
        val logs = captureLogs {
            flow { server ->
                val (_, token) = activeAccount(server, "ami@example.invalid")
                answers += client.putSubscription(token).bodyAsText()
                answers += client.getSubscription(token).bodyAsText()
                // Corps mal formé qui contient le mot de passe, adresse refusée qui contient les identifiants, corps trop gros.
                answers += client.putSubscription(token, """{"serverUrl":"$url","username":"$user","password":"$pass""").bodyAsText()
                answers += client.putSubscription(token, body(u = "http://$user:$pass@example.invalid")).bodyAsText()
                answers += client.putSubscription(token, """{"serverUrl":"$url","username":"$user","password":"$pass","x":"${"a".repeat(20_000)}"}""").bodyAsText()
                answers += client.putSubscription(token, """{"serverUrl":"$url","username":"$user"}""").bodyAsText()
                answers += client.putSubscription(token, body(), from = "https://autre.example.invalid").bodyAsText()
                answers += client.deleteSubscription(token).bodyAsText()
            }
        }
        assertEquals(8, answers.size)
        assertFalse("réponses : $answers", answers.any(::leaks))
        assertTrue("journal : $logs", logs.isNotEmpty())
        assertFalse("journal : $logs", logs.any(::leaks))
    }

    private fun sourceId(dataSource: DataSource, accountId: Long): String? = dataSource.connection.use { c ->
        c.prepareStatement("SELECT source_id FROM xtream_subscription WHERE account_id = ?").use { st ->
            st.setLong(1, accountId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    private fun fixtureReply() = fake.userInfo()

    @Test
    fun `the provider is asked first, and a refusal writes nothing`() = flow { server ->
        val (id, token) = activeAccount(server, "ami@example.invalid")
        fun accept() { fake.handler = { respondText(fixtureReply()) } }

        // Refus de chaque sorte : un code neutre, rien d'écrit, aucun message du fournisseur.
        val cases = listOf<Triple<String, HttpStatusCode, suspend io.ktor.server.application.ApplicationCall.() -> Unit>>(
            Triple("invalid_credentials", HttpStatusCode.UnprocessableEntity) { respondText(fake.userInfo(auth = "0")) },
            Triple("account_inactive", HttpStatusCode.UnprocessableEntity) { respondText(fake.userInfo(status = "Expired")) },
            Triple("unreachable", HttpStatusCode.BadGateway) { respondText("pas du JSON : $user $pass") },
        )
        cases.forEach { (code, status, handler) ->
            fake.handler = handler
            val response = client.putSubscription(token)
            assertEquals(code, status, response.status)
            assertEquals("""{"error":"$code"}""", response.bodyAsText())
            assertEquals(code, 0, count(server.dataSource))
        }
        val blocked = client.putSubscription(token, body(u = "http://private.example.invalid"))
        assertEquals(HttpStatusCode.UnprocessableEntity, blocked.status)
        assertEquals("""{"error":"blocked_address"}""", blocked.bodyAsText())
        val loop = client.putSubscription(token, body(u = "http://10.0.0.1:81"))
        assertEquals("""{"error":"blocked_address"}""", loop.bodyAsText())
        assertEquals(0, count(server.dataSource))

        // Un abonnement déjà enregistré n'est ni remplacé ni changé par un refus (source_id compris).
        accept()
        assertEquals(HttpStatusCode.OK, client.putSubscription(token).status)
        val before = sourceId(server.dataSource, id)
        val rowBefore = rows(server.dataSource, id)
        fake.handler = { respondText(fake.userInfo(auth = "0")) }
        assertEquals(HttpStatusCode.UnprocessableEntity, client.putSubscription(token, body(name = "fixture_user_autre")).status)
        assertEquals(before, sourceId(server.dataSource, id))
        assertTrue(rowBefore.zip(rows(server.dataSource, id)).all { (a, b) -> a.contentEquals(b) })
        assertEquals(user, runBlocking { server.subscriptions.credentials(id) }!!.username)
    }

    @Test
    fun `what the provider announced is kept and shown, never the identifiers`() = flow { server ->
        val (_, token) = activeAccount(server, "ami@example.invalid")
        val saved = client.putSubscription(token).bodyAsText()
        val expected = """"checkedAt":"${java.time.Instant.ofEpochMilli(clock.now)}","expiresAt":"2027-01-01T00:00:00Z","maxConnections":2"""
        assertTrue(saved, saved.contains(expected))
        assertEquals(saved, client.getSubscription(token).bodyAsText())
        // Le fournisseur ne dit rien de la date ni des connexions : rien n'est inventé.
        fake.handler = { respondText(fake.userInfo(exp = null, max = null)) }
        val unknown = client.putSubscription(token).bodyAsText()
        assertTrue(unknown, unknown.contains(""""expiresAt":null,"maxConnections":null"""))
        assertFalse(leaks(saved + unknown))
    }

    @Test
    fun `the source id is kept for the same server and user, renewed otherwise`() = flow { server ->
        val (id, token) = activeAccount(server, "ami@example.invalid")
        assertNull(sourceId(server.dataSource, id))
        assertEquals(HttpStatusCode.OK, client.putSubscription(token).status)
        val first = sourceId(server.dataSource, id)!!
        assertTrue(first, Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(first))
        assertEquals(first, runBlocking { server.subscriptions.sourceId(id) })

        // Même serveur et même utilisateur : le mot de passe change, la casse du serveur change : même source.
        assertEquals(HttpStatusCode.OK, client.putSubscription(token, body(secret = "fixture_nouveau_mot_de_passe")).status)
        assertEquals(first, sourceId(server.dataSource, id))
        assertEquals(HttpStatusCode.OK, client.putSubscription(token, body(u = "http://Example.INVALID:${fake.port}")).status)
        assertEquals(first, sourceId(server.dataSource, id))
        // Un autre utilisateur, ou un autre serveur (autre port ou chemin) : une autre source.
        assertEquals(HttpStatusCode.OK, client.putSubscription(token, body(name = "fixture_user_2")).status)
        val second = sourceId(server.dataSource, id)!!
        assertTrue(second != first)
        assertEquals(HttpStatusCode.OK, client.putSubscription(token, body(name = "fixture_user_2", u = "$url/panel")).status)
        val third = sourceId(server.dataSource, id)!!
        assertTrue(third != second && third != first)
        // Supprimé puis enregistré de nouveau : une nouvelle source.
        client.deleteSubscription(token)
        assertEquals(HttpStatusCode.OK, client.putSubscription(token, body(name = "fixture_user_2", u = "$url/panel")).status)
        assertTrue(sourceId(server.dataSource, id) != third)
        // Une ligne qui ne se déchiffre plus (clé changée) est une nouvelle source.
        server.dataSource.connection.use { c -> c.createStatement().use { it.executeUpdate("UPDATE xtream_subscription SET ciphertext = decode(repeat('ab', 40), 'hex')") } }
        val damaged = sourceId(server.dataSource, id)
        assertEquals(HttpStatusCode.OK, client.putSubscription(token, body(name = "fixture_user_2", u = "$url/panel")).status)
        assertTrue(sourceId(server.dataSource, id) != damaged)
    }

    @Test
    fun `two accounts never share a source id`() = flow { server ->
        val (a, tokenA) = activeAccount(server, "a@example.invalid")
        val (b, tokenB) = activeAccount(server, "b@example.invalid")
        client.putSubscription(tokenA)
        client.putSubscription(tokenB)
        assertTrue(sourceId(server.dataSource, a) != sourceId(server.dataSource, b))
    }

    @Test
    fun `checks are limited per account, so the server cannot be used to probe addresses`() = flow(maxChecks = 5) { server ->
        val (_, token) = activeAccount(server, "ami@example.invalid")
        val (_, other) = activeAccount(server, "autre@example.invalid")
        repeat(5) { assertEquals(HttpStatusCode.OK, client.putSubscription(token).status) }
        val sixth = client.putSubscription(token)
        assertEquals(HttpStatusCode.TooManyRequests, sixth.status)
        assertEquals("""{"error":"too_many_requests"}""", sixth.bodyAsText())
        assertEquals("le fournisseur n'est pas appelé de nouveau", 5, fake.requests.size)
        assertEquals("un autre compte n'est pas touché", HttpStatusCode.OK, client.putSubscription(other).status)
        clock.now += 10 * 60 * 1000L
        assertEquals(HttpStatusCode.OK, client.putSubscription(token).status)
    }

    @Test
    fun `the provider repeats the identifiers in its answers, none reaches an answer of ours nor the log`() {
        val answers = mutableListOf<String>()
        val statuses = mutableListOf<HttpStatusCode>()
        val logs = captureLogs {
            flow { server ->
                val (_, token) = activeAccount(server, "ami@example.invalid")
                suspend fun put() = client.putSubscription(token).also { answers += it.bodyAsText(); statuses += it.status }
                fake.handler = { respondText("""{"user_info":{"auth":0,"message":"utilisateur $user mot de passe $pass inconnu"}}""") }
                put()
                fake.handler = { respondText("erreur de $user avec $pass à $url") }
                put()
                assertEquals("le fournisseur a bien été appelé deux fois", 2, fake.requests.size)
                fake.close()
                put()
                assertEquals("le troisième appel ne l'atteint plus", 2, fake.requests.size)
            }
        }
        // Chaque appel est allé jusqu'au fournisseur (un 401 par erreur de test ferait passer les vérifications sans rien contrôler).
        assertEquals(listOf(HttpStatusCode.UnprocessableEntity, HttpStatusCode.BadGateway, HttpStatusCode.BadGateway), statuses)
        assertEquals(listOf("""{"error":"invalid_credentials"}""", """{"error":"unreachable"}""", """{"error":"unreachable"}"""), answers)
        assertFalse("réponses : $answers", answers.any(::leaks))
        assertFalse("journal : $logs", logs.any(::leaks))
    }
}
