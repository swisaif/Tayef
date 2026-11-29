package fr.swisaif.tayef.server.playtest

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
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.sql.DataSource

/** Ticket #175, étape 2 : page de test de lecture réservée à l'administrateur, sûre (échappement, CSP, empreinte). */
class PlaybackTestRoutesTest {

    private val clock = TestClock()
    private val password = "fixture_account_password_not_real"

    private class Env(val dataSource: DataSource, val auth: AuthService, val sources: MutableMap<Long, String>)

    private fun flow(block: suspend ApplicationTestBuilder.(Env) -> Unit) {
        val (_, dataSource) = TestDatabase.fresh()
        Database.migrate(dataSource)
        val auth = AuthService(AccountStore(dataSource), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val env = Env(dataSource, auth, HashMap())
        testApplication {
            application { tayefModule(dataSource, auth, "https://example.invalid", playTestSource = { id -> env.sources[id] }) }
            block(env)
        }
    }

    private fun admin(env: Env): Pair<Long, String> = runBlocking {
        val id = env.auth.bootstrapAdmin("admin@example.invalid", password)!!
        id to (env.auth.login("admin@example.invalid", password) as LoginResult.Success).token
    }

    private fun user(env: Env): String = runBlocking {
        env.auth.request("ami@example.invalid", password)
        val id = env.auth.accounts(AccountStatus.PENDING).items.single().id
        env.auth.decide(id, AccountStatus.ACTIVE)
        (env.auth.login("ami@example.invalid", password) as LoginResult.Success).token
    }

    private fun catalog(env: Env, accountId: Long) {
        env.sources[accountId] = "src-1"
        env.dataSource.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO xtream_subscription (account_id, key_version, nonce, ciphertext, created_at, updated_at, source_id) VALUES (?, 1, ?, ?, now(), now(), 'src-1')",
            ).use { st ->
                st.setLong(1, accountId)
                st.setBytes(2, ByteArray(12))
                st.setBytes(3, ByteArray(16))
                st.executeUpdate()
            }
            c.createStatement().use { st ->
                st.executeUpdate("INSERT INTO live_stream (source_id, stream_id, position, name) VALUES ('src-1', '11', 0, '<script>alert(1)</script>')")
                st.executeUpdate(
                    "INSERT INTO vod_stream (source_id, stream_id, position, name, extension) VALUES " +
                        "('src-1', '21', 0, 'Film \"guillemets\" & co', 'mkv'), ('src-1', '22', 1, 'Film 2', 'mkv'), ('src-1', '23', 2, 'Film 3', 'mkv'), ('src-1', '24', 3, 'Film mp4', 'mp4')",
                )
            }
        }
    }

    private suspend fun HttpClient.page(path: String, token: String?): HttpResponse = get(path) {
        token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
    }

    @Test
    fun `anonymous visitors get a login form, other accounts are refused, files are public`() = flow { env ->
        val login = client.page("/test/lecture", null)
        assertEquals(HttpStatusCode.OK, login.status)
        assertEquals(CSP, login.headers["Content-Security-Policy"])
        val form = login.bodyAsText()
        assertTrue(form, form.contains("""<form id="connexion">""") && form.contains("""type="password""""))
        assertFalse(form, form.contains("data-kind") || form.contains("mpegts"))
        assertEquals(HttpStatusCode.Forbidden, client.page("/test/lecture", user(env)).status)
        listOf("/test/lecture.js" to "text/javascript", "/test/lecture.css" to "text/css").forEach { (path, type) ->
            val response = client.page(path, null)
            assertEquals(path, HttpStatusCode.OK, response.status)
            assertTrue(path, response.headers[HttpHeaders.ContentType]!!.startsWith(type))
        }
    }

    @Test
    fun `the page lists catalog contents, escaped, under a strict policy and a pinned library`() = flow { env ->
        val (id, token) = admin(env)
        catalog(env, id)
        val response = client.page("/test/lecture", token)
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(CSP, response.headers["Content-Security-Policy"])
        assertEquals("no-store", response.headers[HttpHeaders.CacheControl])
        val html = response.bodyAsText()
        assertTrue(html.contains("""<p id="catalogue" role="status"></p>""") && !html.contains("""id="abonnement""""))
        assertTrue(html, html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertFalse(html, html.contains("<script>alert(1)"))
        assertTrue(html, html.contains("Film &quot;guillemets&quot; &amp; co"))
        assertTrue(html, html.contains("""data-kind="live" data-id="11""""))
        // Deux films par extension au plus : les deux premiers mkv et le mp4.
        assertTrue(html.contains("""data-id="21"""") && html.contains("""data-id="22"""") && html.contains("""data-id="24""""))
        assertFalse(html.contains("""data-id="23""""))
        assertTrue(html, html.contains("""<body data-mpegts="$MPEGTS_URL" data-mpegts-integrity="$MPEGTS_INTEGRITY">"""))
        assertFalse("la page n'attend jamais jsDelivr", html.contains("<script src=\"https://"))
        assertTrue(MPEGTS_URL.endsWith("mpegts.js@1.8.2/dist/mpegts.js"))
        // Aucun script en ligne : la politique n'autorise que des fichiers.
        assertFalse(html, Regex("<script>").containsMatchIn(html))
        assertFalse(CSP.contains("unsafe"))
    }

    @Test
    fun `without subscription the page says so`() = flow { env ->
        val (_, token) = admin(env)
        val html = client.page("/test/lecture", token).bodyAsText()
        assertTrue(html.contains("Aucun abonnement Xtream sur ce compte"))
        assertTrue(html, html.contains("""<form id="abonnement">""") && html.contains("""name="password" type="password" autocomplete="off""""))
        assertFalse(html.contains("""id="catalogue""""))
        assertTrue(html.contains("Aucune chaîne dans le catalogue."))
    }
}
