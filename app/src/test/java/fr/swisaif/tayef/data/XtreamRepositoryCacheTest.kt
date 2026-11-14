package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.XtreamFixtures
import fr.swisaif.tayef.testutil.expectFailure
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * `XtreamRepository` + `CatalogDiskCache` + `XtreamApi` SANS réseau réel (D17) : un intercepteur OkHttp répond avec des
 * corps JSON fictifs. Premier chargement, « cache d'abord », actualisation transactionnelle, échecs, réponses vides.
 * N'appelle jamais `liveItem`, `movieItem`, `episodeItem`, `shortEpg` ni `parseEpg` (elles exigent `android.net.Uri` /
 * `Base64`, indisponibles en test JVM).
 */
class XtreamRepositoryCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock(NOW)
    private val server = FakeXtreamServer()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        cacheDir = File(tmp.root, "catalog-cache")
    }

    private fun repository(
        sourceId: String = Fixtures.SOURCE_A,
        using: FakeXtreamServer = server,
        clockToUse: Clock = clock,
    ): XtreamRepository {
        val repository = XtreamRepository(XtreamApi(using.client, json), json, CatalogDiskCache(cacheDir, json), clockToUse)
        repository.restore(Fixtures.credentials(sourceId))
        return repository
    }

    private fun diskFile(type: ContentType, sourceId: String = Fixtures.SOURCE_A) =
        File(cacheDir, "$sourceId/${type.name.lowercase()}.json")

    private fun offlineServer(): FakeXtreamServer =
        FakeXtreamServer().also { it.failure = IOException("le réseau ne doit pas être utilisé") }

    private suspend fun XtreamRepository.loadEverything() {
        catalog(ContentType.LIVE)
        catalog(ContentType.MOVIE)
        catalog(ContentType.SERIES)
    }

    // ---------------------------------------------------------------- Premier chargement

    @Test
    fun `first load without a cache fetches the network then writes the disk cache`() = runBlocking<Unit> {
        val repo = repository()
        assertNull(repo.peekCategories(ContentType.LIVE))
        assertNull(repo.fetchedAt(ContentType.LIVE))
        assertFalse(diskFile(ContentType.LIVE).exists())

        val categories = repo.categories(ContentType.LIVE)

        assertEquals(listOf("1", "2"), categories.map { it.id })
        assertEquals(
            "récupération complète : catégories puis chaînes",
            listOf(XtreamFixtures.LIVE_CATEGORIES, XtreamFixtures.LIVE_STREAMS),
            server.requests.toList(),
        )
        assertEquals(NOW, repo.fetchedAt(ContentType.LIVE))
        assertTrue("cache disque écrit", diskFile(ContentType.LIVE).isFile)
        assertNotNull(repo.peekCategories(ContentType.LIVE))
    }

    @Test
    fun `every section is fetched with its own pair of actions and cached on disk`() = runBlocking<Unit> {
        val repo = repository()
        repo.loadEverything()

        assertEquals(
            listOf(
                XtreamFixtures.LIVE_CATEGORIES, XtreamFixtures.LIVE_STREAMS,
                XtreamFixtures.VOD_CATEGORIES, XtreamFixtures.VOD_STREAMS,
                XtreamFixtures.SERIES_CATEGORIES, XtreamFixtures.SERIES,
            ),
            server.requests.toList(),
        )
        for (type in ContentType.entries) assertTrue("cache disque de $type", diskFile(type).isFile)
    }

    @Test
    fun `a loaded section is served from memory without further network calls`() = runBlocking<Unit> {
        val repo = repository()
        repo.catalog(ContentType.MOVIE)
        server.clearRequests()

        repo.catalog(ContentType.MOVIE)
        repo.categories(ContentType.MOVIE)
        repo.findItem(ContentType.MOVIE, "201")

        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `the request carries the fake credentials and the action as query parameters`() = runBlocking<Unit> {
        repository().categories(ContentType.LIVE)

        val url = server.urls.first()
        assertTrue(url, url.startsWith("https://example.invalid/player_api.php?"))
        assertTrue(url, url.contains("username=fixture_user"))
        assertTrue(url, url.contains("password=fixture_password_not_real"))
        assertTrue(url, url.contains("action=get_live_categories"))
    }

    @Test
    fun `without a source nothing can be loaded and no request is made`() = runBlocking<Unit> {
        val repo = XtreamRepository(XtreamApi(server.client, json), json, CatalogDiskCache(cacheDir, json), clock)

        expectFailure<IllegalStateException> { repo.catalog(ContentType.LIVE) }
        expectFailure<IllegalStateException> { repo.refresh(ContentType.LIVE) }
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `the source id is the internal id and a blank id means no source`() = runBlocking<Unit> {
        val repo = repository(sourceId = Fixtures.SOURCE_A)
        assertEquals(Fixtures.SOURCE_A, repo.sourceId)
        assertEquals(Fixtures.SOURCE_A, repo.sourceIdFlow.first())
        assertEquals(Fixtures.credentials(Fixtures.SOURCE_A), repo.credentials)

        val blank = repository(sourceId = "")
        assertNull(blank.sourceId)
        assertNull(blank.sourceIdFlow.first())

        repo.logout()
        assertNull(repo.sourceId)
        assertNull(repo.credentials)
        expectFailure<IllegalStateException> { repo.refresh(ContentType.LIVE) }
        assertTrue(server.requests.isEmpty())
    }

    // ---------------------------------------------------------------- Cache d'abord

    @Test
    fun `a second repository on the same folder reads the disk cache without any network call`() = runBlocking<Unit> {
        val first = repository()
        first.loadEverything()
        val liveItems = first.catalog(ContentType.LIVE)
        val liveStreams = first.liveStreams()
        val movies = first.catalog(ContentType.MOVIE)
        val series = first.catalog(ContentType.SERIES)
        val categories = ContentType.entries.associateWith { first.categories(it) }

        // « Processus redémarré » : nouveau dépôt, nouvelle mémoire, et un serveur qui échoue à TOUTE requête.
        val offline = offlineServer()
        val second = repository(using = offline)

        assertEquals(liveItems, second.catalog(ContentType.LIVE))
        assertEquals(liveStreams, second.liveStreams())
        assertEquals(movies, second.catalog(ContentType.MOVIE))
        assertEquals(series, second.catalog(ContentType.SERIES))
        for (type in ContentType.entries) assertEquals(categories[type], second.categories(type))
        assertTrue("aucun appel réseau : cache d'abord", offline.requests.isEmpty())
    }

    @Test
    fun `the disk cache keeps the original fetch time`() = runBlocking<Unit> {
        repository().catalog(ContentType.LIVE)

        clock.advance(3_600_000)
        val second = repository(using = offlineServer())
        second.catalog(ContentType.LIVE)

        assertEquals("heure de récupération d'origine, pas l'heure de lecture du cache", NOW, second.fetchedAt(ContentType.LIVE))
    }

    @Test
    fun `an unreadable disk cache is ignored and rebuilt from the network`() = runBlocking<Unit> {
        repository().catalog(ContentType.LIVE)
        diskFile(ContentType.LIVE).writeText("{ ceci n'est pas du JSON")

        val second = repository()
        val items = second.catalog(ContentType.LIVE)

        assertEquals(listOf("101", "102", "103"), items.map { it.id })
        assertEquals("réseau utilisé car le cache est illisible", 4, server.requests.size)
        // Le cache est réécrit proprement.
        val third = repository(using = offlineServer())
        assertEquals(listOf("101", "102", "103"), third.catalog(ContentType.LIVE).map { it.id })
    }

    @Test
    fun `without a source id the disk cache is never used`() = runBlocking<Unit> {
        val repo = repository(sourceId = "")
        repo.catalog(ContentType.LIVE)

        assertEquals(2, server.requests.size)
        assertFalse("aucun fichier de cache sans identifiant de source", cacheDir.exists() && cacheDir.walk().any { it.isFile })

        repository(sourceId = "").catalog(ContentType.LIVE)
        assertEquals("rien n'a été mis en cache : nouvelle récupération", 4, server.requests.size)
    }

    // ---------------------------------------------------------------- Actualisation

    @Test
    fun `refresh replaces the snapshot and increments updates`() = runBlocking<Unit> {
        val repo = repository()
        assertEquals(listOf("201", "202", "203"), repo.catalog(ContentType.MOVIE).map { it.id })
        val before = repo.updates(ContentType.MOVIE).value

        server.setContent(XtreamFixtures.contentB())
        clock.advance(60_000)
        repo.refresh(ContentType.MOVIE)

        assertEquals("une notification", before + 1, repo.updates(ContentType.MOVIE).value)
        assertEquals(listOf("201", "204"), repo.catalog(ContentType.MOVIE).map { it.id })
        assertEquals(listOf("10", "40"), repo.categories(ContentType.MOVIE).map { it.id })
        assertEquals("Film A remasterisé", repo.findItem(ContentType.MOVIE, "201")!!.title)
        assertNull("film disparu de la source", repo.findItem(ContentType.MOVIE, "202"))
        assertEquals(NOW + 60_000, repo.fetchedAt(ContentType.MOVIE))
    }

    @Test
    fun `each successful refresh increments updates once`() = runBlocking<Unit> {
        val repo = repository()
        repo.catalog(ContentType.LIVE)
        val start = repo.updates(ContentType.LIVE).value

        repeat(3) {
            clock.advance(60_000)
            repo.refresh(ContentType.LIVE)
        }

        assertEquals(start + 3, repo.updates(ContentType.LIVE).value)
    }

    @Test
    fun `refreshing one section leaves the others untouched`() = runBlocking<Unit> {
        val repo = repository()
        repo.loadEverything()
        val liveBefore = repo.catalog(ContentType.LIVE)
        val seriesBefore = repo.catalog(ContentType.SERIES)
        val liveVersion = repo.updates(ContentType.LIVE).value
        val seriesVersion = repo.updates(ContentType.SERIES).value

        server.setContent(XtreamFixtures.contentB())
        clock.advance(60_000)
        repo.refresh(ContentType.MOVIE)

        assertEquals(liveBefore, repo.catalog(ContentType.LIVE))
        assertEquals(seriesBefore, repo.catalog(ContentType.SERIES))
        assertEquals(liveVersion, repo.updates(ContentType.LIVE).value)
        assertEquals(seriesVersion, repo.updates(ContentType.SERIES).value)
    }

    @Test
    fun `a successful refresh is written to the disk cache`() = runBlocking<Unit> {
        val repo = repository()
        repo.catalog(ContentType.MOVIE)

        server.setContent(XtreamFixtures.contentB())
        clock.advance(60_000)
        repo.refresh(ContentType.MOVIE)

        val restarted = repository(using = offlineServer())
        assertEquals(listOf("201", "204"), restarted.catalog(ContentType.MOVIE).map { it.id })
        assertEquals(NOW + 60_000, restarted.fetchedAt(ContentType.MOVIE))
    }

    @Test
    fun `during a refresh readers see the previous snapshot entirely, then the new one entirely`() = runBlocking<Unit> {
        val repo = repository()
        repo.catalog(ContentType.MOVIE)
        server.setContent(XtreamFixtures.contentB())
        clock.advance(60_000)

        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.beforeResponse = { action ->
            if (action == XtreamFixtures.VOD_STREAMS) {
                reached.countDown()
                check(release.await(10, TimeUnit.SECONDS)) { "libération attendue" }
            }
        }
        val refresh = async(Dispatchers.Default) { repo.refresh(ContentType.MOVIE) }
        try {
            assertTrue("requête des films atteinte", reached.await(10, TimeUnit.SECONDS))

            // Les catégories de B sont déjà téléchargées, mais RIEN n'est publié : lecture entière de A.
            assertEquals(listOf("10", "20"), repo.categories(ContentType.MOVIE).map { it.id })
            assertEquals(listOf("201", "202", "203"), repo.catalog(ContentType.MOVIE).map { it.id })
        } finally {
            release.countDown()
        }
        refresh.await()

        assertEquals(listOf("10", "40"), repo.categories(ContentType.MOVIE).map { it.id })
        assertEquals(listOf("201", "204"), repo.catalog(ContentType.MOVIE).map { it.id })
    }

    @Test
    fun `refresh without an in memory snapshot replaces the disk cached one`() = runBlocking<Unit> {
        repository().catalog(ContentType.MOVIE)

        val restarted = repository()
        server.setContent(XtreamFixtures.contentB())
        clock.advance(60_000)
        restarted.refresh(ContentType.MOVIE)

        assertEquals(listOf("201", "204"), restarted.catalog(ContentType.MOVIE).map { it.id })
        val third = repository(using = offlineServer())
        assertEquals(listOf("201", "204"), third.catalog(ContentType.MOVIE).map { it.id })
    }

    @Test
    fun `a refresh requested before a concurrent full fetch finished is satisfied by it`() = runBlocking<Unit> {
        val repo = repository()
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.beforeResponse = { action ->
            if (action == XtreamFixtures.LIVE_STREAMS) {
                reached.countDown()
                check(release.await(10, TimeUnit.SECONDS)) { "libération attendue" }
            }
        }

        val firstLoad = async(Dispatchers.Default) { repo.catalog(ContentType.LIVE) }
        assertTrue(reached.await(10, TimeUnit.SECONDS)) // la première récupération tient le verrou de la section
        // UNDISPATCHED : la demande prend son heure (NOW) puis attend le verrou AVANT le retour de async, sans pause.
        val refresh = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { repo.refresh(ContentType.LIVE) }
        clock.advance(1_000) // la récupération se terminera APRÈS la demande
        release.countDown()

        firstLoad.await()
        refresh.await()
        assertEquals(
            "une seule récupération complète a suffi",
            1,
            server.requestCount(XtreamFixtures.LIVE_STREAMS),
        )
    }

    @Test
    fun `concurrent first loads fetch the section only once`() = runBlocking<Unit> {
        val repo = repository()

        val results = (1..8).map { async(Dispatchers.Default) { repo.catalog(ContentType.MOVIE).map { it.id } } }.awaitAll()

        assertTrue(results.all { it == listOf("201", "202", "203") })
        assertEquals(1, server.requestCount(XtreamFixtures.VOD_STREAMS))
        assertEquals(1, server.requestCount(XtreamFixtures.VOD_CATEGORIES))
    }

    @Test
    fun `a cache stamped in the future by a wrong device clock does not block a refresh`() = runBlocking<Unit> {
        // Hors liste explicite, cohérent avec RefreshPolicy.isDue (« horodatage futur ⇒ actualisation due ») : une TV
        // dont l'horloge a été corrigée vers le passé ne doit pas voir ses actualisations ignorées en silence.
        repository().catalog(ContentType.LIVE) // cache écrit à l'heure NOW
        clock.now = NOW - 3_600_000 // l'horloge de l'appareil recule d'une heure
        val restarted = repository()
        assertEquals(listOf("101", "102", "103"), restarted.catalog(ContentType.LIVE).map { it.id }) // relu du disque

        server.setContent(XtreamFixtures.contentB())
        restarted.refresh(ContentType.LIVE)

        assertEquals(
            "l'actualisation demandée doit récupérer la nouvelle version",
            listOf("101", "104"),
            restarted.catalog(ContentType.LIVE).map { it.id },
        )
    }

    // ---------------------------------------------------------------- Échecs réseau

    @Test
    fun `a network failure during refresh rethrows and keeps both memory and disk caches`() = runBlocking<Unit> {
        val repo = repository()
        val loaded = repo.catalog(ContentType.LIVE)
        val loadedCategories = repo.categories(ContentType.LIVE)
        val fetchedAt = repo.fetchedAt(ContentType.LIVE)
        val version = repo.updates(ContentType.LIVE).value
        val diskBefore = diskFile(ContentType.LIVE).readText()

        server.failure = IOException("réseau coupé (simulé)")
        clock.advance(60_000)
        val error = expectFailure<IOException> { repo.refresh(ContentType.LIVE) }

        assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("réseau coupé"))
        assertEquals("cache mémoire conservé", loaded, repo.catalog(ContentType.LIVE))
        assertEquals(loadedCategories, repo.categories(ContentType.LIVE))
        assertEquals(fetchedAt, repo.fetchedAt(ContentType.LIVE))
        assertEquals("aucune notification", version, repo.updates(ContentType.LIVE).value)
        assertEquals("cache disque conservé", diskBefore, diskFile(ContentType.LIVE).readText())
        assertFalse("pas de fichier temporaire orphelin", File(diskFile(ContentType.LIVE).path + ".tmp").exists())
    }

    @Test
    fun `after a failed refresh the next restart still reads the old disk cache`() = runBlocking<Unit> {
        val repo = repository()
        val loaded = repo.catalog(ContentType.LIVE)
        server.failure = IOException("réseau coupé (simulé)")
        clock.advance(60_000)
        expectFailure<IOException> { repo.refresh(ContentType.LIVE) }

        val restarted = repository(using = offlineServer())
        assertEquals(loaded, restarted.catalog(ContentType.LIVE))
    }

    @Test
    fun `a network failure on the very first load rethrows and caches nothing`() = runBlocking<Unit> {
        server.failure = IOException("hors ligne (simulé)")
        val repo = repository()

        expectFailure<IOException> { repo.catalog(ContentType.LIVE) }

        assertNull(repo.peekCategories(ContentType.LIVE))
        assertNull(repo.fetchedAt(ContentType.LIVE))
        assertFalse(diskFile(ContentType.LIVE).exists())
        // Une fois le réseau revenu, le chargement fonctionne.
        server.failure = null
        assertEquals(listOf("101", "102", "103"), repo.catalog(ContentType.LIVE).map { it.id })
    }

    @Test
    fun `a failure on the second request of a fetch publishes nothing`() = runBlocking<Unit> {
        val repo = repository()
        repo.catalog(ContentType.MOVIE)
        server.setContent(XtreamFixtures.contentB())
        server.beforeResponse = { action ->
            if (action == XtreamFixtures.VOD_STREAMS) throw IOException("coupure en cours de récupération (simulée)")
        }
        clock.advance(60_000)

        expectFailure<IOException> { repo.refresh(ContentType.MOVIE) }

        assertEquals("ni catégories de B ni films de B", listOf("10", "20"), repo.categories(ContentType.MOVIE).map { it.id })
        assertEquals(listOf("201", "202", "203"), repo.catalog(ContentType.MOVIE).map { it.id })
    }

    // ---------------------------------------------------------------- Codes HTTP

    @Test
    fun `http 500 raises an HttpStatusException with the code and keeps the cache`() = runBlocking<Unit> {
        val repo = repository()
        val loaded = repo.catalog(ContentType.LIVE)
        server.statusCode = 500
        clock.advance(60_000)

        val error = expectFailure<HttpStatusException> { repo.refresh(ContentType.LIVE) }

        assertEquals(500, error.code)
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(error))
        assertEquals(loaded, repo.catalog(ContentType.LIVE))
    }

    @Test
    fun `http 401 and 403 are classified as authentication refusals`() = runBlocking<Unit> {
        for (status in listOf(401, 403)) {
            val repo = repository()
            repo.catalog(ContentType.LIVE)
            server.statusCode = status
            clock.advance(60_000)

            val error = expectFailure<HttpStatusException> { repo.refresh(ContentType.LIVE) }

            assertEquals(status, error.code)
            assertEquals("HTTP $status", SyncFailure.AUTH, repo.classifyFailure(error))
            server.statusCode = 200
        }
    }

    @Test
    fun `other http errors are classified as network failures`() = runBlocking<Unit> {
        for (status in listOf(400, 404, 408, 429, 500, 502, 503, 504)) {
            val repo = repository()
            server.statusCode = status
            val error = expectFailure<HttpStatusException> { repo.categories(ContentType.LIVE) }
            assertEquals(status, error.code)
            assertEquals("HTTP $status", SyncFailure.NETWORK, repo.classifyFailure(error))
        }
    }

    @Test
    fun `a first load answered with an http error caches nothing`() = runBlocking<Unit> {
        server.statusCode = 503
        val repo = repository()

        expectFailure<HttpStatusException> { repo.catalog(ContentType.MOVIE) }

        assertNull(repo.peekCategories(ContentType.MOVIE))
        assertFalse(diskFile(ContentType.MOVIE).exists())
    }

    @Test
    fun `classifyFailure recognizes an explicit authentication refusal and treats the rest as network`() {
        val repo = repository()
        assertEquals(SyncFailure.AUTH, repo.classifyFailure(AuthRefusedException()))
        assertEquals(SyncFailure.AUTH, repo.classifyFailure(HttpStatusException(401)))
        assertEquals(SyncFailure.AUTH, repo.classifyFailure(HttpStatusException(403)))
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(HttpStatusException(500)))
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(HttpStatusException(404)))
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(IOException("réseau")))
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(SocketTimeoutException("délai")))
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(IllegalStateException("autre")))
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(RuntimeException()))
    }

    @Test
    fun `a body that is not a JSON list is a network style failure and keeps the cache`() = runBlocking<Unit> {
        val repo = repository()
        val loaded = repo.catalog(ContentType.LIVE)
        server.setContent(XtreamFixtures.contentA() + (XtreamFixtures.LIVE_STREAMS to """{"error":"maintenance"}"""))
        clock.advance(60_000)

        val error = expectFailure<IOException> { repo.refresh(ContentType.LIVE) }

        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(error))
        assertEquals(loaded, repo.catalog(ContentType.LIVE))
    }

    // ---------------------------------------------------------------- Réponses vides

    @Test
    fun `an empty answer never overwrites a non empty memory cache`() = runBlocking<Unit> {
        val repo = repository()
        val loaded = repo.catalog(ContentType.LIVE)
        val diskBefore = diskFile(ContentType.LIVE).readText()
        val version = repo.updates(ContentType.LIVE).value

        server.setEmpty()
        clock.advance(60_000)
        val error = expectFailure<IOException> { repo.refresh(ContentType.LIVE) }

        assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("vide"))
        assertEquals(loaded, repo.catalog(ContentType.LIVE))
        assertEquals(diskBefore, diskFile(ContentType.LIVE).readText())
        assertEquals(version, repo.updates(ContentType.LIVE).value)
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(error))
    }

    @Test
    fun `an empty answer never overwrites a non empty disk cache when memory is empty`() = runBlocking<Unit> {
        repository().catalog(ContentType.LIVE)
        val diskBefore = diskFile(ContentType.LIVE).readText()

        val restarted = repository()
        server.setEmpty()
        clock.advance(60_000)
        expectFailure<IOException> { restarted.refresh(ContentType.LIVE) }

        assertNull("rien n'est publié en mémoire", restarted.peekCategories(ContentType.LIVE))
        assertEquals("le cache disque est intact", diskBefore, diskFile(ContentType.LIVE).readText())

        // Et il reste utilisable hors ligne.
        val offline = repository(using = offlineServer())
        assertEquals(listOf("101", "102", "103"), offline.catalog(ContentType.LIVE).map { it.id })
    }

    @Test
    fun `an answer with categories but no items is also refused when a cache exists`() = runBlocking<Unit> {
        val repo = repository()
        val loaded = repo.catalog(ContentType.MOVIE)
        server.setContent(XtreamFixtures.contentA() + (XtreamFixtures.VOD_STREAMS to "[]"))
        clock.advance(60_000)

        expectFailure<IOException> { repo.refresh(ContentType.MOVIE) }

        assertEquals(loaded, repo.catalog(ContentType.MOVIE))
    }

    @Test
    fun `a first load answered with empty lists is accepted`() = runBlocking<Unit> {
        server.setEmpty()
        val repo = repository()

        assertEquals(emptyList<CatalogItem>(), repo.catalog(ContentType.LIVE))
        assertEquals(emptyList<Category>(), repo.categories(ContentType.LIVE))
        assertEquals(NOW, repo.fetchedAt(ContentType.LIVE))
    }

    @Test
    fun `an empty cache can be refilled by a later refresh and refreshed with empty again`() = runBlocking<Unit> {
        server.setEmpty()
        val repo = repository()
        repo.catalog(ContentType.LIVE)

        // Vide → vide : accepté (aucun cache non vide à protéger).
        clock.advance(60_000)
        repo.refresh(ContentType.LIVE)

        // Vide → contenu : accepté.
        server.setContent(XtreamFixtures.contentA())
        clock.advance(60_000)
        repo.refresh(ContentType.LIVE)
        assertEquals(listOf("101", "102", "103"), repo.catalog(ContentType.LIVE).map { it.id })
    }

    // ---------------------------------------------------------------- clearCache

    @Test
    fun `clearCache empties memory and disk and increments updates`() = runBlocking<Unit> {
        val repo = repository()
        repo.loadEverything()
        val versions = ContentType.entries.associateWith { repo.updates(it).value }
        assertTrue(File(cacheDir, Fixtures.SOURCE_A).isDirectory)

        repo.clearCache()

        for (type in ContentType.entries) {
            assertNull("mémoire vidée : $type", repo.peekCategories(type))
            assertNull(repo.fetchedAt(type))
            assertEquals("notification : $type", versions.getValue(type) + 1, repo.updates(type).value)
        }
        assertFalse("cache disque supprimé", File(cacheDir, Fixtures.SOURCE_A).exists())
    }

    @Test
    fun `after clearCache the next load goes back to the network`() = runBlocking<Unit> {
        val repo = repository()
        repo.catalog(ContentType.LIVE)
        repo.clearCache()
        server.clearRequests()

        assertEquals(listOf("101", "102", "103"), repo.catalog(ContentType.LIVE).map { it.id })
        assertEquals(2, server.requests.size)
    }

    @Test
    fun `clearCache of a section that was never loaded does not notify`() = runBlocking<Unit> {
        val repo = repository()
        repo.catalog(ContentType.LIVE)
        val movieVersion = repo.updates(ContentType.MOVIE).value

        repo.clearCache()

        assertEquals(movieVersion, repo.updates(ContentType.MOVIE).value)
    }

    @Test
    fun `clearCache does not touch the cache of another source`() = runBlocking<Unit> {
        val other = FakeXtreamServer(XtreamFixtures.contentOtherSource())
        repository(sourceId = Fixtures.SOURCE_B, using = other).catalog(ContentType.LIVE)
        val repo = repository(sourceId = Fixtures.SOURCE_A)
        repo.catalog(ContentType.LIVE)

        repo.clearCache()

        assertFalse(File(cacheDir, Fixtures.SOURCE_A).exists())
        assertTrue("source B intacte", diskFile(ContentType.LIVE, Fixtures.SOURCE_B).isFile)
    }

    private companion object {
        const val NOW = FakeClock.DEFAULT_START_MS
    }
}
