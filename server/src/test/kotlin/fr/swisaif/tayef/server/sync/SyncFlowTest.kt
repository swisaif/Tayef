package fr.swisaif.tayef.server.sync

import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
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
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.sql.DataSource

/**
 * Ticket #170 : reprise et favoris partagés, contre PostgreSQL réel. « La box » et « le web » sont deux sessions du même
 * compte ; la source est celle de l'abonnement (ici une table en mémoire), jamais celle envoyée.
 */
class SyncFlowTest {

    private val origin = "https://example.invalid"
    private val password = "fixture_account_password_not_real"
    private val clock = TestClock()
    private val sources = HashMap<Long, String>()
    private val json = Json { ignoreUnknownKeys = false }

    private class Server(val dataSource: DataSource, val auth: AuthService, val sync: SyncService)

    private fun flow(block: suspend ApplicationTestBuilder.(Server) -> Unit) {
        val (_, dataSource) = TestDatabase.fresh()
        Database.migrate(dataSource)
        val auth = AuthService(AccountStore(dataSource), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val server = Server(dataSource, auth, SyncService({ id -> sources[id] }, SyncStore(dataSource), clock))
        testApplication {
            application { tayefModule(server.dataSource, server.auth, origin, sync = server.sync) }
            block(server)
        }
    }

    /** Compte actif avec un abonnement (source `source`) ; rend son numéro et une session. */
    private fun account(server: Server, email: String, source: String? = "source-$email"): Pair<Long, String> = runBlocking {
        server.auth.request(email, password)
        val id = server.auth.accounts(AccountStatus.PENDING).items.single { it.email == email }.id
        server.auth.decide(id, AccountStatus.ACTIVE)
        source?.let { sources[id] = it }
        id to (server.auth.login(email, password) as LoginResult.Success).token
    }

    /** Une deuxième session du même compte (l'autre appareil). */
    private fun secondSession(server: Server, email: String): String = runBlocking {
        (server.auth.login(email, password) as LoginResult.Success).token
    }

    private suspend fun HttpClient.send(path: String, token: String?, body: String, from: String? = origin): HttpResponse = put(path) {
        from?.let { header(HttpHeaders.Origin, it) }
        token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun HttpClient.read(path: String, token: String?): HttpResponse = get(path) {
        token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
    }

    private suspend fun HttpClient.progress(token: String, after: Long = 0): ProgressPage =
        json.decodeFromString(ProgressPage.serializer(), read("/api/me/progress?after=$after", token).also { assertEquals(HttpStatusCode.OK, it.status) }.bodyAsText())

    private suspend fun HttpClient.favorites(token: String, after: Long = 0): FavoritePage =
        json.decodeFromString(FavoritePage.serializer(), read("/api/me/favorites?after=$after", token).also { assertEquals(HttpStatusCode.OK, it.status) }.bodyAsText())

    private fun episode(position: Long, updatedAt: Long, extra: String = "") =
        """{"type":"EPISODE","contentId":"1201","seriesId":"77","season":1,"episode":3,"positionMs":$position,"durationMs":2400000,"updatedAt":$updatedAt$extra}"""

    private fun items(vararg item: String) = item.joinToString(",", """{"items":[""", "]}")

    @Test
    fun `anonymous requests are refused, an account without subscription gets 409, writes need the site origin`() = flow { server ->
        assertEquals(HttpStatusCode.Unauthorized, client.read("/api/me/progress", null).status)
        assertEquals(HttpStatusCode.Unauthorized, client.send("/api/me/favorites", null, items()).status)
        val (_, token) = account(server, "sans@example.invalid", source = null)
        val none = client.read("/api/me/progress", token)
        assertEquals(HttpStatusCode.Conflict, none.status)
        assertEquals("""{"error":"no_subscription"}""", none.bodyAsText())
        assertEquals(HttpStatusCode.Conflict, client.send("/api/me/progress", token, items(episode(1, 1))).status)

        val (_, other) = account(server, "ami@example.invalid")
        assertEquals(HttpStatusCode.Forbidden, client.send("/api/me/progress", other, items(episode(1, 1)), from = "https://autre.example.invalid").status)
        assertEquals(HttpStatusCode.Forbidden, client.send("/api/me/progress", other, items(episode(1, 1)), from = null).status)
        val favorite = items("""{"type":"MOVIE","id":"9","title":"Film","updatedAt":1}""")
        assertEquals(HttpStatusCode.Forbidden, client.send("/api/me/favorites", other, favorite, from = "https://autre.example.invalid").status)
        assertEquals(HttpStatusCode.Forbidden, client.send("/api/me/favorites", other, favorite, from = null).status)
        assertTrue(client.progress(other).items.isEmpty())
        assertTrue(client.favorites(other).items.isEmpty())
    }

    @Test
    fun `the most recent write wins, an older one is ignored and the cursor does not move`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        val web = secondSession(server, "ami@example.invalid")
        val t = clock.now - 60_000

        assertEquals("""{"accepted":1,"ignored":0}""", client.send("/api/me/progress", box, items(episode(60_000, t))).bodyAsText())
        assertEquals("""{"accepted":1,"ignored":0}""", client.send("/api/me/progress", web, items(episode(120_000, t + 1_000))).bodyAsText())
        val page = client.progress(box)
        assertEquals(120_000L, page.items.single().positionMs)

        // La box renvoie une position plus ancienne : ignorée, le curseur ne bouge pas.
        assertEquals("""{"accepted":0,"ignored":1}""", client.send("/api/me/progress", box, items(episode(90_000, t + 500))).bodyAsText())
        val after = client.progress(box, page.next)
        assertTrue(after.items.isEmpty())
        assertEquals(page.next, after.next)
        assertEquals(120_000L, client.progress(web).items.single().positionMs)
    }

    @Test
    fun `for favorites too, the most recent wins and an older change is ignored`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        val web = secondSession(server, "ami@example.invalid")
        val t = clock.now - 60_000
        client.send("/api/me/favorites", box, items("""{"type":"SERIES","id":"77","title":"Série","updatedAt":$t}"""))
        assertEquals("""{"accepted":1,"ignored":0}""", client.send("/api/me/favorites", web, items("""{"type":"SERIES","id":"77","deleted":true,"updatedAt":${t + 10}}""")).bodyAsText())
        val page = client.favorites(box)
        assertTrue(page.items.single().deleted)

        // La box, en retard, renvoie le favori comme s'il existait encore : ignoré, la suppression tient.
        assertEquals("""{"accepted":0,"ignored":1}""", client.send("/api/me/favorites", box, items("""{"type":"SERIES","id":"77","title":"Série","updatedAt":${t + 5}}""")).bodyAsText())
        assertTrue(client.favorites(box, page.next).items.isEmpty())
        assertTrue(client.favorites(web).items.single().deleted)
    }

