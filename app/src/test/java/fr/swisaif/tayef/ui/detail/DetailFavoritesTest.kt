package fr.swisaif.tayef.ui.detail

import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.DataStoreFavoritesRepository
import fr.swisaif.tayef.data.DataStoreHistoryRepository
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.data.XtreamApi
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.domain.library.LibraryActions
import fr.swisaif.tayef.testutil.DataStoreFixture
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.ViewModelTracker
import fr.swisaif.tayef.testutil.awaitCondition
import fr.swisaif.tayef.ui.home.HomeCard
import fr.swisaif.tayef.ui.navigation.MovieRoute
import fr.swisaif.tayef.ui.navigation.SeriesRoute
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Favoris dans les fiches ouvertes depuis la recherche, le catalogue, l'historique ou les favoris : l'action existe dès
 * l'ouverture (même hors connexion, même quand la fiche détaillée échoue), son identité est source + type + identifiant
 * de la **route**, son état est celui de la liste partagée et se met à jour partout. Vrai DataStore sur fichier temporaire,
 * serveur factice, fixtures fictives.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailFavoritesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val server = FakeXtreamServer()
    private val clock = FakeClock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val source = Fixtures.SOURCE_A

    private lateinit var fixture: DataStoreFixture
    private lateinit var historyFixture: DataStoreFixture
    private lateinit var repository: XtreamRepository
    private lateinit var library: LibraryActions
    private lateinit var favoriteKeys: StateFlow<Set<FavoriteKey>>

    private val viewModels = ViewModelTracker()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        fixture = DataStoreFixture(tmp.root, "favorites")
        historyFixture = DataStoreFixture(tmp.root, "history")
        repository = XtreamRepository(XtreamApi(server.client, json), json, InMemoryCatalogStore(), clock)
        repository.restore(Fixtures.credentials())
        val favorites = DataStoreFavoritesRepository(fixture.store, json)
        library = LibraryActions(favorites, DataStoreHistoryRepository(historyFixture.store, json), { repository.sourceId }, clock, scope)
        // Même chaîne que AppContainer : un seul état partagé pour tous les écrans.
        favoriteKeys = repository.sourceIdFlow
            .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else favorites.observe(id) }
            .map { list -> list.mapTo(HashSet()) { it.favoriteKey } }
            .stateIn(scope, SharingStarted.Eagerly, emptySet())
    }

    @After
    fun tearDown() = runBlocking {
        viewModels.closeAll()
        scope.cancel()
        fixture.close()
        historyFixture.close()
        Dispatchers.resetMain()
    }

    private fun movieVm(route: MovieRoute) = viewModels.track(MovieDetailViewModel(repository, favoriteKeys, library, route)).also { vm ->
        // Comme l'écran : l'état du favori n'est actif que tant qu'il est observé.
        scope.launch { vm.isFavorite.collect { } }
    }

    private fun seriesVm(route: SeriesRoute) =
        viewModels.track(SeriesDetailViewModel(repository, favoriteKeys, library, fakeProgress(), scope, clock, route)).also { vm ->
            scope.launch { vm.isFavorite.collect { } }
        }

    private fun fakeProgress() = fr.swisaif.tayef.data.DataStoreProgressRepository(historyFixture.store, json)

    /** Route d'une fiche ouverte depuis un résultat de recherche, du catalogue ou de l'historique : un simple objet partiel. */
    private fun movieRoute(item: CatalogItem) = MovieRoute(item.id, item.title, item.image, item.extension)

    private val searchedMovie = CatalogItem(id = "201", title = "Film A", image = null, type = ContentType.MOVIE)
    private val searchedSeries = CatalogItem(id = "301", title = "Série A", image = null, type = ContentType.SERIES)

    private fun key(type: ContentType, id: String) = FavoriteKey(source, type, id)

    /**
     * Ajout depuis la carte de recherche : on attend la **fin de l'écriture** (ticket #37). Sans cela, sous la charge de la
     * suite complète, le délai de 10 s pouvait être dépassé, et une écriture en échec n'apparaissait que comme un délai.
     */
    private suspend fun addFromSearchCard(item: CatalogItem) {
        val write = library.setFavorite(item.toFavorite(source), favorite = true)
        assertNotNull("source connue : l'écriture doit partir", write)
        write!!.join()
        assertFalse("écriture du favori en échec (voir la cause dans la sortie)", write.isCancelled)
    }

    private suspend fun awaitFavorite(key: FavoriteKey, expected: Boolean) =
        awaitCondition("favori $key = $expected") { (key in favoriteKeys.value) == expected }

    // ------------------------------------------------------------------------------------------- Film

    @Test
    fun `the favorite action exists at once for a partial movie from the search, before any network answer`() {
        val vm = movieVm(movieRoute(searchedMovie))

        val item = vm.favoriteItem()
        assertNotNull("l'action Favoris ne dépend pas du chargement de la fiche", item)
        assertEquals(key(ContentType.MOVIE, "201"), item!!.favoriteKey)
        assertEquals("Film A", item.title)
        assertEquals("le film est connu dès l'ouverture", "Film A", vm.movie.value.title)
    }

    @Test
    fun `offline, the detail fails but the favorite can still be added and removed`() = runBlocking<Unit> {
        server.failure = IOException("réseau coupé")
        val vm = movieVm(movieRoute(searchedMovie))
        awaitCondition("fiche détaillée en échec") { !vm.loading.value }
        assertTrue(vm.detailFailed.value)
        assertEquals("ce que l'on savait reste affiché", "Film A", vm.movie.value.title)

        vm.toggleFavorite()
        awaitFavorite(key(ContentType.MOVIE, "201"), expected = true)
        awaitCondition("état de la fiche") { vm.isFavorite.value }

        vm.toggleFavorite()
        awaitFavorite(key(ContentType.MOVIE, "201"), expected = false)
        awaitCondition("état de la fiche après retrait") { !vm.isFavorite.value }
    }

    @Test
    fun `a favorite added from the search card shows as favorite in the detail, and the reverse`() = runBlocking<Unit> {
        // Ajout depuis la carte de recherche (menu d'appui long) : CatalogItem.toFavorite(source).
        addFromSearchCard(searchedMovie)
        awaitFavorite(key(ContentType.MOVIE, "201"), expected = true)

        val vm = movieVm(movieRoute(searchedMovie))
        awaitCondition("la fiche reflète l'état partagé") { vm.isFavorite.value }

        // Retrait depuis la fiche : la recherche (même liste partagée) le voit aussitôt.
        vm.toggleFavorite()
        awaitFavorite(key(ContentType.MOVIE, "201"), expected = false)
        assertFalse(searchedMovie.toFavorite(source).favoriteKey in favoriteKeys.value)
    }

    @Test
    fun `loading the detail never replaces or resets an existing favorite state`() = runBlocking<Unit> {
        addFromSearchCard(searchedMovie)
        awaitFavorite(key(ContentType.MOVIE, "201"), expected = true)
        server.setContent(
            mapOf(
                "get_vod_info" to """{"info":{"movie_image":"affiche.png","plot":"Résumé","duration":"01:30:00"},"movie_data":{"name":"Film A (fiche)","container_extension":"mkv"}}""",
            ),
        )

        val vm = movieVm(movieRoute(searchedMovie))
        awaitCondition("fiche chargée") { !vm.loading.value && vm.movie.value.plot != null }

        assertTrue("l'état favori n'est pas écrasé par le chargement", vm.isFavorite.value)
        assertEquals("l'identité reste celle de la route", key(ContentType.MOVIE, "201"), vm.favoriteItem()!!.favoriteKey)
        assertEquals("Film A (fiche)", vm.movie.value.title)
        assertEquals("affiche.png", vm.movie.value.poster)
    }

    @Test
    fun `a detail answer with a blank title or another id never changes the favorite identity`() = runBlocking<Unit> {
        server.setContent(
            mapOf("get_vod_info" to """{"info":{"movie_image":"affiche.png"},"movie_data":{"stream_id":"999","name":""}}"""),
        )
        val vm = movieVm(movieRoute(searchedMovie))
        awaitCondition("fiche chargée") { !vm.loading.value && vm.movie.value.poster == "affiche.png" }

        val item = vm.favoriteItem()!!
        assertEquals("201", item.id)
        assertEquals("titre vide : celui de la route", "Film A", item.title)
        vm.toggleFavorite()
        awaitFavorite(key(ContentType.MOVIE, "201"), expected = true)
        assertFalse(key(ContentType.MOVIE, "999") in favoriteKeys.value)
    }

    @Test
    fun `the same content reached from the catalog, the history and the favorites gives the same identity`() {
        val catalogItem = CatalogItem("201", "Film A", "a.png", ContentType.MOVIE, extension = "mkv")
        val homeCard = HomeCard(ContentType.MOVIE, "201", "Film A", "a.png", "mkv")
        val favorite = FavoriteItem(ContentType.MOVIE, "201", "Film A", "a.png", "mkv", source)

        val keys = listOf(catalogItem, homeCard.toCatalogItem(), favorite.toCatalogItem())
            .map { movieVm(movieRoute(it)).favoriteItem()!!.favoriteKey }

        assertEquals(listOf(key(ContentType.MOVIE, "201")), keys.distinct())
    }

    @Test
    fun `without a source nothing can be written`() {
        repository.logout()
        val vm = movieVm(movieRoute(searchedMovie))

        assertNull(vm.favoriteItem())
        vm.toggleFavorite()
        assertTrue(favoriteKeys.value.isEmpty())
    }

    // ------------------------------------------------------------------------------------------- Série

    @Test
    fun `the series favorite action exists before the episodes are loaded and when they fail`() = runBlocking<Unit> {
        server.failure = IOException("réseau coupé")
        val vm = seriesVm(SeriesRoute(searchedSeries.id, searchedSeries.title, searchedSeries.image))

        assertNotNull("action présente avant tout chargement", vm.favoriteItem())
        awaitCondition("épisodes en échec") { vm.state.value is SeriesDetailViewModel.UiState.Error }
        assertEquals("fiche connue malgré l'échec", "Série A", vm.placeholder.title)

        vm.toggleFavorite()
        awaitFavorite(key(ContentType.SERIES, "301"), expected = true)
        awaitCondition("état de la fiche") { vm.isFavorite.value }
    }

    @Test
    fun `the series favorite is the series itself, never one of its episodes`() = runBlocking<Unit> {
        server.setContent(
            mapOf(
                "get_series_info" to """{"info":{"name":"Série A","cover":"c.png"},"episodes":{"1":[{"id":"5001","episode_num":"1","title":"Ép 1","container_extension":"mkv","season":1,"info":{"duration":"00:40:00"}}]}}""",
            ),
        )
        val vm = seriesVm(SeriesRoute("301", "Série A", null))
        awaitCondition("épisodes chargés") { vm.state.value is SeriesDetailViewModel.UiState.Ready }

        val item = vm.favoriteItem()!!
        assertEquals(ContentType.SERIES, item.type)
        assertEquals("301", item.id)
        assertEquals("c.png", item.image)
        vm.toggleFavorite()
        awaitFavorite(key(ContentType.SERIES, "301"), expected = true)
        assertFalse(key(ContentType.SERIES, "5001") in favoriteKeys.value)
        assertFalse(key(ContentType.MOVIE, "301") in favoriteKeys.value)
    }
}





