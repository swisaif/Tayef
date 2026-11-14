package fr.swisaif.tayef.ui.browse

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.XtreamApi
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.domain.catalog.BrowseFamily
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.refresh.SyncState
import fr.swisaif.tayef.domain.session.SessionStateManager
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.InMemorySnapshotStore
import fr.swisaif.tayef.testutil.ViewModelTracker
import fr.swisaif.tayef.testutil.XtreamFixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Visuels des cartes du carrousel de groupes (ticket #8) de bout en bout : base locale fictive, aucune vraie source. Le visuel
 * vient de la base (aucune fiche détaillée, aucun réseau), couvre aussi les groupes sans liste de catégories, et reste le même
 * après une actualisation de la base.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowseViewModelCoversTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val server = FakeXtreamServer()
    private val store = InMemoryCatalogStore()
    private val clock = FakeClock()
    private val scope = CoroutineScope(SupervisorJob())

    private val viewModels = ViewModelTracker()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        viewModels.closeAll()
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun img(name: String) = "https://example.invalid/$name.png"

    private fun movie(id: String, category: String, added: Long, rating: String, icon: String) =
        """{"stream_id":"$id","name":"Film $id","stream_icon":"$icon","rating":"$rating","container_extension":"mp4","category_id":"$category","added":"${BASE + added}"}"""

    private fun series(id: String, category: String, added: Long, cover: String) =
        """{"series_id":"$id","name":"Série $id","cover":"$cover","rating":"7","category_id":"$category","added":"${BASE + added}","last_modified":"${BASE + added}"}"""

    private fun category(id: String, name: String) = """{"category_id":"$id","category_name":"$name"}"""

    private fun content() = mapOf(
        XtreamFixtures.VOD_CATEGORIES to XtreamFixtures.array(category("10", "AR | Action"), category("11", "AR | Drame"), category("20", "Comédie")),
        XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(
            movie("201", "10", 1_000, "5", img("m201")),
            movie("202", "10", 3_000, "9", img("m202")),
            movie("203", "20", 2_000, "7", img("m203")),
            movie("204", "20", 4_000, "3", ""),
            movie("205", "11", 5_000, "8", img("m205")),
        ),
        XtreamFixtures.SERIES_CATEGORIES to XtreamFixtures.array(category("40", "NETFLIX | EN"), category("41", "FR | Séries")),
        XtreamFixtures.SERIES to XtreamFixtures.array(
            series("301", "40", 2_000, img("s301")), series("302", "41", 3_000, "pas une adresse"), series("303", "40", 4_000, img("s303")),
        ),
        XtreamFixtures.LIVE_CATEGORIES to XtreamFixtures.array(category("1", "TUNISIE | Nationales")),
        XtreamFixtures.LIVE_STREAMS to XtreamFixtures.array("""{"num":1,"name":"TN1","stream_id":101,"stream_icon":"","category_id":"1"}"""),
    )

    private fun repository(): XtreamRepository {
        val repository = XtreamRepository(XtreamApi(server.client, json), json, store, clock)
        repository.restore(Fixtures.credentials())
        return repository
    }

    private suspend fun synced(): XtreamRepository {
        server.setContent(content())
        val repo = repository()
        ContentType.entries.forEach { repo.refresh(it) }
        server.clearRequests()
        return repo
    }

    private fun viewModel(repository: XtreamRepository, family: BrowseFamily, type: ContentType) = viewModels.track(BrowseViewModel(
        repository = repository,
        sessionState = SessionStateManager(InMemorySnapshotStore(), clock, scope),
        favoriteItems = MutableStateFlow(emptyList()),
        recentIds = flowOf(emptyList()),
        syncState = MutableStateFlow(SyncState()),
        retrySection = { },
        family = family,
        initialType = type,
        initialGroupKey = null,
    ))

    /**
     * Les groupes se calculent hors du thread principal (`Dispatchers.Default`) et les visuels sont publiés **après** eux :
     * on attend leur publication (délai maximal) au lieu de lire `value` juste après la construction.
     */
    private suspend fun BrowseViewModel.awaitCovers(): Map<GroupId, String> =
        withTimeout(WAIT_MS) { groupCovers.first { it.isNotEmpty() } }

    @Test
    fun `every film group gets a visual from the local base, groups without a category list included`() = runBlocking<Unit> {
        val vm = viewModel(synced(), BrowseFamily.MOVIES, ContentType.MOVIE)

        val covers = vm.awaitCovers()
        assertEquals("Derniers films : le plus récent illustré (204 n'a pas d'image)", img("m205"), covers[GroupId.MOVIES_LATEST])
        assertEquals("Films arabes : la meilleure note de ses catégories, image distincte de la voisine", img("m202"), covers[GroupId.ARABIC_MOVIES])
        assertEquals("Les mieux notés : la meilleure note encore libre", img("m203"), covers[GroupId.MOVIES_TOP_RATED])
        assertEquals("Autres catégories (tout sauf…) : un visuel de ses propres films", img("m203"), covers[GroupId.OTHER_MOVIES])
    }

    @Test
    fun `an item without a usable address never becomes a visual`() = runBlocking<Unit> {
        val vm = viewModel(synced(), BrowseFamily.SERIES, ContentType.SERIES)

        val covers = vm.awaitCovers()
        assertEquals("Dernières séries : la plus récente (303), l'adresse invalide de 302 est ignorée", img("s303"), covers[GroupId.SERIES])
        assertTrue("seules des adresses de la base", covers.values.all { it.startsWith("https://example.invalid/") })
        assertNull("aucun visuel inventé pour un groupe d'une autre section", covers[GroupId.MOVIES_LATEST])
    }

    @Test
    fun `choosing visuals reads the local base only, never the network nor a detail sheet`() = runBlocking<Unit> {
        val vm = viewModel(synced(), BrowseFamily.MOVIES, ContentType.MOVIE)

        assertTrue("des visuels sont bien choisis", vm.awaitCovers().isNotEmpty())
        assertTrue(
            "aucune fiche détaillée pour choisir une image : ${server.requests}",
            server.requests.none { it.contains("get_vod_info") || it.contains("get_series_info") },
        )
    }

    @Test
    fun `visuals stay the same when the catalog is refreshed`() = runBlocking<Unit> {
        val repo = synced()
        val vm = viewModel(repo, BrowseFamily.SERIES, ContentType.SERIES)
        assertEquals(img("s303"), vm.awaitCovers()[GroupId.SERIES])

        server.setContent(content() + mapOf(XtreamFixtures.SERIES to XtreamFixtures.array(series("399", "40", 9_000, img("nouveau")), series("303", "40", 4_000, img("s303")))))
        // Horloge figée : sans elle, la première actualisation compterait comme « déjà faite à cet instant » et celle-ci serait ignorée.
        clock.advance(1_000)
        repo.refresh(ContentType.SERIES)
        // La base a changé (deux séries au lieu de trois) : les groupes sont recalculés, pas le visuel déjà choisi.
        withTimeout(WAIT_MS) { vm.state.first { state -> state.shortcuts.firstOrNull { it.id == GroupId.SERIES }?.spec?.itemCount == 2 } }
        delay(SETTLE_MS)

        assertEquals("le visuel déjà choisi ne bouge pas après une actualisation", img("s303"), vm.groupCovers.value[GroupId.SERIES])
    }

    private companion object {
        const val BASE = 1_700_000_000L
        const val WAIT_MS = 15_000L
        const val SETTLE_MS = 400L
    }
}







