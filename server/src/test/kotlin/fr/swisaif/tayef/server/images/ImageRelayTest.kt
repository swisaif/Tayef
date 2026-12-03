package fr.swisaif.tayef.server.images

import fr.swisaif.tayef.server.auth.AccountStatus
import fr.swisaif.tayef.server.auth.LoginResult
import fr.swisaif.tayef.server.auth.SESSION_COOKIE
import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.catalog.CatalogSection
import fr.swisaif.tayef.server.catalog.CatalogStore
import fr.swisaif.tayef.server.catalog.CatalogTestEnv
import fr.swisaif.tayef.server.catalog.Provider
import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.TestResolver
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.nio.file.Files
import java.nio.file.Path

/**
 * Ticket #168 : relais d'images réduites, de bout en bout — session, référence du catalogue du compte, garde d'adresse,
 * réduction, cache disque — contre un faux fournisseur HTTP local, PostgreSQL réel, et des images fabriquées par les tests.
 */
class ImageRelayTest {

    private val fake = FakeXtream()
    private val provider = Provider(fake)
    private val origin = "https://example.invalid"
    private val cacheDir: Path = Files.createTempDirectory("tayef-relay-test")
    private val unique = java.util.concurrent.atomic.AtomicInteger()

    @After
    fun stop() {
        fake.close()
        cacheDir.toFile().deleteRecursively()
    }

    private class Setup(val env: CatalogTestEnv, val images: ImageService, val cache: ImageCache)

    private fun setup(
        maxCacheBytes: Long = 50L * 1024 * 1024,
        http: GuardedClient = GuardedClient(TestResolver, allowLoopback = true, maxConcurrent = ImageService.FETCH_SLOTS),
    ): Setup {
        val env = CatalogTestEnv(fake)
        val cache = ImageCache(cacheDir, maxCacheBytes, env.clock)
        return Setup(env, ImageService(CatalogStore(env.dataSource), cache, http, env.clock), cache)
    }

    private fun icon(path: String) = "http://example.invalid:${fake.port}$path"

    /** Films 1..n, l'image du film i est servie par `/pics/m$i.png` (adresse du fournisseur). */
    private fun movies(n: Int, address: (Int) -> String = { icon("/pics/m$it.png") }) =
        (1..n).joinToString(",", "[", "]") { """{"stream_id":$it,"name":"Film $it","stream_icon":"${address(it)}","category_id":"0"}""" }

    private fun session(s: Setup, accountId: Long, email: String): String =
        (runBlocking { s.env.auth.login(email, "fixture_account_password_not_real") } as LoginResult.Success).token

    private fun serve(s: Setup, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { tayefModule(s.env.dataSource, s.env.auth, origin, s.env.subscriptions, s.env.catalog, images = s.images) }
        block()
    }

    private suspend fun HttpClient.image(token: String?, width: Any, ref: String): HttpResponse = get("/img/$width/$ref") {
        token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
    }

    private fun ref(id: Any, section: CatalogSection = CatalogSection.MOVIE) = ImageRef.of(section, id.toString())

    private fun pictureHits(path: String) = fake.requests.count { it == path }

    private fun png(path: String, bytes: ByteArray = TestImages.png(800, 1200)) = provider.picture(path) { respondBytes(bytes, ContentType.Image.PNG) }

    private fun account(s: Setup, email: String = "ami@example.invalid"): Pair<Long, String> {
        val id = s.env.activeAccount(email)
        return id to email
    }

    // ----------------------------------------------------------------------------------------------------- Parcours

