package fr.swisaif.tayef.server.stream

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
import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.TestResolver
import fr.swisaif.tayef.server.subscription.SubscriptionSource
import fr.swisaif.tayef.server.subscription.XtreamCredentials
import fr.swisaif.tayef.server.tayefModule
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/**
 * Ticket #169 : relais vidéo contre un faux serveur Xtream local (vrai serveur HTTP) et un vrai serveur Tayef (Netty),
 * avec une vraie connexion entre eux : `Range`, flux, limite par contenu, redirections gardées, aucune fuite.
 */
class StreamRelayTest {

    private val origin = "https://example.invalid"
    private val clock = TestClock()
    private val fake = FakeXtream()
    private val file = ByteArray(2_000_000) { (it * 31 + 7).toByte() }
    private val gate = CompletableDeferred<Unit>()

    @Volatile
    private var liveClosed = false

    @Volatile
    private var slowFilmClosed = false

    private lateinit var dataSource: DataSource
    private lateinit var auth: AuthService
    private lateinit var limiter: PlaybackLimiter
    private lateinit var relayServer: EmbeddedServer<*, *>
    private var relayPort = 0
    private var accountId = 0L
    private lateinit var token: String
    private lateinit var tokenWithoutSubscription: String

    private val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).readTimeout(20, TimeUnit.SECONDS).build()
    private val pool = Executors.newFixedThreadPool(8)

    @Before
    fun start() {
        val (_, ds) = TestDatabase.fresh()
        dataSource = ds
        Database.migrate(ds)
        auth = AuthService(AccountStore(ds), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val (id, session) = account("ami@example.invalid")
        accountId = id
        token = session
        tokenWithoutSubscription = account("sans@example.invalid").second
        catalog(accountId)
        val credentials = XtreamCredentials.restore("http://example.invalid:${fake.port}", FakeXtream.USER, FakeXtream.PASSWORD)
        limiter = PlaybackLimiter(clock)
        val relay = StreamRelay(
            source = { account -> if (account == accountId) SubscriptionSource(credentials, "src-1") else null },
            dataSource = ds,
            http = GuardedClient(TestResolver, allowLoopback = true, readTimeoutMs = 10_000, callTimeoutMs = 0, maxConcurrent = 16),
            limiter = limiter,
            // Session revérifiée toutes les 200 ms pendant le relais (#226), au lieu de 10 s.
            recheckMs = 200,
        )
        fake.handler = { provider() }
        relayServer = embeddedServer(Netty, port = 0, host = "127.0.0.1") { tayefModule(ds, auth, origin, stream = relay) }.start(wait = false)
        relayPort = runBlocking { relayServer.engine.resolvedConnectors().first().port }
    }

    @After
    fun stop() {
        gate.complete(Unit)
        pool.shutdownNow()
        relayServer.stop(0, 0)
        fake.close()
    }

    private fun account(email: String): Pair<Long, String> = runBlocking {
        auth.request(email, "fixture_account_password_not_real")
        val id = auth.accounts(AccountStatus.PENDING).items.single { it.email == email }.id
        auth.decide(id, AccountStatus.ACTIVE)
        id to (auth.login(email, "fixture_account_password_not_real") as LoginResult.Success).token
    }

    /** Copie du catalogue du compte : deux chaînes, cinq films, un épisode (écrite directement, sans synchronisation). */
    private fun catalog(id: Long) = dataSource.connection.use { c ->
        c.prepareStatement(
            "INSERT INTO xtream_subscription (account_id, key_version, nonce, ciphertext, created_at, updated_at, source_id) " +
                "VALUES (?, 1, ?, ?, now(), now(), 'src-1')",
        ).use { st ->
            st.setLong(1, id)
            st.setBytes(2, ByteArray(12))
            st.setBytes(3, ByteArray(16))
            st.executeUpdate()
        }
        c.createStatement().use { st ->
            st.executeUpdate("INSERT INTO live_stream (source_id, stream_id, position, name) VALUES ('src-1', '11', 0, 'Chaîne'), ('src-1', '12', 1, 'Chaîne 2'), ('src-1', '13', 2, 'Chaîne 3')")
            st.executeUpdate(
                "INSERT INTO vod_stream (source_id, stream_id, position, name, extension) VALUES ('src-1', '21', 0, 'Film', 'mkv'), " +
                    "('src-1', '22', 1, 'Film lent', 'mp4'), ('src-1', '23', 2, 'Film redirigé dehors', 'avi'), " +
                    "('src-1', '24', 3, 'Film redirigé', NULL), ('src-1', '25', 4, 'Film refusé', 'mp4'), ('src-1', '26', 5, 'Extension étrange', 'mkv/../x'), " +
                    "('src-1', '27', 6, 'Film très lent', 'mp4')",
            )
            st.executeUpdate("INSERT INTO series_info (source_id, series_id, fetched_at, expires_at) VALUES ('src-1', '77', now(), now() + interval '1 day')")
            st.executeUpdate("INSERT INTO series_episode (source_id, series_id, episode_id, position, extension) VALUES ('src-1', '77', '31', 0, 'mp4')")
        }
    }

    /** Le faux fournisseur, avec les identifiants dans le chemin comme un vrai. */
    private suspend fun ApplicationCall.provider() {
        val prefix = "/${FakeXtream.USER}/${FakeXtream.PASSWORD}/"
        val path = request.path()
        when {
            path == "/movie${prefix}21.mkv" -> serveFile("video/x-matroska")
            path == "/movie${prefix}22.mp4" -> {
                gate.await()
                serveFile("video/mp4")
            }
            path == "/movie${prefix}23.avi" -> {
                response.header(HttpHeaders.Location, "http://private.example.invalid/movie${prefix}23.avi")
                respondText("", status = HttpStatusCode.Found)
            }
            path == "/movie${prefix}24.mp4" -> {
                response.header(HttpHeaders.Location, "/movie${prefix}21.mkv")
                respondText("", status = HttpStatusCode.Found)
            }
            path == "/movie${prefix}25.mp4" -> {
                response.header("X-Panel", "panneau ${FakeXtream.USER}")
                respondText("refusé ${FakeXtream.USER} ${FakeXtream.PASSWORD}", status = HttpStatusCode.Forbidden)
            }
            path == "/series${prefix}31.mp4" -> respondBytes(file.copyOf(1000), ContentType.Text.Html)
            // Film de taille connue, envoyé lentement (16 Kio toutes les 10 ms) : sa lecture dure plus d'une minute.
            path == "/movie${prefix}27.mp4" -> respondOutputStream(ContentType.parse("video/mp4"), contentLength = SLOW_FILM_BYTES) {
                try {
                    repeat(SLOW_FILM_CHUNKS) {
                        write(file, 0, CHUNK)
                        flush()
                        Thread.sleep(10)
                    }
                } catch (e: IOException) {
                    slowFilmClosed = true
                }
            }
            path.startsWith("/live$prefix") && path.endsWith(".ts") -> respondOutputStream(ContentType.parse("video/mp2t")) {
                val chunk = ByteArray(16 * 1024) { 0x47 }
                try {
                    while (true) {
                        write(chunk)
                        flush()
                        Thread.sleep(10)
                    }
                } catch (e: IOException) {
                    liveClosed = true
                }
            }
            else -> respondText("inconnu", status = HttpStatusCode.NotFound)
        }
    }

    private suspend fun ApplicationCall.serveFile(type: String) {
        response.header("Set-Cookie", "panel=secret-${FakeXtream.PASSWORD}")
        response.header(HttpHeaders.AcceptRanges, "bytes")
        val range = request.headers[HttpHeaders.Range]
        if (range == null) return respondBytes(file, ContentType.parse(type))
        val (start, end) = range.removePrefix("bytes=").split('-').let { it[0].toInt() to (it[1].toIntOrNull() ?: (file.size - 1)) }
        response.header(HttpHeaders.ContentRange, "bytes $start-$end/${file.size}")
        respondBytes(file.copyOfRange(start, end + 1), ContentType.parse(type), HttpStatusCode.PartialContent)
    }

    private fun get(path: String, range: String? = null, session: String? = token): Response = http.newCall(
        Request.Builder().url("http://127.0.0.1:$relayPort$path")
            .apply { session?.let { header("Cookie", "$SESSION_COOKIE=$it") } }
            .apply { range?.let { header("Range", it) } }
            .build(),
    ).execute()

    private fun Response.errorCode(): String = use { it.body.string() }

    private val secrets get() = listOf(FakeXtream.USER, FakeXtream.PASSWORD, "example.invalid", ":${fake.port}", "secret", "panneau")

    @Test
    fun `a byte range is relayed exactly, with only the useful headers`() {
        get("/stream/movie/21", range = "bytes=100-199").use { r ->
            assertEquals(206, r.code)
            assertArrayEquals(file.copyOfRange(100, 200), r.body.bytes())
            assertEquals("bytes 100-199/2000000", r.header("Content-Range"))
            assertEquals("100", r.header("Content-Length"))
            assertEquals("bytes", r.header("Accept-Ranges"))
            assertEquals("video/x-matroska", r.header("Content-Type"))
            assertNull(r.header("Set-Cookie"))
            val all = r.headers.toString()
            assertFalse(all, secrets.any { all.contains(it) })
        }
        get("/stream/movie/21").use { r ->
            assertEquals(200, r.code)
            assertEquals("2000000", r.header("Content-Length"))
            assertArrayEquals(file, r.body.bytes())
        }
        get("/stream/movie/21", range = "bytes=1999990-").use { r ->
            assertEquals(206, r.code)
            assertArrayEquals(file.copyOfRange(1_999_990, 2_000_000), r.body.bytes())
        }
    }

    @Test
    fun `a channel variant that is not the displayed entry is relayed like any other - the quality choice depends on it`() {
        // « Chaîne 3 » est une variante de « Chaîne » (même catégorie, même clé) qui n'est pas l'entrée affichée du groupe (#210, #214).
        dataSource.connection.use { c ->
            c.createStatement().use { st ->
                st.executeUpdate("UPDATE live_stream SET variant_key = 'chaine' WHERE source_id = 'src-1' AND stream_id IN ('11', '13')")
                st.executeUpdate("UPDATE live_stream SET is_primary = false WHERE source_id = 'src-1' AND stream_id = '13'")
            }
        }
        get("/stream/live/13").use { r ->
            assertEquals(200, r.code)
            assertEquals(10_000, r.body.source().readByteArray(10_000).size)
        }
    }

    @Test
    fun `many Range requests on the same film count once, a third content is refused, the place comes back`() {
        // Un Direct ouvert, et cinq requêtes `Range` sur un même film, toutes en cours en même temps (le fournisseur attend).
        val live = get("/stream/live/11")
        assertEquals(200, live.code)
        val ranges = (0 until 5).map { i -> pool.submit(Callable { get("/stream/movie/22", range = "bytes=${i * 1000}-${i * 1000 + 999}").use { it.code to it.body.bytes() } }) }
        waitUntil { limiter.count(accountId) == 2 }

        val third = get("/stream/movie/21")
        assertEquals(HttpStatusCode.TooManyRequests.value, third.code)
        assertEquals("""{"error":"too_many_playbacks"}""", third.errorCode())

        gate.complete(Unit)
        ranges.forEachIndexed { i, future ->
            val (code, bytes) = future.get(20, TimeUnit.SECONDS)
            assertEquals(206, code)
            assertArrayEquals(file.copyOfRange(i * 1000, i * 1000 + 1000), bytes)
        }
        // Le Direct est toujours en cours : un autre film reste refusé tant que le film lent compte encore (délai de 30 s)…
        live.body.source().readByteArray(10_000)
        assertEquals(2, limiter.count(accountId))
        live.close()
        // … puis, sans aucune requête en cours, un nouveau contenu prend la place d'une lecture arrêtée.
        waitUntil { liveClosed }
        assertEquals(206, get("/stream/movie/21", range = "bytes=0-9").use { it.code })
        clock.now += 30_000
        waitUntil { limiter.count(accountId) == 0 }
    }

    @Test
    fun `the provider connection is closed as soon as the browser stops`() {
        val logs = captureLogs {
            val live = get("/stream/live/12")
            assertEquals("video/mp2t", live.header("Content-Type"))
            assertEquals(100_000, live.body.source().readByteArray(100_000).size)
            assertFalse(liveClosed)
            live.close()
            waitUntil { liveClosed }
            // Place rendue (fin du relais), puis le temps que la ligne de requête soit écrite.
            clock.now += 30_000
            waitUntil { limiter.count(accountId) == 0 }
            Thread.sleep(300)
        }
        // Un navigateur qui part (chaîne changée, onglet fermé) est une fin normale, pas une erreur interne.
        assertTrue(logs.toString(), logs.none { "Erreur interne" in it || "-> 500" in it })
    }

    /** Une nouvelle session du compte (réactivé s'il a été suspendu). */
    private fun session(): String = runBlocking {
        auth.decide(accountId, AccountStatus.ACTIVE)
        (auth.login("ami@example.invalid", "fixture_account_password_not_real") as LoginResult.Success).token
    }

    /**
     * Lit le flux jusqu'à sa fin ou sa coupure ; échoue s'il coule encore après [limitMs]. Rend le nombre d'octets lus.
     * Sans revérification de la session, un Direct ne s'arrête jamais : c'est la limite qui fait échouer l'essai.
     */
    private fun readUntilCut(response: Response, limitMs: Long = 5_000): Long {
        val start = System.currentTimeMillis()
        val source = response.body.source()
        val buffer = okio.Buffer()
        var total = 0L
        try {
            while (true) {
                val n = source.read(buffer, 64L * 1024)
                if (n < 0) break
                total += n
                buffer.clear()
                if (System.currentTimeMillis() - start > limitMs) throw AssertionError("le flux coule encore après $limitMs ms")
            }
        } catch (e: IOException) {
            // Connexion coupée par le serveur : le flux est arrêté.
        } finally {
            response.close()
        }
        return total
    }

    @Test
    fun `a playback in progress stops once the session no longer counts`() {
        // Chaque cas : un Direct en cours (le fournisseur ne s'arrête jamais), puis la session cesse de valoir.
        val cuts = listOf<Pair<String, suspend (String) -> Unit>>(
            "compte suspendu" to { _ -> auth.decide(accountId, AccountStatus.SUSPENDED) },
            "sessions coupées par l'administrateur" to { _ -> auth.revokeSessions(accountId) },
            "déconnexion" to { session -> auth.logout(session) },
            "compte supprimé" to { _ -> auth.deleteAccount(accountId, null) },
        )
        val logs = captureLogs {
            cuts.forEach { (name, cut) ->
                val session = session()
                liveClosed = false
                val live = get("/stream/live/11", session = session)
                assertEquals(name, 200, live.code)
                assertEquals(name, 100_000, live.body.source().readByteArray(100_000).size)
                runBlocking { cut(session) }
                readUntilCut(live)
                // La connexion au fournisseur est fermée et la place de lecture rendue.
                waitUntil { liveClosed }
                clock.now += 30_000
                waitUntil { limiter.count(accountId) == 0 }
            }
        }
        // Rien de nouveau dans le journal : seulement les lignes de requête.
        assertTrue(logs.toString(), logs.filter { "/stream/" in it }.all { Regex("^GET /stream/live/11 -> 200$").matches(it) })
        assertTrue(logs.toString(), logs.none { "Exception" in it || "rror" in it })
    }

    @Test
    fun `a film of known length stops too, mid-way`() {
        val session = session()
        val film = get("/stream/movie/27", session = session)
        assertEquals(200, film.code)
        assertEquals(SLOW_FILM_BYTES.toString(), film.header("Content-Length"))
        assertEquals(100_000, film.body.source().readByteArray(100_000).size)
        runBlocking { auth.decide(accountId, AccountStatus.SUSPENDED) }
        assertTrue("coupé avant la fin", readUntilCut(film) < SLOW_FILM_BYTES - 100_000)
        waitUntil { slowFilmClosed }
    }

    @Test
    fun `an active account keeps playing across many checks`() {
        val live = get("/stream/live/12")
        val source = live.body.source()
        val end = System.currentTimeMillis() + 1_500 // plus de 7 vérifications de 200 ms
        var total = 0L
        while (System.currentTimeMillis() < end) total += source.readByteArray(16 * 1024).size
        assertTrue("le flux coule toujours : $total octets", total > 500_000)
        assertFalse(liveClosed)
        live.close()
        waitUntil { liveClosed }
    }

    @Test
    fun `redirects are followed only to allowed addresses, provider errors are neutral`() {
        val outside = get("/stream/movie/23")
        assertEquals(502, outside.code)
        assertEquals("""{"error":"blocked_address"}""", outside.errorCode())

        get("/stream/movie/24", range = "bytes=0-99").use { r ->
            assertEquals(206, r.code)
            assertArrayEquals(file.copyOf(100), r.body.bytes())
            assertNull(r.header("Location"))
        }

        val refused = get("/stream/movie/25")
        assertEquals(502, refused.code)
        val body = refused.errorCode()
        assertEquals("""{"error":"provider_refused"}""", body)
        // Une ouverture refusée ne garde pas la place au-delà du délai.
        clock.now += 30_000
        assertEquals(0, limiter.count(accountId))
    }

    @Test
    fun `only contents of the account catalog are relayed, with a safe type`() {
        assertEquals(401, get("/stream/movie/21", session = null).use { it.code })
        assertEquals(409, get("/stream/movie/21", session = tokenWithoutSubscription).use { it.code })
        listOf("/stream/movie/99", "/stream/live/21", "/stream/episode/21", "/stream/podcast/21", "/stream/movie/..%2F21", "/stream/movie/26", "/stream/movie/21%00", "/stream/live/%0011", "/stream/episode/3%001").forEach { path ->
            assertEquals(path, 404, get(path).use { it.code })
        }
        // Rien de tout cela n'atteint le fournisseur : ni contenu inconnu, ni extension illisible recopiée dans l'adresse.
        assertTrue(fake.requests.toString(), fake.requests.isEmpty())
        assertEquals(416, get("/stream/movie/21", range = "bytes=0-1,5-6").use { it.code })
        assertEquals(416, get("/stream/movie/21", range = "lignes=0-1").use { it.code })
        get("/stream/episode/31").use { r ->
            assertEquals(200, r.code)
            assertEquals("application/octet-stream", r.header("Content-Type"))
            assertEquals(1000, r.body.bytes().size)
        }
    }

    @Test
    fun `no address, user nor password in answers or in the log`() {
        val logs = captureLogs {
            listOf("/stream/movie/21" to "bytes=0-9", "/stream/movie/23" to null, "/stream/movie/25" to null, "/stream/movie/99" to null, "/stream/episode/31" to null)
                .forEach { (path, range) ->
                    get(path, range).use { r ->
                        val text = r.headers.toString() + if (r.code >= 400) r.body.string() else ""
                        assertFalse("$path : $text", secrets.any { text.contains(it) })
                    }
                }
        }
        assertTrue(logs.any { it.contains("GET /stream/movie/21 -> 206") })
        assertFalse(logs.joinToString("\n"), logs.any { line -> secrets.any { line.contains(it) } })
    }

    @Test
    fun `measure - relaying 200 MB keeps the memory flat`() {
        assumeTrue("mesure seulement avec TAYEF_MEASURE=1", System.getenv("TAYEF_MEASURE") == "1")
        val size = 200L * 1024 * 1024
        fake.handler = {
            respondOutputStream(ContentType.parse("video/mp4"), contentLength = size) {
                val chunk = ByteArray(256 * 1024) { 1 }
                var sent = 0L
                while (sent < size) {
                    val n = minOf(chunk.size.toLong(), size - sent).toInt()
                    write(chunk, 0, n)
                    sent += n
                }
            }
        }
        val runtime = Runtime.getRuntime()
        System.gc()
        val before = runtime.totalMemory() - runtime.freeMemory()
        var peak = before
        val sampler = pool.submit { while (!Thread.currentThread().isInterrupted) { peak = maxOf(peak, runtime.totalMemory() - runtime.freeMemory()); Thread.sleep(20) } }
        val start = System.nanoTime()
        var total = 0L
        get("/stream/movie/22").use { r ->
            val buffer = ByteArray(64 * 1024)
            val input = r.body.byteStream()
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
            }
        }
        gate.complete(Unit)
        val seconds = (System.nanoTime() - start) / 1e9
        sampler.cancel(true)
        assertEquals(size, total)
        val growthMb = (peak - before) / 1024.0 / 1024.0
        val line = "MESURE relais : ${size / 1024 / 1024} Mio en %.2f s, %.0f Mio/s, mémoire occupée +%.0f Mio au plus".format(seconds, size / 1024.0 / 1024.0 / seconds, growthMb)
        java.io.File("build/mesure-relais.txt").writeText(line + "\n")
        System.err.println(line)
        assertTrue("mémoire : +$growthMb Mio", growthMb < 128)
    }

    private fun waitUntil(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("condition jamais remplie")
            Thread.sleep(20)
        }
    }

    private companion object {
        const val CHUNK = 16 * 1024
        const val SLOW_FILM_CHUNKS = 6_000
        const val SLOW_FILM_BYTES = SLOW_FILM_CHUNKS.toLong() * CHUNK
    }
}
