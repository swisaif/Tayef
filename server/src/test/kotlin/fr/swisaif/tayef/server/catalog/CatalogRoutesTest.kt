package fr.swisaif.tayef.server.catalog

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
import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.TestResolver
import fr.swisaif.tayef.server.subscription.CredentialCipher
import fr.swisaif.tayef.server.subscription.CredentialKey
import fr.swisaif.tayef.server.subscription.SubscriptionService
import fr.swisaif.tayef.server.subscription.SubscriptionStore
import fr.swisaif.tayef.server.subscription.XtreamClient
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respondText
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.sql.DataSource

/** Ticket #164 : `GET /api/me/catalog/status` et `POST /api/me/catalog/refresh` — droits, origine, limite, aucune adresse en réponse. */
class CatalogRoutesTest {

    private val origin = "https://example.invalid"
    private val password = "fixture_account_password_not_real"
    private val clock = TestClock()
    private val fake = FakeXtream()
    private val url get() = "http://example.invalid:${fake.port}"

    @After
    fun stop() = fake.close()

    private class Server(val dataSource: DataSource, val auth: AuthService, val subscriptions: SubscriptionService, val catalog: CatalogSync)

    private fun server(): Server {
        val (_, dataSource) = TestDatabase.fresh()
        fr.swisaif.tayef.server.Database.migrate(dataSource)
        val auth = AuthService(AccountStore(dataSource), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val key = CredentialKey.parse(Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() }))
        val subscriptions = SubscriptionService(
            SubscriptionStore(dataSource), CredentialCipher(key), XtreamClient(GuardedClient(TestResolver, allowLoopback = true)), clock,
        )
        val catalog = CatalogSync(subscriptions::source, CatalogStore(dataSource), GuardedClient(TestResolver, allowLoopback = true), clock)
        subscriptions.attach(catalog)
        return Server(dataSource, auth, subscriptions, catalog)
    }

    private fun flow(block: suspend ApplicationTestBuilder.(Server) -> Unit) {
        val server = server()
        testApplication {
            application { tayefModule(server.dataSource, server.auth, origin, server.subscriptions, server.catalog) }
            block(server)
        }
    }

    /** Le fournisseur répond aux six actions de la synchronisation ; [streams] décide de la réponse des chaînes du Direct. */
    private fun provider(vod: String = "[]", series: String = "[]", streams: suspend ApplicationCall.() -> Unit) {
        fake.handler = {
            when (request.queryParameters["action"]) {
                "get_vod_streams" -> respondText(vod, ContentType.Application.Json)
                "get_series" -> respondText(series, ContentType.Application.Json)
                null -> respondText(fake.userInfo(), ContentType.Application.Json)
                "get_live_categories" -> respondText("""[{"category_id":"1","category_name":"Films"}]""", ContentType.Application.Json)
                "get_live_streams" -> streams()
                else -> respondText("[]", ContentType.Application.Json)
            }
        }
    }

    private fun channels(n: Int) = (1..n).joinToString(",", "[", "]") { """{"stream_id":$it,"name":"Chaîne $it","stream_icon":"http://example.invalid/$it.png","category_id":"1"}""" }

    private fun activeToken(server: Server, email: String, subscribe: Boolean): Pair<Long, String> = runBlocking {
        server.auth.request(email, password)
        val id = server.auth.accounts(AccountStatus.PENDING).items.single { it.email == email }.id
        server.auth.decide(id, AccountStatus.ACTIVE)
        val token = (server.auth.login(email, password) as LoginResult.Success).token
        if (subscribe) {
            server.subscriptions.save(id, url, FakeXtream.USER, FakeXtream.PASSWORD)
            settle(server, id)
        }
        id to token
    }

    private suspend fun settle(server: Server, id: Long) = withTimeout(30_000) { while (server.catalog.isRunning(id)) delay(20) }

    private suspend fun HttpClient.status(token: String?) = get("/api/me/catalog/status") { token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") } }

    private suspend fun HttpClient.refresh(token: String?, from: String? = origin): HttpResponse = post("/api/me/catalog/refresh") {
        from?.let { header(HttpHeaders.Origin, it) }
        token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
    }

    @Test
    fun `anonymous requests, and accounts without a subscription, get nothing`() = flow { server ->
        assertEquals(HttpStatusCode.Unauthorized, client.status(null).status)
        assertEquals(HttpStatusCode.Unauthorized, client.refresh(null).status)
        val (_, token) = activeToken(server, "ami@example.invalid", subscribe = false)
        assertEquals(HttpStatusCode.NotFound, client.status(token).status)
        assertEquals("""{"error":"no_subscription"}""", client.status(token).bodyAsText())
        assertEquals(HttpStatusCode.NotFound, client.refresh(token).status)
    }

    @Test
    fun `the status tells the state and the count, never an address nor a channel`() = flow { server ->
        val films = (1..7).joinToString(",", "[", "]") { """{"stream_id":$it,"name":"Film $it"}""" }
        val series = (1..4).joinToString(",", "[", "]") { """{"series_id":$it,"name":"Série $it"}""" }
        provider(vod = films, series = series) { respondText(channels(25), ContentType.Application.Json) }
        val (id, token) = activeToken(server, "ami@example.invalid", subscribe = true)
        val body = client.status(token).bodyAsText()
        assertTrue(body, body.startsWith("""{"state":"ok","lastSyncAt":"2026-11-16T11:00:00Z","liveCount":25,"movieCount":7,"seriesCount":4"""))
        assertFalse(body, listOf("example.invalid", FakeXtream.USER, FakeXtream.PASSWORD, "Chaîne", "Film", "Série", ".png").any { body.contains(it) })

        // Une synchronisation en échec : un code neutre, jamais le message du fournisseur.
        clock.now += 60 * 60 * 1000L
        provider { respondText("erreur ${FakeXtream.USER} ${FakeXtream.PASSWORD}", status = HttpStatusCode.InternalServerError) }
        server.catalog.request(id)
        settle(server, id)
        val failed = client.status(token).bodyAsText()
        assertTrue(failed, failed.contains(""""state":"failed"""") && failed.contains(""""failure":"unreachable""""))
        assertFalse(failed, listOf("example.invalid", FakeXtream.USER, FakeXtream.PASSWORD).any { failed.contains(it) })
    }

    @Test
    fun `refresh checks the origin, then is limited to one per five minutes`() = flow { server ->
        provider { respondText(channels(3), ContentType.Application.Json) }
        val (id, token) = activeToken(server, "ami@example.invalid", subscribe = true)
        assertEquals(HttpStatusCode.Forbidden, client.refresh(token, from = "https://autre.example.invalid").status)
        assertEquals(HttpStatusCode.Forbidden, client.refresh(token, from = null).status)

        val first = client.refresh(token)
        assertEquals(HttpStatusCode.Accepted, first.status)
        assertEquals("""{"state":"running"}""", first.bodyAsText())
        settle(server, id)
        val second = client.refresh(token)
        assertEquals(HttpStatusCode.TooManyRequests, second.status)
        assertEquals("300", second.headers[HttpHeaders.RetryAfter])
        clock.now += 5 * 60 * 1000L
        assertEquals(HttpStatusCode.Accepted, client.refresh(token).status)
        settle(server, id)
    }

    @Test
    fun `a refresh while a sync is running joins it, it does not start another`() = flow { server ->
        provider { respondText(channels(3), ContentType.Application.Json) }
        val (id, token) = activeToken(server, "ami@example.invalid", subscribe = true)
        provider { delay(1_500); respondText(channels(3), ContentType.Application.Json) }
        fake.requests.clear()
        assertEquals(HttpStatusCode.Accepted, client.refresh(token).status)
        assertEquals(HttpStatusCode.Accepted, client.refresh(token).status)
        assertEquals(HttpStatusCode.Accepted, client.refresh(token).status)
        settle(server, id)
        assertEquals(1, fake.requests.count { it.contains("get_live_streams") })
    }

    @Test
    fun `a suspended account cannot read nor refresh`() = flow { server ->
        provider { respondText(channels(3), ContentType.Application.Json) }
        val (id, token) = activeToken(server, "ami@example.invalid", subscribe = true)
        runBlocking { server.auth.decide(id, AccountStatus.SUSPENDED) }
        assertEquals(HttpStatusCode.Unauthorized, client.status(token).status)
        assertEquals(HttpStatusCode.Unauthorized, client.refresh(token).status)
    }
}
