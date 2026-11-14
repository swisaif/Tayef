package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.XtreamFixtures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Corrections issues de la revue indépendante, sans réseau réel : suppression de la source pendant une actualisation,
 * date de dernière actualisation lue sur disque, fiches invalidées par une actualisation, refus d'authentification
 * détecté sur une réponse inattendue.
 */
class XtreamRepositoryReviewTest {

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

    private fun repository(sourceId: String = Fixtures.SOURCE_A, using: FakeXtreamServer = server): XtreamRepository {
        val repository = XtreamRepository(XtreamApi(using.client, json), json, CatalogDiskCache(cacheDir, json), clock)
        repository.restore(Fixtures.credentials(sourceId))
        return repository
    }

    private fun diskFile(type: ContentType, sourceId: String = Fixtures.SOURCE_A) =
        File(cacheDir, "$sourceId/${type.name.lowercase()}.json")

    // ---------------------------------------------------------------- Suppression pendant une actualisation

    @Test
    fun `a refresh in flight while the source is deleted writes nothing to disk`() = runBlocking<Unit> {
        val repo = repository()
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.beforeResponse = { action ->
            if (action == XtreamFixtures.LIVE_STREAMS) {
                reached.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }

        val refresh = async(Dispatchers.Default) { runCatching { repo.refresh(ContentType.LIVE) } }
        assertTrue("la récupération a démarré", reached.await(10, TimeUnit.SECONDS))

        repo.logout()
        repo.purgeDiskCache()
        release.countDown()

        val outcome = refresh.await()
        assertTrue("actualisation annulée : ${outcome.exceptionOrNull()}", outcome.exceptionOrNull() is CancellationException)
        assertFalse("aucun cache ressuscité", diskFile(ContentType.LIVE).exists())
        assertTrue("dossier vide", cacheDir.listFiles().isNullOrEmpty())
        assertNull("plus de source", repo.credentials)
    }

    @Test
    fun `purging the disk cache removes the caches of every source`() = runBlocking<Unit> {
        repository(Fixtures.SOURCE_A).catalog(ContentType.LIVE)
        val other = FakeXtreamServer(XtreamFixtures.contentOtherSource())
        repository(Fixtures.SOURCE_B, other).catalog(ContentType.LIVE)
        assertTrue(diskFile(ContentType.LIVE, Fixtures.SOURCE_A).isFile)
        assertTrue(diskFile(ContentType.LIVE, Fixtures.SOURCE_B).isFile)

        repository(Fixtures.SOURCE_A).purgeDiskCache()

        assertTrue(cacheDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun `clearing the cache removes only the current source from disk`() = runBlocking<Unit> {
        val repoA = repository(Fixtures.SOURCE_A)
        repoA.catalog(ContentType.LIVE)
        repository(Fixtures.SOURCE_B, FakeXtreamServer(XtreamFixtures.contentOtherSource())).catalog(ContentType.LIVE)

        repoA.clearCache()

        assertFalse(diskFile(ContentType.LIVE, Fixtures.SOURCE_A).exists())
        assertTrue(diskFile(ContentType.LIVE, Fixtures.SOURCE_B).isFile)
    }

    // ---------------------------------------------------------------- Dernière actualisation

    @Test
    fun `without a source or a cache there is no last refresh`() = runBlocking<Unit> {
        assertNull(XtreamRepository(XtreamApi(server.client, json), json, CatalogDiskCache(cacheDir, json), clock).lastRefreshMs())
        assertNull(repository().lastRefreshMs())
    }

    @Test
    fun `the last refresh is read from the disk cache after a restart`() = runBlocking<Unit> {
        repository().catalog(ContentType.LIVE)
        assertTrue(diskFile(ContentType.LIVE).setLastModified(NOW + 120_000))

        val restarted = repository() // mémoire vide, même cache disque
        assertEquals(NOW + 120_000, restarted.lastRefreshMs())
    }

    @Test
    fun `the last refresh is the most recent of the cached sections`() = runBlocking<Unit> {
        val repo = repository()
        repo.catalog(ContentType.LIVE)
        repo.catalog(ContentType.MOVIE)
        assertTrue(diskFile(ContentType.LIVE).setLastModified(NOW + 10_000))
        assertTrue(diskFile(ContentType.MOVIE).setLastModified(NOW + 90_000))

        assertEquals(NOW + 90_000, repository().lastRefreshMs())
    }

    @Test
    fun `the last refresh uses the memory snapshot when it is more recent than the files`() = runBlocking<Unit> {
        val repo = repository()
        repo.catalog(ContentType.LIVE)
        assertTrue(diskFile(ContentType.LIVE).setLastModified(NOW - 3_600_000))

        assertEquals(NOW, repo.lastRefreshMs())
    }

    // ---------------------------------------------------------------- Fiches invalidées

    private fun withDetails() = server.setContent(
        XtreamFixtures.contentA() + mapOf(
            "get_vod_info" to """{"info":{"duration":"01:30:00"},"movie_data":{"name":"Film A","container_extension":"mkv"}}""",
            "get_series_info" to """{"info":{},"episodes":{}}""",
        ),
    )

    @Test
    fun `a movie sheet is cached until the movie catalog is refreshed`() = runBlocking<Unit> {
        withDetails()
        val repo = repository()

        repo.movieDetail("201")
        repo.movieDetail("201")
        assertEquals("fiche en cache", 1, server.requestCount("get_vod_info"))

        repo.refresh(ContentType.MOVIE)
        repo.movieDetail("201")
        assertEquals("fiche relue après l'actualisation des films", 2, server.requestCount("get_vod_info"))
    }

    @Test
    fun `a series sheet is read again after the series catalog is refreshed so new episodes show up`() = runBlocking<Unit> {
        withDetails()
        val repo = repository()

        repo.seriesDetail("301")
        repo.seriesDetail("301")
        assertEquals(1, server.requestCount("get_series_info"))

        repo.refresh(ContentType.SERIES)
        repo.seriesDetail("301")
        assertEquals(2, server.requestCount("get_series_info"))
    }

    @Test
    fun `refreshing live channels leaves the movie sheets in cache`() = runBlocking<Unit> {
        withDetails()
        val repo = repository()
        repo.movieDetail("201")

        repo.refresh(ContentType.LIVE)
        repo.movieDetail("201")

        assertEquals(1, server.requestCount("get_vod_info"))
    }

    @Test
    fun `a failed refresh keeps the sheets in cache`() = runBlocking<Unit> {
        withDetails()
        val repo = repository()
        repo.movieDetail("201")

        server.failure = IOException("réseau coupé")
        runCatching { repo.refresh(ContentType.MOVIE) }
        server.failure = null
        repo.movieDetail("201")

        assertEquals(1, server.requestCount("get_vod_info"))
    }

    // ---------------------------------------------------------------- Refus d'authentification

    private val authRefusedBody = """{"user_info":{"auth":0}}"""

    @Test
    fun `an unexpected body confirmed by a refused account is an authentication failure`() = runBlocking<Unit> {
        server.setContent(
            XtreamFixtures.contentA() + mapOf(
                XtreamFixtures.LIVE_CATEGORIES to authRefusedBody,
                "" to authRefusedBody,
            ),
        )
        val repo = repository()

        val error = runCatching { repo.refresh(ContentType.LIVE) }.exceptionOrNull()

        assertTrue("échec attendu : $error", error is AuthRefusedException)
        assertEquals(SyncFailure.AUTH, repo.classifyFailure(error!!))
        assertFalse("rien n'est écrit pour un refus", diskFile(ContentType.LIVE).exists())
    }

    @Test
    fun `an unexpected body from an accepted account stays a network failure`() = runBlocking<Unit> {
        server.setContent(
            XtreamFixtures.contentA() + mapOf(
                XtreamFixtures.LIVE_CATEGORIES to """{"message":"maintenance"}""",
                "" to """{"user_info":{"auth":1,"status":"Active"}}""",
            ),
        )
        val repo = repository()

        val error = runCatching { repo.refresh(ContentType.LIVE) }.exceptionOrNull()

        assertNotNull(error)
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(error!!))
    }

    @Test
    fun `a network failure is never confused with an authentication refusal`() = runBlocking<Unit> {
        server.failure = IOException("réseau coupé")
        val repo = repository()

        val error = runCatching { repo.refresh(ContentType.LIVE) }.exceptionOrNull()

        assertNotNull(error)
        assertEquals(SyncFailure.NETWORK, repo.classifyFailure(error!!))
    }

    @Test
    fun `an http error status is not probed again`() = runBlocking<Unit> {
        server.statusCode = 500
        val repo = repository()

        runCatching { repo.refresh(ContentType.LIVE) }

        assertEquals("aucune lecture du compte pour un statut HTTP", 0, server.requestCount(""))
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
