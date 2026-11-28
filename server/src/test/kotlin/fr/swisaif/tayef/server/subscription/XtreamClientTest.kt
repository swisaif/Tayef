package fr.swisaif.tayef.server.subscription

import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.TestResolver
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ticket #163 : vérification de l'abonnement chez le fournisseur, contre un faux serveur Xtream local réel. */
class XtreamClientTest {

    private val fake = FakeXtream()
    private val user = FakeXtream.USER
    private val pass = FakeXtream.PASSWORD
    private val client = XtreamClient(GuardedClient(TestResolver, allowLoopback = true))

    @After
    fun stop() = fake.close()

    private fun credentials(host: String = "example.invalid", path: String = "", name: String = user, secret: String = pass) =
        XtreamCredentials.parse("http://$host:${fake.port}$path", name, secret)!!

    private fun check(c: XtreamCredentials = credentials(), using: XtreamClient = client) = runBlocking { using.check(c) }

    private fun accepting(body: String) {
        fake.handler = { if (fake.credentialsOk(this)) respondText(body, ContentType.Application.Json) else respondText("""{"user_info":{"auth":0}}""") }
    }

    @Test
    fun `accepted credentials give what the provider announced`() {
        val verified = check() as ProviderCheck.Verified
        assertEquals(1_798_761_600_000L, verified.info.expiresAtMs)
        assertEquals(2, verified.info.maxConnections)
        assertEquals("/player_api.php?username=$user&password=$pass", fake.requests.single())
    }

    @Test
    fun `numbers or strings, true or 1, any case of Active - and nothing invented when a field is missing`() {
        accepting("""{"user_info":{"auth":"1","status":"active","exp_date":"1798761600","max_connections":"3"}}""")
        val strings = check() as ProviderCheck.Verified
        assertEquals(1_798_761_600_000L, strings.info.expiresAtMs)
        assertEquals(3, strings.info.maxConnections)
        accepting("""{"user_info":{"auth":true,"exp_date":1798761600,"max_connections":5}}""")
        val numbers = check() as ProviderCheck.Verified
        assertEquals(1_798_761_600_000L, numbers.info.expiresAtMs)
        assertEquals(5, numbers.info.maxConnections)
        listOf(
            """{"user_info":{"auth":1}}""", """{"user_info":{"auth":1,"exp_date":null,"max_connections":null}}""",
            """{"user_info":{"auth":1,"exp_date":"null","max_connections":"illimité"}}""",
            """{"user_info":{"auth":1,"exp_date":"","max_connections":"-4"}}""",
            """{"user_info":{"auth":1,"exp_date":99999999999999,"max_connections":99999999}}""",
        ).forEach { body ->
            accepting(body)
            val info = (check() as ProviderCheck.Verified).info
            assertNull(body, info.expiresAtMs)
            assertNull(body, info.maxConnections)
        }
    }

    @Test
    fun `refused credentials, whatever the way the provider says it`() {
        accepting("{}")
        assertSame(ProviderCheck.InvalidCredentials, check(credentials(secret = "autre_mot_de_passe_fixture")))
        listOf("""{"user_info":{"auth":0}}""", """{"user_info":{"auth":"0"}}""", """{"user_info":{"auth":false}}""", """{"user_info":{}}""", """{"autre":1}""", "{}")
            .forEach { body ->
                fake.handler = { respondText(body) }
                assertSame(body, ProviderCheck.InvalidCredentials, check())
            }
        listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden).forEach { status ->
            fake.handler = { respond(status) }
            assertSame(status.toString(), ProviderCheck.InvalidCredentials, check())
        }
    }

    @Test
    fun `an account that is not active is refused with its own code`() {
        listOf("Expired", "Disabled", "Banned").forEach { status ->
            fake.handler = { respondText(fake.userInfo(status = status)) }
            assertSame(status, ProviderCheck.AccountInactive, check())
        }
    }

    @Test
    fun `an unreadable answer is unreachable, not a refusal of the credentials`() {
        listOf("", "<html>panel</html>", "[]", "[1,2]", "null", "42", "{\"user_info\":", "\u0000\u0001").forEach { body ->
            fake.handler = { respondText(body) }
            assertSame(body, ProviderCheck.Unreachable, check())
        }
        listOf(HttpStatusCode.InternalServerError, HttpStatusCode.NotFound, HttpStatusCode.ServiceUnavailable).forEach { status ->
            fake.handler = { respond(status) }
            assertSame(status.toString(), ProviderCheck.Unreachable, check())
        }
        fake.close()
        assertSame(ProviderCheck.Unreachable, check())
    }

    @Test
    fun `identifiers are encoded in the query and the base path is kept`() {
        val odd = credentials(path = "/panel", name = "fixture user&x=1", secret = "p&w=1#a/b?c")
        val seen = mutableListOf<Pair<String?, String?>>()
        fake.handler = {
            seen += request.queryParameters["username"] to request.queryParameters["password"]
            respondText(fake.userInfo())
        }
        check(odd)
        assertEquals(listOf("fixture user&x=1" to "p&w=1#a/b?c"), seen)
        assertTrue(fake.requests.single(), fake.requests.single().startsWith("/panel/player_api.php?"))
    }

    @Test
    fun `internal addresses are blocked, also behind a redirect, with the same strict client the server uses`() {
        val strict = XtreamClient(GuardedClient(TestResolver))
        assertSame(ProviderCheck.BlockedAddress, check(using = strict))
        assertSame(ProviderCheck.BlockedAddress, check(credentials(host = "private.example.invalid"), strict))
        assertTrue(fake.requests.isEmpty())
        fake.handler = { response.header(HttpHeaders.Location, "http://169.254.169.254/latest/meta-data/"); respond(HttpStatusCode.Found) }
        assertSame(ProviderCheck.BlockedAddress, check())
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun `the answer of the provider repeats the credentials, they never reach the log, the result or its text`() {
        val results = mutableListOf<Any>()
        val logs = captureLogs {
            fake.handler = { respondText(fake.userInfo()) }
            results += check()
            fake.handler = { respondText("""{"user_info":{"username":"$user","password":"$pass""") } // JSON coupé : l'erreur citerait le texte
            results += check()
            fake.handler = { respondText("erreur pour $user / $pass : accès refusé") }
            results += check()
            fake.handler = { respondText(fake.userInfo(auth = "0")) }
            results += check()
        }
        val text = results.joinToString(" | ") { it.toString() }
        assertFalse(text, listOf(user, pass, "example.invalid").any { text.contains(it) })
        assertFalse(logs.toString(), logs.any { line -> listOf(user, pass, "player_api").any { line.contains(it) } })
    }
}
