package fr.swisaif.tayef.ui.browse

import androidx.paging.testing.asSnapshot
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.XtreamApi
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.domain.catalog.BrowseFamily
import fr.swisaif.tayef.domain.catalog.BrowseSelection
import fr.swisaif.tayef.domain.catalog.FilterDimension
import fr.swisaif.tayef.domain.catalog.FilterKey
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.catalog.Subset
import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.domain.refresh.SyncState
import fr.swisaif.tayef.domain.session.SessionStateManager
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.InMemorySnapshotStore
import fr.swisaif.tayef.testutil.TimeoutDiagnostics
import fr.swisaif.tayef.testutil.ViewModelTracker
import fr.swisaif.tayef.testutil.XtreamFixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Écran de catalogue par grands groupes : groupes calculés depuis les catégories, présélection par tuile, filtres combinés,
 * favoris, **aucune requête réseau** pour un changement de groupe ou de filtre, retour d'erreur par section. Serveur et
 * base fictifs, aucune vraie source.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowseViewModelTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val server = FakeXtreamServer()
    private val store = InMemoryCatalogStore()
    private val clock = FakeClock()
    private val scope = CoroutineScope(SupervisorJob())
    private val retried = mutableListOf<ContentType>()

    private companion object {
        /** Secondes Unix plausibles : une date d'ajout trop ancienne serait rejetée comme invalide. */
        const val BASE = 1_700_000_000L

        /** Constructions successives du test de course (#149) et attente de chacune. */
        const val RACE_ROUNDS = 400
        const val RACE_WAIT_MS = 1_500L
    }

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

    private fun movie(id: String, name: String, category: String, added: Long) =
        """{"stream_id":"$id","name":"$name","stream_icon":"","rating":"7","container_extension":"mp4","category_id":"$category","added":"${BASE + added}"}"""

    private fun series(id: String, name: String, category: String, added: Long) =
        """{"series_id":"$id","name":"$name","cover":"","rating":"7","category_id":"$category","added":"${BASE + added}","last_modified":"${BASE + added}"}"""

    private fun live(id: String, name: String, category: String, num: Int, archiveDays: Int? = null): String {
        val archive = archiveDays?.let { ""","tv_archive":1,"tv_archive_duration":"$it"""" }.orEmpty()
        return """{"num":$num,"name":"$name","stream_id":$id,"stream_icon":"","category_id":"$category"$archive}"""
    }

    private fun category(id: String, name: String) = """{"category_id":"$id","category_name":"$name"}"""

    private fun content() = mapOf(
        XtreamFixtures.VOD_CATEGORIES to XtreamFixtures.array(category("10", "AR | Action"), category("20", "Comédie"), category("30", "Drame")),
        XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(
            movie("201", "Film arabe ancien", "10", 1_000), movie("202", "Film arabe récent", "10", 3_000),
            movie("203", "Comédie un", "20", 2_000), movie("204", "Drame un", "30", 4_000), movie("205", "Sans catégorie", "999", 5_000),
        ),
        XtreamFixtures.SERIES_CATEGORIES to XtreamFixtures.array(category("40", "NETFLIX | EN"), category("41", "FR | Séries")),
        XtreamFixtures.SERIES to XtreamFixtures.array(
            series("301", "Série netflix", "40", 2_000), series("302", "Série française", "41", 3_000), series("303", "Série netflix 2", "40", 4_000),
        ),
        XtreamFixtures.LIVE_CATEGORIES to XtreamFixtures.array(category("1", "TUNISIE | Nationales"), category("2", "BEIN SPORTS"), category("3", "Radio")),
        XtreamFixtures.LIVE_STREAMS to XtreamFixtures.array(
            live("101", "TN1", "1", 1), live("102", "TN1 HD", "1", 2), live("103", "TN2", "1", 3),
            live("104", "BEIN 1", "2", 4), live("105", "Radio un", "3", 5),
        ),
    )

    private fun repository(): XtreamRepository {
        val repository = XtreamRepository(XtreamApi(server.client, json), json, store, clock)
        repository.restore(Fixtures.credentials())
        return repository
    }

    private suspend fun synced(content: Map<String, String> = content()): XtreamRepository {
        server.setContent(content)
        val repo = repository()
        ContentType.entries.forEach { repo.refresh(it) }
        server.clearRequests()
        return repo
    }

    /**
     * Le ViewModel calcule ses groupes hors du thread principal : on attend la fin du chargement avant de lire son état
     * (sinon course entre le test et le calcul). Le délai ne sert qu'à échouer : il n'a jamais besoin d'être allongé
     * (ticket #149 : un dépassement venait d'un chargement jamais terminé, pas d'une lenteur).
     */
    private suspend fun BrowseViewModel.loaded(waitMs: Long = 10_000): BrowseViewModel = apply {
        try {
            withTimeout(waitMs) { state.first { !it.loading } }
        } catch (e: TimeoutCancellationException) {
            TimeoutDiagnostics.report("BrowseViewModelTest.loaded()")
            throw e
        }
    }

    /** Construit le ViewModel **sans** attendre son chargement. */
    private fun newViewModel(
        repository: XtreamRepository,
        family: BrowseFamily,
        type: ContentType,
        group: String? = null,
        favorites: MutableStateFlow<List<FavoriteItem>> = MutableStateFlow(emptyList()),
        sync: MutableStateFlow<SyncState> = MutableStateFlow(SyncState()),
        sourceOrder: MutableStateFlow<Set<ContentType>> = MutableStateFlow(emptySet()),
        saved: MutableList<Pair<ContentType, Boolean>> = mutableListOf(),
    ) = viewModels.track(BrowseViewModel(
        repository = repository,
        sessionState = SessionStateManager(InMemorySnapshotStore(), clock, scope),
        favoriteItems = favorites,
        recentIds = flowOf(listOf("104")),
        syncState = sync,
        retrySection = { retried += it },
        family = family,
        initialType = type,
        initialGroupKey = group,
        sourceOrderTypes = sourceOrder,
        saveSourceOrder = { t, enabled -> saved += t to enabled },
    ))

    private suspend fun viewModel(
        repository: XtreamRepository,
        family: BrowseFamily,
        type: ContentType,
        group: String? = null,
        favorites: MutableStateFlow<List<FavoriteItem>> = MutableStateFlow(emptyList()),
        sync: MutableStateFlow<SyncState> = MutableStateFlow(SyncState()),
        sourceOrder: MutableStateFlow<Set<ContentType>> = MutableStateFlow(emptySet()),
        saved: MutableList<Pair<ContentType, Boolean>> = mutableListOf(),
    ) = newViewModel(repository, family, type, group, favorites, sync, sourceOrder, saved).loaded()

    /**
     * Ticket #149 : le chargement des groupes finit toujours, même quand sa fin (reprise sur un autre fil que celui du
     * constructeur, comme avec `UnconfinedTestDispatcher`) croise la fin du constructeur. Beaucoup de constructions
     * successives, délai court : un chargement resté « en cours » pour toujours est un échec, pas un délai de 10 s.
     */
    @Test
    fun `the first load always ends, whatever the interleaving with the constructor`() = runBlocking<Unit> {
        val repo = synced()
        val stuck = mutableListOf<Int>()
        repeat(RACE_ROUNDS) { round ->
            val vm = newViewModel(repo, BrowseFamily.MOVIES, ContentType.MOVIE)
            val ended = withTimeoutOrNull(RACE_WAIT_MS) { vm.state.first { !it.loading } } != null
            if (!ended) stuck += round
            if (round % 50 == 49) viewModels.closeAll()
        }
        assertEquals("constructions dont le chargement est resté « en cours » : $stuck", emptyList<Int>(), stuck)
    }

    private suspend fun BrowseViewModel.ids() = items.asSnapshot().map { it.id }

    // ---------------------------------------------------------------- Films et séries

    @Test
    fun `the Films tile preselects latest films and only offers film groups in the exact order`() = runBlocking<Unit> {
        val vm = viewModel(synced(), BrowseFamily.MOVIES, ContentType.MOVIE)

        val state = vm.state.value
        assertEquals(
            "FILMS : groupes de films seulement (#24), ordre du ticket #6 ; tous les films sont notés « 7 »",
            listOf(GroupId.MOVIES_LATEST, GroupId.ARABIC_MOVIES, GroupId.MOVIES_TOP_RATED, GroupId.OTHER_MOVIES),
            state.shortcuts.map { it.id },
        )
        assertEquals(GroupId.MOVIES_LATEST, state.selection.group)
        assertEquals("tous les films, ajouts récents en premier", listOf("205", "204", "202", "203", "201"), vm.ids())
        assertEquals(5, vm.total.value)

        vm.select(GroupId.ARABIC_MOVIES)
        assertEquals("films arabes, ajouts récents en premier", listOf("202", "201"), vm.ids())
        assertEquals(2, vm.total.value)
    }

    @Test
    fun `the source order is offered for films, applied at once, saved for the section and restored`() = runBlocking<Unit> {
        val repo = synced()
        val saved = mutableListOf<Pair<ContentType, Boolean>>()
        val vm = viewModel(repo, BrowseFamily.MOVIES, ContentType.MOVIE, saved = saved)
        val sourceIds = repo.catalogPage(ContentType.MOVIE, null, ItemOrder.SOURCE).map { it.id }

        assertTrue(vm.state.value.orderChoice)
        assertEquals("par défaut : ajouts récents", listOf("205", "204", "202", "203", "201"), vm.ids())

        vm.setSourceOrder(true)
        assertTrue(vm.state.value.sourceOrder)
        assertEquals(sourceIds, vm.ids())
        withTimeout(5_000) { while (saved.isEmpty()) kotlinx.coroutines.delay(10) }
        assertEquals(listOf(ContentType.MOVIE to true), saved)

        vm.select(GroupId.MOVIES_TOP_RATED)
        assertEquals("« Les mieux notés » n'offre pas ce choix", false, vm.state.value.orderChoice)

        val restored = viewModel(repo, BrowseFamily.MOVIES, ContentType.MOVIE, sourceOrder = MutableStateFlow(setOf(ContentType.MOVIE)))
        assertTrue(restored.state.value.sourceOrder)
        assertEquals("choix mémorisé par section", sourceIds, restored.ids())
    }

    @Test
    fun `the Series tile preselects Series and lists every series, recent first`() = runBlocking<Unit> {
        val vm = viewModel(synced(), BrowseFamily.SERIES, ContentType.SERIES)

        assertEquals(GroupId.SERIES, vm.state.value.selection.group)
        assertEquals(listOf("303", "302", "301"), vm.ids())
    }

    @Test
    fun `switching shortcut or filter reads the local base only, never the network`() = runBlocking<Unit> {
        val vm = viewModel(synced(), BrowseFamily.MOVIES, ContentType.MOVIE)
        vm.ids()
        server.clearRequests()

        vm.select(GroupId.OTHER_MOVIES)
        assertEquals("tout le reste, sans catégorie compris", listOf("205", "204", "203"), vm.ids())
        vm.select(GroupId.ARABIC_MOVIES)

        val series = viewModel(synced(), BrowseFamily.SERIES, ContentType.SERIES)
        series.ids()
        server.clearRequests()
        val platform = series.state.value.group!!.optionsOf(FilterDimension.PLATFORM).single { it.key == FilterKey.PLATFORM_NETFLIX }
        series.toggleOption(platform)
        assertEquals(listOf("303", "301"), series.ids())
        series.resetFilters()

        assertTrue("aucun téléchargement pour changer de groupe ou de filtre : ${server.requests}", server.requests.isEmpty())
    }

    @Test
    fun `language and platform filters combine and reset restores the whole group`() = runBlocking<Unit> {
        val vm = viewModel(synced(), BrowseFamily.SERIES, ContentType.SERIES)
        val group = vm.state.value.group!!
        val english = group.optionsOf(FilterDimension.LANGUAGE).single { it.key == FilterKey.LANG_ENGLISH }
        val french = group.optionsOf(FilterDimension.LANGUAGE).single { it.key == FilterKey.LANG_FRENCH }
        val netflix = group.optionsOf(FilterDimension.PLATFORM).single { it.key == FilterKey.PLATFORM_NETFLIX }

        vm.toggleOption(english)
        vm.toggleOption(netflix)
        assertEquals(listOf("303", "301"), vm.ids())
        assertEquals(2, vm.state.value.selection.activeCount)

        vm.toggleOption(french)
        assertEquals("français remplace anglais ; plus aucune série ne cumule français et Netflix", emptyList<String>(), vm.ids())

        vm.resetFilters()
        assertEquals(listOf("303", "302", "301"), vm.ids())
        assertEquals(0, vm.state.value.selection.activeCount)
    }

    @Test
    fun `favorites only keeps the favorites of the current group, and favorites updates re-query`() = runBlocking<Unit> {
        val favorites = MutableStateFlow<List<FavoriteItem>>(emptyList())
        val vm = viewModel(synced(), BrowseFamily.SERIES, ContentType.SERIES, favorites = favorites)
        vm.toggleSubset(Subset.FAVORITES)
        assertTrue("aucun favori : aucun résultat, pas tout le catalogue", vm.ids().isEmpty())

        favorites.value = listOf(
            FavoriteItem(ContentType.SERIES, "302", "Série française", sourceId = Fixtures.SOURCE_A),
            FavoriteItem(ContentType.MOVIE, "201", "Film", sourceId = Fixtures.SOURCE_A),
            FavoriteItem(ContentType.SERIES, "301", "Autre source", sourceId = "autre"),
        )
        assertEquals("seulement les favoris de la source et du type du groupe", listOf("302"), vm.ids())

        vm.toggleSubset(Subset.FAVORITES)
        assertEquals(3, vm.ids().size)
    }

    @Test
    fun `without Arabic categories the Films tile lands on latest films`() = runBlocking<Unit> {
        server.setContent(
            content() + mapOf(
                XtreamFixtures.VOD_CATEGORIES to XtreamFixtures.array(category("20", "Comédie"), category("30", "Drame")),
                XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(movie("203", "Comédie un", "20", 2_000), movie("204", "Drame un", "30", 4_000)),
            ),
        )
        val repo = repository()
        ContentType.entries.forEach { repo.refresh(it) }
        val vm = viewModel(repo, BrowseFamily.MOVIES, ContentType.MOVIE)

        assertEquals(listOf(GroupId.MOVIES_LATEST, GroupId.MOVIES_TOP_RATED), vm.state.value.shortcuts.map { it.id })
        assertEquals(GroupId.MOVIES_LATEST, vm.state.value.selection.group)
        assertEquals(listOf("204", "203"), vm.ids())
    }

    // ------------------------------------------------------------------- Direct

    @Test
    fun `live opens the first group with tunisian channels first, variants collapsed and recents as a subset`() = runBlocking<Unit> {
        val repo = synced()
        val vm = viewModel(repo, BrowseFamily.LIVE, ContentType.LIVE)

        assertEquals(
            listOf(GroupId.LIVE_MAGHREB, GroupId.LIVE_BEIN, GroupId.LIVE_ALL),
            vm.state.value.shortcuts.map { it.id },
        )
        assertEquals(GroupId.LIVE_MAGHREB, vm.state.value.selection.group)
        // « TN1 HD » est une variante de « TN1 » : une seule entrée, la seconde reste accessible.
        assertEquals(listOf("101", "103"), vm.ids())
        assertEquals(listOf("101", "102"), repo.channelVariants("101").map { it.id })

        vm.select(GroupId.LIVE_ALL)
        assertEquals("toutes les chaînes, non classées comprises", listOf("101", "103", "104", "105"), vm.ids())

        vm.toggleSubset(Subset.RECENT)
        assertEquals(listOf("104"), vm.ids())
    }

    @Test
    fun `the replay group follows the maghreb and keeps only the channels announcing an archive, by server category`() = runBlocking<Unit> {
        // Le rattrapage est annoncé par la variante « TN1 HD » et non par « TN1 » : « Replay » montre chaque chaîne qui l'annonce.
        val withArchive = content() + (
            XtreamFixtures.LIVE_STREAMS to XtreamFixtures.array(
                live("101", "TN1", "1", 1), live("102", "TN1 HD", "1", 2, archiveDays = 7), live("103", "TN2", "1", 3, archiveDays = 3),
                live("104", "BEIN 1", "2", 4, archiveDays = 7), live("105", "Radio un", "3", 5),
            )
        )
        val vm = viewModel(synced(withArchive), BrowseFamily.LIVE, ContentType.LIVE)

        assertEquals(
            listOf(GroupId.LIVE_MAGHREB, GroupId.LIVE_REPLAY, GroupId.LIVE_BEIN, GroupId.LIVE_ALL),
            vm.state.value.shortcuts.map { it.id },
        )
        assertEquals("le Direct s'ouvre toujours sur le premier groupe", GroupId.LIVE_MAGHREB, vm.state.value.selection.group)

        server.clearRequests()
        vm.select(GroupId.LIVE_REPLAY)
        assertEquals("tunisiennes d'abord, sans chaîne sans rattrapage", listOf("102", "103", "104"), vm.ids())
        assertEquals(3, vm.total.value)

        val replay = vm.state.value.group!!
        assertEquals(listOf("category:1" to 2, "category:2" to 1), replay.optionsOf(FilterDimension.CATEGORY).map { it.id to it.itemCount })
        vm.toggleOption(replay.optionsOf(FilterDimension.CATEGORY).single { it.id == "category:2" })
        assertEquals(listOf("104"), vm.ids())
        assertTrue("aucun téléchargement : ${server.requests}", server.requests.isEmpty())
    }

    @Test
    fun `no replay group when no channel announces an archive`() = runBlocking<Unit> {
        val vm = viewModel(synced(), BrowseFamily.LIVE, ContentType.LIVE)
        assertTrue(vm.state.value.shortcuts.none { it.id == GroupId.LIVE_REPLAY })
    }

    // ----------------------------------------------------------- Erreurs et contexte

    @Test
    fun `retry asks for the displayed section only and a section failure is exposed`() = runBlocking<Unit> {
        val sync = MutableStateFlow(SyncState())
        val vm = viewModel(synced(), BrowseFamily.SERIES, ContentType.SERIES, sync = sync)
        assertEquals(false, vm.state.value.sectionFailed)

        sync.value = SyncState(failure = SyncFailure.NETWORK, sectionFailures = mapOf(ContentType.SERIES to SyncFailure.NETWORK))
        assertEquals(true, vm.state.value.sectionFailed)

        sync.value = SyncState(failure = SyncFailure.NETWORK, sectionFailures = mapOf(ContentType.MOVIE to SyncFailure.NETWORK))
        assertEquals("l'échec d'une autre section ne concerne pas cet écran", false, vm.state.value.sectionFailed)

        vm.retry()
        assertEquals(listOf(ContentType.SERIES), retried)
    }

    @Test
    fun `the session context carries the group and the filters in a restorable path`() = runBlocking<Unit> {
        val repo = synced()
        val sessions = SessionStateManager(InMemorySnapshotStore(), clock, scope)
        val vm = viewModels.track(BrowseViewModel(repo, sessions, MutableStateFlow(emptyList()), flowOf(emptyList()), MutableStateFlow(SyncState()), { }, BrowseFamily.SERIES, ContentType.SERIES, null)).loaded()
        val netflix = vm.state.value.group!!.optionsOf(FilterDimension.PLATFORM).single { it.key == FilterKey.PLATFORM_NETFLIX }
        vm.toggleOption(netflix)

        val snapshot = sessions.currentSnapshot()
        assertEquals("SERIES", snapshot.section)
        assertEquals(listOf("local:browse:series", "local:opt:PLATFORM=platform:netflix"), snapshot.path)
        assertEquals(GroupId.SERIES, BrowseViewModel.groupFromPath(snapshot.path))
        assertEquals(mapOf(FilterDimension.PLATFORM to "platform:netflix"), BrowseViewModel.optionsFromPath(snapshot.path))
        assertNotNull(BrowseViewModel.pathOf(BrowseSelection(GroupId.OTHER_MOVIES)).firstOrNull())
    }

    @Test
    fun `a legacy category path is ignored, and unknown groups or options never crash`() {
        assertEquals(null, BrowseViewModel.groupFromPath(listOf("12")))
        assertEquals(null, BrowseViewModel.groupFromPath(listOf("local:browse:inconnu")))
        assertEquals(emptyMap<FilterDimension, String>(), BrowseViewModel.optionsFromPath(listOf("local:opt:BIZARRE=x", "local:resume")))
        assertEquals(emptyList<String>(), BrowseViewModel.pathOf(BrowseSelection()))
    }
}
