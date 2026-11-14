package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressRepository
import fr.swisaif.tayef.domain.refresh.CatalogSync
import fr.swisaif.tayef.domain.refresh.RefreshPolicy
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.testutil.DataStoreFixture
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.XtreamFixtures
import fr.swisaif.tayef.testutil.awaitCondition
import fr.swisaif.tayef.testutil.expectFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * Séparation des données (D17, D14) : deux sources ne mélangent jamais leurs caches, le cache disque ne contient aucun
 * secret, une actualisation (réussie ou non) ne touche jamais la progression, et la chaîne CatalogSync → dépôt classe
 * correctement les échecs. Serveur factice, DataStore temporaire, aucun réseau réel.
 */
class XtreamRepositoryIsolationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock(NOW)
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private lateinit var cacheDir: File
    private lateinit var progressStore: DataStoreFixture
    private val scopes = mutableListOf<CoroutineScope>()

    @Before
    fun setUp() {
        cacheDir = File(tmp.root, "catalog-cache")
        progressStore = DataStoreFixture(tmp.root, "progress")
    }

    @After
    fun tearDown() = runBlocking {
        scopes.forEach { it.cancel() }
        progressStore.close()
    }

    private fun repository(
        sourceId: String,
        server: FakeXtreamServer,
        clockToUse: Clock = clock,
    ): XtreamRepository {
        val repository = XtreamRepository(XtreamApi(server.client, json), json, CatalogDiskCache(cacheDir, json), clockToUse)
        repository.restore(Fixtures.credentials(sourceId))
        return repository
    }

    private fun offline(): FakeXtreamServer = FakeXtreamServer().also { it.failure = IOException("réseau interdit") }

    private fun diskFile(type: ContentType, sourceId: String) = File(cacheDir, "$sourceId/${type.name.lowercase()}.json")

    private suspend fun XtreamRepository.loadEverything() {
        catalog(ContentType.LIVE)
        catalog(ContentType.MOVIE)
        catalog(ContentType.SERIES)
    }

    // ---------------------------------------------------------------- Deux sources

    @Test
    fun `two sources have separate disk caches`() = runBlocking<Unit> {
        val serverA = FakeXtreamServer(XtreamFixtures.contentA())
        val serverB = FakeXtreamServer(XtreamFixtures.contentOtherSource())
        val repoA = repository(Fixtures.SOURCE_A, serverA)
        val repoB = repository(Fixtures.SOURCE_B, serverB)
        repoA.loadEverything()
        repoB.loadEverything()

        for (type in ContentType.entries) {
            assertTrue(diskFile(type, Fixtures.SOURCE_A).isFile)
            assertTrue(diskFile(type, Fixtures.SOURCE_B).isFile)
            assertNotEquals(diskFile(type, Fixtures.SOURCE_A).readText(), diskFile(type, Fixtures.SOURCE_B).readText())
        }

        // « Redémarrage » hors ligne : chaque source relit SON cache, jamais celui de l'autre.
        val restartedA = repository(Fixtures.SOURCE_A, offline())
        val restartedB = repository(Fixtures.SOURCE_B, offline())
        assertEquals(listOf("101", "102", "103"), restartedA.catalog(ContentType.LIVE).map { it.id })
        assertEquals(listOf("9001"), restartedB.catalog(ContentType.LIVE).map { it.id })
        assertEquals(listOf("201", "202", "203"), restartedA.catalog(ContentType.MOVIE).map { it.id })
        assertEquals(listOf("9101"), restartedB.catalog(ContentType.MOVIE).map { it.id })
    }

    @Test
    fun `a refresh of one source never writes into the cache of the other`() = runBlocking<Unit> {
        val serverB = FakeXtreamServer(XtreamFixtures.contentOtherSource())
        repository(Fixtures.SOURCE_B, serverB).loadEverything()
        val cacheOfB = ContentType.entries.associateWith { diskFile(it, Fixtures.SOURCE_B).readText() }

        val serverA = FakeXtreamServer(XtreamFixtures.contentA())
        val repoA = repository(Fixtures.SOURCE_A, serverA)
        repoA.loadEverything()
        serverA.setContent(XtreamFixtures.contentB())
        clock.advance(60_000)
        for (type in ContentType.entries) repoA.refresh(type)

        for (type in ContentType.entries) assertEquals(cacheOfB.getValue(type), diskFile(type, Fixtures.SOURCE_B).readText())
    }

    // ---------------------------------------------------------------- Aucun secret

    @Test
    fun `the disk cache contains no credential, no server name and no secret in its paths`() = runBlocking<Unit> {
        val server = FakeXtreamServer()
        repository(Fixtures.SOURCE_A, server).loadEverything()

        // Contrôle : les identifiants fictifs étaient bien envoyés au serveur (une fuite serait donc détectable).
        assertTrue(server.urls.all { it.contains(Fixtures.USERNAME) && it.contains(Fixtures.PASSWORD) })

        val files = cacheDir.walkTopDown().filter { it.isFile }.toList()
        assertEquals("un fichier par section", 3, files.size)
        for (file in files) {
            val text = file.readText()
            for (secret in listOf(Fixtures.USERNAME, Fixtures.PASSWORD, "example.invalid")) {
                assertFalse("${file.name} ne doit pas contenir « $secret »", text.contains(secret, ignoreCase = true))
            }
            val relativePath = file.relativeTo(cacheDir).path
            for (secret in listOf(Fixtures.USERNAME, Fixtures.PASSWORD, "example.invalid")) {
                assertFalse("chemin $relativePath", relativePath.contains(secret, ignoreCase = true))
            }
        }
    }

    @Test
    fun `the cache is organized by internal source id only`() = runBlocking<Unit> {
        repository(Fixtures.SOURCE_A, FakeXtreamServer()).loadEverything()
        assertEquals(listOf(Fixtures.SOURCE_A), cacheDir.listFiles()!!.map { it.name })
        assertEquals(
            setOf("live.json", "movie.json", "series.json"),
            File(cacheDir, Fixtures.SOURCE_A).listFiles()!!.map { it.name }.toSet(),
        )
    }

    // ---------------------------------------------------------------- La progression n'est jamais touchée

    private val progressA1 = Fixtures.progressRecord(contentId = "201", positionMs = 1_234_000, updatedAt = 10)
    private val progressA2 = Fixtures.episodeRecord("301-1", season = 1, episode = 1, positionMs = 600_000, updatedAt = 20)
    private val progressA3 = Fixtures.progressRecord(contentId = "202", positionMs = 3_000_000, completed = true, updatedAt = 30)
    private val progressB1 = Fixtures.progressRecord(contentId = "201", sourceId = Fixtures.SOURCE_B, positionMs = 99_000, updatedAt = 40)

    private suspend fun snapshotOfProgress(progress: DataStoreProgressRepository): Pair<Map<ProgressKey, ProgressRecord>, Map<ProgressKey, ProgressRecord>> =
        progress.observe(Fixtures.SOURCE_A).first() to progress.observe(Fixtures.SOURCE_B).first()

    private suspend fun seededProgress(): DataStoreProgressRepository {
        val progress = DataStoreProgressRepository(progressStore.store, json)
        progress.upsertAll(listOf(progressA1, progressA2, progressA3, progressB1))
        return progress
    }

    @Test
    fun `failing refreshes never touch the progress`() = runBlocking<Unit> {
        val progress = seededProgress()
        val before = snapshotOfProgress(progress)
        assertEquals("contrôle : 3 + 1 enregistrements", 3 to 1, before.first.size to before.second.size)

        val server = FakeXtreamServer()
        val repo = repository(Fixtures.SOURCE_A, server)
        repo.loadEverything()

        // Échec réseau, HTTP 500, refus d'authentification 401, réponse vide : la progression reste identique.
        val failures = listOf<() -> Unit>(
            { server.failure = IOException("réseau coupé (simulé)") },
            { server.failure = null; server.statusCode = 500 },
            { server.statusCode = 401 },
            { server.statusCode = 200; server.setEmpty() },
        )
        for (arrange in failures) {
            arrange()
            clock.advance(60_000)
            for (type in ContentType.entries) expectFailure<IOException> { repo.refresh(type) }
            assertEquals(before, snapshotOfProgress(progress))
        }
    }

    @Test
    fun `a successful refresh and clearCache never touch the progress either`() = runBlocking<Unit> {
        val progress = seededProgress()
        val before = snapshotOfProgress(progress)

        val server = FakeXtreamServer()
        val repo = repository(Fixtures.SOURCE_A, server)
        repo.loadEverything()
        server.setContent(XtreamFixtures.contentB())
        clock.advance(60_000)
        for (type in ContentType.entries) repo.refresh(type)
        assertEquals(before, snapshotOfProgress(progress))

        repo.clearCache()
        assertEquals(before, snapshotOfProgress(progress))
    }

    @Test
    fun `progress survives a refresh that removed the content from the catalog`() = runBlocking<Unit> {
        val progress = seededProgress()
        val server = FakeXtreamServer()
        val repo = repository(Fixtures.SOURCE_A, server)
        repo.loadEverything()

        server.setContent(XtreamFixtures.contentB()) // le film « 202 » n'existe plus dans le catalogue
        clock.advance(60_000)
        repo.refresh(ContentType.MOVIE)

        assertNull(repo.findItem(ContentType.MOVIE, "202"))
        assertEquals("la progression d'un contenu disparu est conservée", progressA3, progress.get(progressA3.key))
    }

    @Test
    fun `the repository holds no reference to favorites, progress or settings storage`() {
        // Les favoris vivent dans SessionStore, qui exige un Context Android : impossible à instancier en test JVM sans
        // modifier le code de production. Garde-fou structurel à la place : XtreamRepository n'a AUCUN accès à ces
        // magasins (ni champ, ni paramètre de constructeur), donc une actualisation ne peut pas les modifier.
        val forbidden = setOf(
            SessionStore::class.java, ProgressRepository::class.java, DataStoreProgressRepository::class.java,
            AppSettings::class.java, DataStore::class.java,
        )
        val held = XtreamRepository::class.java.declaredFields.map { it.type } +
            XtreamRepository::class.java.declaredConstructors.flatMap { it.parameterTypes.toList() }
        for (type in held) {
            assertTrue("XtreamRepository ne doit pas détenir $type", forbidden.none { it.isAssignableFrom(type) })
        }
    }

    // ---------------------------------------------------------------- CatalogSync + dépôt

    private fun realSync(repo: XtreamRepository): CatalogSync {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        return CatalogSync(scope, repo, clock, RefreshPolicy(), repo::classifyFailure)
    }

    private suspend fun CatalogSync.awaitIdle() =
        awaitCondition("fin de l'actualisation") { !state.value.inProgress }

    @Test
    fun `a successful sync refreshes every section and records no failure`() = runBlocking<Unit> {
        val server = FakeXtreamServer()
        val repo = repository(Fixtures.SOURCE_A, server)
        val sync = realSync(repo)

        sync.request(RefreshReason.COLD_START)
        sync.awaitIdle()

        assertNull(sync.state.value.failure)
        assertNotNull(sync.state.value.lastSuccessAtMs)
        for (type in ContentType.entries) assertNotNull("section $type actualisée", repo.fetchedAt(type))
        assertEquals(6, server.requests.size)
    }

    @Test
    fun `an http 401 is reported as AUTH and every section is tried exactly once`() = runBlocking<Unit> {
        val server = FakeXtreamServer()
        server.statusCode = 401
        val sync = realSync(repository(Fixtures.SOURCE_A, server))

        sync.request(RefreshReason.COLD_START)
        sync.awaitIdle()

        assertEquals(SyncFailure.AUTH, sync.state.value.failure)
        assertEquals("une seule tentative par section", 3, server.requests.size)
        assertNull(sync.state.value.lastSuccessAtMs)
    }

    @Test
    fun `an http 403 is reported as AUTH`() = runBlocking<Unit> {
        val server = FakeXtreamServer()
        server.statusCode = 403
        val sync = realSync(repository(Fixtures.SOURCE_A, server))

        sync.request(RefreshReason.COLD_START)
        sync.awaitIdle()

        assertEquals(SyncFailure.AUTH, sync.state.value.failure)
    }

    @Test
    fun `an http 500 and a network failure are reported as NETWORK with the cache kept`() = runBlocking<Unit> {
        val server = FakeXtreamServer()
        val repo = repository(Fixtures.SOURCE_A, server)
        repo.loadEverything()
        val movies = repo.catalog(ContentType.MOVIE)
        val sync = realSync(repo)

        clock.advance(60_000)
        server.statusCode = 500
        sync.request(RefreshReason.USER_RETRY)
        sync.awaitIdle()
        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)

        server.statusCode = 200
        server.failure = IOException("réseau coupé (simulé)")
        clock.advance(60_000)
        sync.request(RefreshReason.USER_RETRY)
        sync.awaitIdle()
        assertEquals(SyncFailure.NETWORK, sync.state.value.failure)

        assertEquals("le cache reste affichable", movies, repo.catalog(ContentType.MOVIE))
    }

    @Test
    fun `a later successful retry clears the failure`() = runBlocking<Unit> {
        val server = FakeXtreamServer()
        server.statusCode = 401
        val sync = realSync(repository(Fixtures.SOURCE_A, server))
        sync.request(RefreshReason.COLD_START)
        sync.awaitIdle()
        assertEquals(SyncFailure.AUTH, sync.state.value.failure)

        server.statusCode = 200
        clock.advance(5_000)
        sync.request(RefreshReason.USER_RETRY)
        sync.awaitIdle()

        assertNull(sync.state.value.failure)
        assertEquals(NOW + 5_000, sync.state.value.lastSuccessAtMs)
    }

    private companion object {
        const val NOW = FakeClock.DEFAULT_START_MS
    }
}