    @Test
    fun `a film image comes back reduced, as JPEG, private, and the provider is not asked twice`() {
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(movies(3))
        png("/pics/m1.png")
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) {
            val first = client.image(token, 160, ref(1))
            assertEquals(HttpStatusCode.OK, first.status)
            assertEquals("image/jpeg", first.contentType()?.withoutParameters().toString())
            assertEquals("private, max-age=86400", first.headers[HttpHeaders.CacheControl])
            val decoded = TestImages.decode(first.bodyAsBytes())
            assertEquals(listOf(160, 240), listOf(decoded.width, decoded.height))
            assertEquals(1, pictureHits("/pics/m1.png"))
            // Une autre largeur est une autre image ; la même largeur vient du cache : aucun téléchargement.
            assertEquals(320, TestImages.decode(client.image(token, 320, ref(1)).bodyAsBytes()).width)
            assertEquals(2, pictureHits("/pics/m1.png"))
            repeat(3) { assertEquals(HttpStatusCode.OK, client.image(token, 160, ref(1)).status) }
            assertEquals("servie par le cache", 2, pictureHits("/pics/m1.png"))
        }
    }

    @Test
    fun `the cache is on disk and survives a restart of the service`() {
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(movies(1))
        png("/pics/m1.png")
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) { assertEquals(HttpStatusCode.OK, client.image(token, 160, ref(1)).status) }
        val restarted = Setup(s.env, ImageService(CatalogStore(s.env.dataSource), ImageCache(cacheDir, 50L * 1024 * 1024, s.env.clock), GuardedClient(TestResolver, allowLoopback = true, maxConcurrent = ImageService.FETCH_SLOTS), s.env.clock), s.cache)
        serve(restarted) { assertEquals(HttpStatusCode.OK, client.image(token, 160, ref(1)).status) }
        assertEquals(1, pictureHits("/pics/m1.png"))
    }

    @Test
    fun `live logos and series covers are served too, from their own tables`() {
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.live("""[{"stream_id":5,"name":"Chaîne","stream_icon":"${icon("/pics/l5.png")}","category_id":"0"}]""")
        provider.series("""[{"series_id":9,"name":"Série","cover":"${icon("/pics/s9.png")}","category_id":"0"}]""")
        png("/pics/l5.png", TestImages.png(200, 200, Color.GREEN))
        png("/pics/s9.png", TestImages.png(300, 450, Color.ORANGE))
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) {
            assertEquals(HttpStatusCode.OK, client.image(token, 160, ref(5, CatalogSection.LIVE)).status)
            assertEquals(HttpStatusCode.OK, client.image(token, 160, ref(9, CatalogSection.SERIES)).status)
            // La section fait partie de la référence : le film n° 5 n'existe pas.
            assertEquals(HttpStatusCode.NotFound, client.image(token, 160, ref(5, CatalogSection.MOVIE)).status)
        }
    }

    // ------------------------------------------------------------------------------------------------------- Accès

    @Test
    fun `anonymous and suspended accounts get nothing, and a width off the list is refused`() {
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(movies(1))
        png("/pics/m1.png")
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) {
            assertEquals(HttpStatusCode.Unauthorized, client.image(null, 160, ref(1)).status)
            assertEquals(HttpStatusCode.Unauthorized, client.image("jeton_inconnu", 160, ref(1)).status)
            listOf("100", "159", "161", "0", "-160", "99999", "abc", "160.5").forEach { w ->
                val r = client.image(token, w, ref(1))
                assertEquals(w, HttpStatusCode.BadRequest, r.status)
                assertEquals("""{"error":"invalid_width"}""", r.bodyAsText())
            }
            assertEquals(0, pictureHits("/pics/m1.png"))
            runBlocking { s.env.auth.decide(id, AccountStatus.SUSPENDED) }
            assertEquals(HttpStatusCode.Unauthorized, client.image(token, 160, ref(1)).status)
        }
    }

    @Test
    fun `a crafted reference with a null character is a plain 404, never a server error`() {
        // PostgreSQL refuse le caractère nul dans un texte ; aucune source n'en produit (`clean`), donc un tel identifiant n'existe pas (#218).
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(movies(1))
        png("/pics/m1.png")
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) {
            listOf("m:1\u0000", "m:\u0000", "l:a\u0000b", "s:\u00001").forEach { raw ->
                val crafted = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray(Charsets.UTF_8))
                val r = client.image(token, 160, crafted)
                assertEquals(raw.replace("\u0000", "<NUL>"), HttpStatusCode.NotFound, r.status)
                assertEquals("""{"error":"not_found"}""", r.bodyAsText())
            }
            assertEquals("la vraie image reste servie", HttpStatusCode.OK, client.image(token, 160, ref(1)).status)
            assertEquals("rien n'est demandé au fournisseur pour une référence fabriquée", 1, pictureHits("/pics/m1.png"))
        }
    }

    @Test
    fun `a reference is only valid in the catalogue of the account, and two accounts with the same item id get their own picture`() {
        val s = setup()
        val (a, emailA) = account(s, "a@example.invalid")
        val (b, emailB) = account(s, "b@example.invalid")
        provider.categories(1)
        // Même identifiant de film (1) chez les deux comptes, mais pas la même image ; le film 2 n'existe que chez B.
        provider.answer("get_vod_streams") {
            val red = request.queryParameters["username"] == FakeXtream.USER
            respondText(
                if (red) movies(1) { icon("/pics/rouge.png") } else """[{"stream_id":1,"name":"Film","stream_icon":"${icon("/pics/bleue.png")}"},{"stream_id":2,"name":"Seulement B","stream_icon":"${icon("/pics/bleue.png")}"}]""",
                ContentType.Application.Json,
            )
        }
        png("/pics/rouge.png", TestImages.png(400, 400, Color.RED))
        png("/pics/bleue.png", TestImages.png(400, 400, Color.BLUE))
        s.env.subscribe(a)
        s.env.subscribe(b, user = "fixture_user_2")
        val tokenA = session(s, a, emailA)
        val tokenB = session(s, b, emailB)
        serve(s) {
            val forA = TestImages.center(TestImages.decode(client.image(tokenA, 160, ref(1)).bodyAsBytes()))
            val forB = TestImages.center(TestImages.decode(client.image(tokenB, 160, ref(1)).bodyAsBytes()))
            assertTrue("A voit du rouge : $forA", forA.red > 150 && forA.blue < 100)
            assertTrue("B voit du bleu : $forB", forB.blue > 150 && forB.red < 100)
            // La référence d'un élément qui n'est que dans la copie de B ne donne rien à A.
            assertEquals(HttpStatusCode.NotFound, client.image(tokenA, 160, ref(2)).status)
            assertEquals(HttpStatusCode.OK, client.image(tokenB, 160, ref(2)).status)
            listOf("", "n_importe_quoi", java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("http://example.invalid/x.png".toByteArray())).forEach {
                assertEquals(it, HttpStatusCode.NotFound, client.image(tokenA, 160, it.ifEmpty { "x" }).status)
            }
        }
    }

    // ----------------------------------------------------------------------------- Images refusées, garde d'adresse

    @Test
    fun `images that are huge, not images, or in a format that is not accepted are refused, quickly`() {
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(movies(7))
        // Le fournisseur affirme toujours « image/jpeg » : seul le contenu décide.
        fun lying(n: Int, bytes: ByteArray) = provider.picture("/pics/m$n.png") { respondBytes(bytes, ContentType.Image.JPEG) }
        lying(1, TestImages.pngClaiming(50_000, 50_000))
        lying(2, "Ceci n'est pas une image".toByteArray())
        lying(3, "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1))
        lying(4, TestImages.gif(40, 40))
        lying(5, TestImages.png(400, 400).copyOf(50))
        lying(6, ByteArray(6 * 1024 * 1024) { 1 }) // plus que les 5 Mio d'entrée
        png("/pics/m7.png", TestImages.png(400, 400))
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) {
            val start = System.nanoTime()
            (1..6).forEach { n ->
                val r = client.image(token, 160, ref(n))
                assertEquals("film $n", HttpStatusCode.BadGateway, r.status)
                assertEquals("""{"error":"image_unavailable"}""", r.bodyAsText())
            }
            assertTrue("refusées sans calcul lourd", System.nanoTime() - start < 10_000_000_000L)
            assertEquals("une image valide passe toujours", HttpStatusCode.OK, client.image(token, 160, ref(7)).status)
        }
    }

    @Test
    fun `an address inside the provider data is refused by the guard before any connection`() {
        // Client strict (bouclage refusé), comme en production : le faux fournisseur est sur le bouclage et ne doit rien recevoir.
        val s = setup(http = GuardedClient(TestResolver, maxConcurrent = ImageService.FETCH_SLOTS))
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(
            movies(5) { n ->
                when (n) {
                    1 -> icon("/pics/m1.png") // bouclage
                    2 -> "http://169.254.169.254/latest/meta-data/x.png"
                    3 -> "http://10.0.0.1/x.png"
                    4 -> "http://private.example.invalid/x.png"
                    else -> "http://[::1]:${fake.port}/pics/m5.png"
                }
            },
        )
        png("/pics/m1.png")
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) {
            (1..5).forEach { n -> assertEquals("film $n", HttpStatusCode.BadGateway, client.image(token, 160, ref(n)).status) }
            assertEquals("le faux fournisseur n'a rien reçu : ${fake.requests}", 0, fake.requests.count { it.startsWith("/pics/") })
        }
    }

    @Test
    fun `an address that is not a plain image address is not even tried`() {
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(
            movies(4) { n ->
                when (n) {
                    1 -> "http://fixture_user:fixture_password_not_real@example.invalid:${fake.port}/pics/m1.png"
                    2 -> icon("/pics/m2.png") + "?password=secret"
                    3 -> "ftp://example.invalid/m3.png"
                    else -> ""
                }
            },
        )
        png("/pics/m1.png"); png("/pics/m2.png")
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) {
            (1..4).forEach { n -> assertEquals("film $n", HttpStatusCode.NotFound, client.image(token, 160, ref(n)).status) }
            assertEquals(0, fake.requests.count { it.startsWith("/pics/") })
        }
    }

    @Test
    fun `a failed image is remembered for a few minutes, then tried again`() {
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(movies(1))
        provider.picture("/pics/m1.png") { respondBytes("panne".toByteArray(), ContentType.Text.Plain, HttpStatusCode.InternalServerError) }
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) {
            assertEquals(HttpStatusCode.BadGateway, client.image(token, 160, ref(1)).status)
            repeat(3) { assertEquals(HttpStatusCode.BadGateway, client.image(token, 160, ref(1)).status) }
            assertEquals("un seul essai tant que l'échec est retenu", 1, pictureHits("/pics/m1.png"))
            png("/pics/m1.png")
            s.env.clock.now += 11 * 60 * 1000L
            assertEquals(HttpStatusCode.OK, client.image(token, 160, ref(1)).status)
            assertEquals(2, pictureHits("/pics/m1.png"))
        }
    }

    // --------------------------------------------------------------------------------------------------- Concurrence

    @Test
    fun `a page of thirty pictures at once gets thirty pictures, none is turned away`() {
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(movies(30))
        (1..30).forEach { n -> provider.picture("/pics/m$n.png") { delay(150); respondBytes(TestImages.png(300, 450), ContentType.Image.PNG) } }
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) {
            val statuses = coroutineScope { (1..30).map { n -> async { client.image(token, 160, ref(n)).status } }.awaitAll() }
            assertEquals(List(30) { HttpStatusCode.OK }, statuses)
            assertEquals(30, fake.requests.count { it.startsWith("/pics/") })
        }
    }

    @Test
    fun `twenty simultaneous requests for the same picture download it once`() {
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(movies(1))
        provider.picture("/pics/m1.png") { delay(500); respondBytes(TestImages.png(300, 450), ContentType.Image.PNG) }
        s.env.subscribe(id)
        val token = session(s, id, email)
        serve(s) {
            val statuses = coroutineScope { (1..20).map { async { client.image(token, 160, ref(1)).status } }.awaitAll() }
            assertEquals(List(20) { HttpStatusCode.OK }, statuses)
            assertEquals("un seul téléchargement", 1, pictureHits("/pics/m1.png"))
        }
    }

    // ----------------------------------------------------------------------------------------------------- Secrets

    @Test
    fun `no address of the provider appears in the log nor in an answer, even when an image fails`() {
        val s = setup()
        val (id, email) = account(s)
        provider.categories(1)
        provider.movies(movies(3))
        provider.picture("/pics/m1.png") { respondBytes(TestImages.pngClaiming(50_000, 50_000), ContentType.Image.PNG) }
        provider.picture("/pics/m2.png") { respondBytes("panne".toByteArray(), ContentType.Text.Plain, HttpStatusCode.BadGateway) }
        png("/pics/m3.png")
        s.env.subscribe(id)
        val token = session(s, id, email)
        val answers = mutableListOf<String>()
        val logs = captureLogs {
            serve(s) {
                (1..3).forEach { n -> client.image(token, 160, ref(n)).let { answers += it.status.value.toString() + " " + (if (it.status == HttpStatusCode.OK) "" else it.bodyAsText()) } }
                answers += client.image(token, 160, "n_importe_quoi").bodyAsText()
            }
        }
        val secrets = listOf("example.invalid", "pics", "m1.png", "m2.png", fake.port.toString(), FakeXtream.USER, FakeXtream.PASSWORD)
        assertEquals("502 {\"error\":\"image_unavailable\"}", answers[0])
        assertEquals("502 {\"error\":\"image_unavailable\"}", answers[1])
        assertEquals("200 ", answers[2])
        assertEquals("""{"error":"not_found"}""", answers[3])
        assertFalse("réponses : $answers", answers.any { a -> secrets.any { a.contains(it) } })
        assertFalse("journal : $logs", logs.any { l -> secrets.any { l.contains(it) } })
        assertTrue(logs.isNotEmpty())
    }

    private fun HttpResponse.contentType() = headers[HttpHeaders.ContentType]?.let { io.ktor.http.ContentType.parse(it) }
}