    @Test
    fun `a record encoded by the box serializer is accepted as is, field by field`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        val record = ProgressRecord(
            sourceId = "uuid-local-de-la-box", type = ProgressType.EPISODE, contentId = "1201", seriesId = "77", season = 2, episode = 5,
            positionMs = 61_000, durationMs = 2_400_000, completed = true, updatedAt = clock.now - 1_000, title = "Série",
            image = "https://example.invalid/s.jpg", extension = "mkv", next = EpisodeRef("1202", 2, 6),
        )
        // Même encodeur que la box : un champ ajouté dans `shared` sans être pris en compte ici fait échouer cet essai.
        val boxJson = Json.encodeToString(ProgressRecord.serializer(), record)
        assertEquals(HttpStatusCode.OK, client.send("/api/me/progress", box, """{"items":[$boxJson]}""").status)
        val back = client.progress(box).items.single()
        assertEquals(record.copy(sourceId = "source-ami@example.invalid"), back.toRecord("source-ami@example.invalid"))
    }

    @Test
    fun `the same key twice in one send keeps the most recent`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        val t = clock.now - 60_000
        val sent = client.send("/api/me/progress", box, items(episode(10_000, t + 2), episode(20_000, t + 1), episode(30_000, t + 3)))
        assertEquals("""{"accepted":2,"ignored":1}""", sent.bodyAsText())
        assertEquals(30_000L, client.progress(box).items.single().positionMs)
    }

    @Test
    fun `a write without title, image or duration keeps the known ones`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        val t = clock.now - 60_000
        client.send("/api/me/progress", box, items(episode(60_000, t, ""","title":"Série","image":"https://example.invalid/s.jpg","extension":"mkv","next":{"contentId":"1202","season":1,"number":4}""")))
        client.send("/api/me/progress", box, items("""{"type":"EPISODE","contentId":"1201","positionMs":300000,"updatedAt":${t + 1}}"""))
        val record = client.progress(box).items.single()
        assertEquals(300_000L, record.positionMs)
        assertEquals("Série", record.title)
        assertEquals("https://example.invalid/s.jpg", record.image)
        assertEquals("mkv", record.extension)
        assertEquals(2_400_000L, record.durationMs)
        assertEquals("77", record.seriesId)
        assertEquals("1202", record.next?.contentId)
    }

    @Test
    fun `a favorite deleted on one device disappears on the other after the cursor`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        val web = secondSession(server, "ami@example.invalid")
        val t = clock.now - 60_000
        client.send("/api/me/favorites", box, items("""{"type":"LIVE","id":"5","title":"beIN SPORTS 1","image":"https://example.invalid/b.png","updatedAt":$t}"""))
        val first = client.favorites(web)
        assertEquals("beIN SPORTS 1", first.items.single().title)
        assertFalse(first.items.single().deleted)

        assertEquals("""{"accepted":1,"ignored":0}""", client.send("/api/me/favorites", box, items("""{"type":"LIVE","id":"5","deleted":true,"updatedAt":${t + 1}}""")).bodyAsText())
        val change = client.favorites(web, first.next).items.single()
        assertTrue(change.deleted)
        assertEquals("beIN SPORTS 1", change.title)
    }

    @Test
    fun `an old-dated write sent after a read is still received, the cursor comes from the server`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        val web = secondSession(server, "ami@example.invalid")
        client.send("/api/me/progress", web, items(episode(60_000, clock.now)))
        val cursor = client.progress(box).next

        // Une box à l'heure fausse (1970) envoie un film jamais vu : il doit arriver quand même.
        client.send("/api/me/progress", web, items("""{"type":"MOVIE","contentId":"42","positionMs":5000,"updatedAt":5}"""))
        val next = client.progress(box, cursor)
        assertEquals(listOf("42"), next.items.map { it.contentId })
        assertTrue(next.next > cursor)
    }

    @Test
    fun `a time in the future is brought back to the server time`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        client.send("/api/me/progress", box, items(episode(60_000, clock.now + 24 * 60 * 60 * 1000L)))
        client.send("/api/me/favorites", box, items("""{"type":"MOVIE","id":"9","title":"Film","updatedAt":${clock.now + 3_600_000}}"""))
        assertEquals(clock.now, client.progress(box).items.single().updatedAt)
        assertEquals(clock.now, client.favorites(box).items.single().updatedAt)

        // Sans ce retour à l'heure du serveur, une écriture « de demain » bloquerait toutes les suivantes.
        clock.now += 1_000
        client.send("/api/me/progress", box, items(episode(90_000, clock.now)))
        assertEquals(90_000L, client.progress(box).items.single().positionMs)
    }

    @Test
    fun `an account never reads nor changes the records of another`() = flow { server ->
        val (_, a) = account(server, "a@example.invalid", source = "meme-source")
        val (_, b) = account(server, "b@example.invalid", source = "meme-source")
        client.send("/api/me/progress", a, items(episode(60_000, clock.now - 10)))
        client.send("/api/me/favorites", a, items("""{"type":"MOVIE","id":"9","title":"Film","updatedAt":${clock.now - 10}}"""))
        assertTrue(client.progress(b).items.isEmpty())
        assertTrue(client.favorites(b).items.isEmpty())

        client.send("/api/me/progress", b, items(episode(999_000, clock.now)))
        client.send("/api/me/favorites", b, items("""{"type":"MOVIE","id":"9","deleted":true,"updatedAt":${clock.now}}"""))
        assertEquals(60_000L, client.progress(a).items.single().positionMs)
        assertFalse(client.favorites(a).items.single().deleted)
    }

    @Test
    fun `the source sent by the device is ignored, a new subscription hides the old records`() = flow { server ->
        val (id, box) = account(server, "ami@example.invalid")
        val sent = client.send("/api/me/progress", box, items(episode(60_000, clock.now - 10, ""","sourceId":"une-autre-source"""")))
        assertEquals(HttpStatusCode.OK, sent.status)
        val body = client.read("/api/me/progress", box).bodyAsText()
        assertTrue(body, body.contains(""""contentId":"1201""""))
        assertFalse("la source n'est jamais renvoyée : $body", body.contains("sourceId") || body.contains("source-"))
        val favorite = client.send("/api/me/favorites", box, items("""{"type":"MOVIE","id":"9","title":"Film","updatedAt":1,"sourceId":"une-autre-source"}"""))
        assertEquals(HttpStatusCode.OK, favorite.status)
        val favorites = client.read("/api/me/favorites", box).bodyAsText()
        assertTrue(favorites, favorites.contains(""""id":"9""""))
        assertFalse(favorites, favorites.contains("sourceId") || favorites.contains("source-"))

        sources[id] = "nouvel-abonnement"
        assertTrue(client.progress(box).items.isEmpty())
        assertTrue(client.favorites(box).items.isEmpty())
    }

    @Test
    fun `pages of 200 at most, with a cursor to continue`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        val t = clock.now - 1_000_000
        repeat(2) { round ->
            val batch = (0 until 125).map { i -> """{"type":"MOVIE","contentId":"${round * 125 + i}","positionMs":1000,"updatedAt":${t + i}}""" }
            assertEquals(HttpStatusCode.OK, client.send("/api/me/progress", box, items(*batch.toTypedArray())).status)
        }
        val first = client.progress(box)
        assertEquals(200, first.items.size)
        assertTrue(first.more)
        val second = client.progress(box, first.next)
        assertEquals(50, second.items.size)
        assertFalse(second.more)
        assertEquals(250, (first.items + second.items).map { it.contentId }.toSet().size)
        assertEquals(10, json.decodeFromString(ProgressPage.serializer(), client.read("/api/me/progress?limit=10", box).bodyAsText()).items.size)
    }

    @Test
    fun `bad requests are refused and nothing is written`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        val tooMany = (0..SyncRules.MAX_ITEMS).map { """{"type":"MOVIE","contentId":"$it","updatedAt":1}""" }
        assertEquals("""{"error":"too_many_items"}""", client.send("/api/me/progress", box, items(*tooMany.toTypedArray())).bodyAsText())
        // Une seule valeur fausse refuse tout l'envoi, sans jamais la recopier dans la réponse.
        val invalid = client.send("/api/me/progress", box, items(episode(60_000, 1), """{"type":"MOVIE","contentId":"x y z","updatedAt":1}"""))
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
        assertEquals("""{"error":"invalid_item"}""", invalid.bodyAsText())
        assertEquals(HttpStatusCode.BadRequest, client.send("/api/me/favorites", box, """{"items":[{"type":"PODCAST","id":"1"}]}""").status)
        val badFavorite = client.send("/api/me/favorites", box, items("""{"type":"MOVIE","id":"9","title":"Film","updatedAt":1}""", """{"type":"MOVIE","id":"x y","title":"Film","updatedAt":1}"""))
        assertEquals("""{"error":"invalid_item"}""", badFavorite.bodyAsText())
        // Caractère nul : PostgreSQL le refuse (erreur 500 avant #234) ; c'est un refus propre, rien n'est écrit.
        listOf(
            "/api/me/progress" to """{"type":"MOVIE","contentId":"1","updatedAt":1,"title":"A\u0000B"}""",
            "/api/me/progress" to """{"type":"MOVIE","contentId":"1","updatedAt":1,"image":"https://example.invalid/a\u0000.jpg"}""",
            "/api/me/favorites" to """{"type":"MOVIE","id":"9","title":"F\u0000","updatedAt":1}""",
        ).forEach { (path, item) ->
            val nul = client.send(path, box, items(item))
            assertEquals(path, HttpStatusCode.BadRequest, nul.status)
            assertEquals("""{"error":"invalid_item"}""", nul.bodyAsText())
        }
        val tooManyFavorites = (0..SyncRules.MAX_ITEMS).map { """{"type":"MOVIE","id":"$it","title":"Film","updatedAt":1}""" }
        assertEquals("""{"error":"too_many_items"}""", client.send("/api/me/favorites", box, items(*tooManyFavorites.toTypedArray())).bodyAsText())
        assertEquals("""{"error":"invalid_cursor"}""", client.read("/api/me/favorites?after=-5", box).bodyAsText())
        assertEquals(HttpStatusCode.BadRequest, client.send("/api/me/progress", box, """{"items":[{"type":"MOVIE","contentId":"1","inconnu":1}]}""").status)
        listOf("after=-1", "after=abc", "limit=0", "limit=201").forEach {
            assertEquals(it, """{"error":"invalid_cursor"}""", client.read("/api/me/progress?$it", box).bodyAsText())
        }
        assertTrue(client.progress(box).items.isEmpty())
        assertTrue(client.favorites(box).items.isEmpty())
    }

    @Test
    fun `a full sync send is accepted beyond the 16 KiB of other routes, a larger one is refused`() = flow { server ->
        val (_, box) = account(server, "ami@example.invalid")
        val title = "Épisode très long ".repeat(15).take(SyncRules.MAX_TITLE)
        val batch = (0 until SyncRules.MAX_ITEMS).map { i ->
            """{"type":"MOVIE","contentId":"$i","positionMs":1000,"updatedAt":1,"title":"$title","image":"https://example.invalid/${"p".repeat(1500)}.jpg"}"""
        }
        val body = items(*batch.toTypedArray())
        assertTrue(body.toByteArray().size > 300 * 1024)
        assertEquals("""{"accepted":200,"ignored":0}""", client.send("/api/me/progress", box, body).bodyAsText())
        assertEquals(HttpStatusCode.PayloadTooLarge, client.send("/api/me/progress", box, body + " ".repeat(SYNC_MAX_BODY_BYTES.toInt())).status)
        assertEquals(HttpStatusCode.PayloadTooLarge, client.send("/api/session", null, """{"email":"${"a".repeat(20_000)}"}""").status)
    }

    @Test
    fun `a suspended account can no longer read nor write`() = flow { server ->
        val (id, box) = account(server, "ami@example.invalid")
        client.send("/api/me/progress", box, items(episode(60_000, 1)))
        runBlocking { server.auth.decide(id, AccountStatus.SUSPENDED) }
        assertEquals(HttpStatusCode.Unauthorized, client.read("/api/me/progress", box).status)
        assertEquals(HttpStatusCode.Unauthorized, client.send("/api/me/favorites", box, items()).status)
    }
}
