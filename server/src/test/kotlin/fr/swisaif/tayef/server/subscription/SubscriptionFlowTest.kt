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
import fr.swisaif.tayef.server.net.GuardedClient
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
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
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
    private val url = "https://example.invalid:8443/panel"
    private val user = "fixture_user"
    private val pass = "fixture_password_not_real"
    private val clock = TestClock()
    private val NOT_CONFIGURED = """{"configured":false,"updatedAt":null}"""
    private val fixtures = listOf(url, "example.invalid", user, pass)

    private class Server(val dataSource: DataSource, val auth: AuthService, val subscriptions: SubscriptionService)

    private fun server(): Server {
        val (_, dataSource) = TestDatabase.fresh()
        fr.swisaif.tayef.server.Database.migrate(dataSource)
        val auth = AuthService(AccountStore(dataSource), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val key = CredentialKey.parse(Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() }))
        val xtream = XtreamClient(GuardedClient())
        return Server(dataSource, auth, SubscriptionService(SubscriptionStore(dataSource), CredentialCipher(key), xtream, clock))
    }

    private fun flow(block: suspend ApplicationTestBuilder.(Server) -> Unit) {
        val server = server()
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

    private fun body(u: String = url, name: String = user, secret: String = pass) = """{"serverUrl":"$u","username":"$name","password":"$secret"}"""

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
        assertEquals(HttpStatusCode.OK, client.putSubscription(token, body("http://example.invalid:8080", "fixture_user_2", "fixture_password_two_not_real")).status)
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
}
