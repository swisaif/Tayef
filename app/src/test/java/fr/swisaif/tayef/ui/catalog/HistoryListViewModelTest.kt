package fr.swisaif.tayef.ui.catalog

import fr.swisaif.tayef.data.CatalogStore
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.XtreamApi
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.session.SessionStateManager
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.InMemorySnapshotStore
import fr.swisaif.tayef.testutil.ViewModelTracker
import fr.swisaif.tayef.testutil.XtreamFixtures
import fr.swisaif.tayef.ui.browse.CategoriesViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Liste d'historique « Reprendre » : retrait d'une entrée, liste actualisée aussitôt, focus sur le voisin (suivant d'abord,
 * puis précédent) sans retour au début, état vide clair, annulation, réapparition après une nouvelle lecture. Serveur et
 * catalogue factices, aucune vraie source.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryListViewModelTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val server = FakeXtreamServer()
    private val store: CatalogStore = InMemoryCatalogStore()
    private val clock = FakeClock()
    private val scope = CoroutineScope(SupervisorJob())
    private val source = Fixtures.SOURCE_A

    private val progress = MutableStateFlow<Map<ProgressKey, ProgressRecord>>(emptyMap())
    private val hidden = MutableStateFlow<Map<HistoryKey, Long>>(emptyMap())

    private val viewModels = ViewModelTracker()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server.setContent(XtreamFixtures.contentA())
    }

    @After
    fun tearDown() {
        viewModels.closeAll()
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun repository(): XtreamRepository {
        val repository = XtreamRepository(XtreamApi(server.client, json), json, store, clock)
        repository.restore(Fixtures.credentials())
        return repository
    }

    /** Films 201, 202, 203 commencés, du plus récent au plus ancien. */
    private fun startMovies(vararg updatedAt: Pair<String, Long>) {
        progress.value = updatedAt.associate { (id, at) ->
            val record = Fixtures.progressRecord(id, positionMs = 90_000, updatedAt = at)
            record.key to record
        }
    }

    private fun hide(id: String, at: Long, type: ContentType = ContentType.MOVIE) {
        hidden.value = hidden.value + (HistoryKey(source, type, id) to at)
    }

    private fun resultsViewModel(repository: XtreamRepository) = viewModels.track(CatalogViewModel(
        repository,
        SessionStateManager(InMemorySnapshotStore(), clock, scope),
        ContentType.MOVIE,
        progress,
        hidden,
        { WatchedPolicy() },
        initialCategoryId = CatalogViewModel.RESUME_ID,
        autoSelect = false,
    ))

    private fun CatalogViewModel.ids() = state.value.items.map { it.id }

    /** Ce que fait l'écran : il signale le retrait, puis recalcule la liste quand la progression ou l'historique change. */
    private fun CatalogViewModel.removeFromHistory(id: String, at: Long = 10_000) {
        onHistoryEntryRemoved()
        hide(id, at)
        onProgressChanged()
    }

    private fun setUpWithThreeMovies(): CatalogViewModel {
        startMovies("201" to 300L, "202" to 200L, "203" to 100L)
        val repo = repository().also { runBlocking { it.refresh(ContentType.MOVIE) } }
        return resultsViewModel(repo)
    }

    @Test
    fun `with several pages loaded, removing an entry keeps every loaded page and the focus on its neighbour`() = runBlocking<Unit> {
        val movies = (1..60).map {
            """{"stream_id":"$it","name":"Film $it","stream_icon":"","rating":"5","container_extension":"mp4","category_id":"10","added":"1700000000"}"""
        }
        server.setContent(XtreamFixtures.contentA() + mapOf(XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(*movies.toTypedArray())))
        // « 1 » est le plus récent, « 60 » le plus ancien.
        startMovies(*(1..60).map { "$it" to (1_000L - it) }.toTypedArray())
        val vm = resultsViewModel(repository().also { it.refresh(ContentType.MOVIE) })
        assertEquals("une page à l'ouverture", XtreamRepository.PAGE_SIZE, vm.ids().size)
        assertTrue(vm.state.value.hasMore)
        vm.loadMore()
        assertEquals(60, vm.ids().size)
        vm.onItemFocused(vm.state.value.items[49])
        assertEquals("50", vm.lastFocusedId)

        vm.removeFromHistory("50")

        assertEquals("aucune page chargée n'est perdue", 59, vm.ids().size)
        assertFalse("50" in vm.ids())
        assertEquals("le voisin suivant reçoit le focus", "51", vm.lastFocusedId)
        assertEquals(59, vm.state.value.total)
    }

    @Test
    fun `the history lists started movies from the most recent`() {
        val vm = setUpWithThreeMovies()

        assertEquals(listOf("201", "202", "203"), vm.ids())
        assertEquals(CatalogViewModel.RESUME_ID, vm.state.value.selectedId)
    }

    @Test
    fun `removing the focused entry refreshes the list at once and moves the focus to the next entry`() {
        val vm = setUpWithThreeMovies()
        vm.onItemFocused(vm.state.value.items[1])
        val refocusBefore = vm.refocus.value

        vm.removeFromHistory("202")

        assertEquals(listOf("201", "203"), vm.ids())
        assertEquals("le suivant reçoit le focus, pas le début de la liste", "203", vm.lastFocusedId)
        assertEquals(refocusBefore + 1, vm.refocus.value)
        assertEquals(2, vm.state.value.total)
    }

    @Test
    fun `removing the last entry of the list moves the focus to the previous one`() {
        val vm = setUpWithThreeMovies()
        vm.onItemFocused(vm.state.value.items[2])

        vm.removeFromHistory("203")

        assertEquals(listOf("201", "202"), vm.ids())
        assertEquals("202", vm.lastFocusedId)
    }

    @Test
    fun `removing the first entry moves the focus to the next one`() {
        val vm = setUpWithThreeMovies()
        vm.onItemFocused(vm.state.value.items[0])

        vm.removeFromHistory("201")

        assertEquals(listOf("202", "203"), vm.ids())
        assertEquals("202", vm.lastFocusedId)
    }

    @Test
    fun `removing another entry than the focused one keeps the focus where it is`() {
        val vm = setUpWithThreeMovies()
        vm.onItemFocused(vm.state.value.items[0])
        val refocusBefore = vm.refocus.value

        vm.removeFromHistory("203")

        assertEquals(listOf("201", "202"), vm.ids())
        assertEquals("201", vm.lastFocusedId)
        assertEquals("aucune demande de focus inutile", refocusBefore, vm.refocus.value)
    }

    @Test
    fun `removing the last remaining entry shows a clear empty list instead of jumping to another category`() {
        startMovies("201" to 300L)
        val vm = resultsViewModel(repository().also { runBlocking { it.refresh(ContentType.MOVIE) } })
        vm.onItemFocused(vm.state.value.items.single())

        vm.removeFromHistory("201")

        val state = vm.state.value
        assertEquals(emptyList<String>(), vm.ids())
        assertEquals("la liste reste celle de l'historique", CatalogViewModel.RESUME_ID, state.selectedId)
        assertTrue("la ligne « Reprendre » reste connue", state.categories.any { it.id == CatalogViewModel.RESUME_ID })
        assertFalse(state.itemsLoading)
        assertNull(state.itemsError)
        assertNull("plus de voisin : l'écran replace le focus ailleurs", vm.lastFocusedId)
        assertEquals(0, state.total)
    }

    @Test
    fun `undoing the removal brings the entry back and gives it the focus`() {
        val vm = setUpWithThreeMovies()
        vm.onItemFocused(vm.state.value.items[1])
        vm.removeFromHistory("202")
        assertEquals(listOf("201", "203"), vm.ids())
        val refocusBefore = vm.refocus.value

        vm.onHistoryEntryRestored("202")
        hidden.value = emptyMap()
        vm.onProgressChanged()

        assertEquals("l'entrée retrouve sa place d'origine", listOf("201", "202", "203"), vm.ids())
        assertEquals("202", vm.lastFocusedId)
        assertEquals(refocusBefore + 1, vm.refocus.value)
    }

    @Test
    fun `an entry reappears when its content is watched again, never because of a catalog synchronization`() = runBlocking<Unit> {
        val repo = repository().also { it.refresh(ContentType.MOVIE) }
        startMovies("201" to 300L, "202" to 200L)
        val vm = resultsViewModel(repo)
        vm.removeFromHistory("202", at = 1_000)
        assertEquals(listOf("201"), vm.ids())

        // Synchronisation du catalogue : mêmes données, la liste ne change pas.
        clock.advance(1_000)
        repo.refresh(ContentType.MOVIE)
        vm.onProgressChanged()
        assertEquals(listOf("201"), vm.ids())

        // Le film est regardé de nouveau, après le retrait : l'entrée reparaît.
        startMovies("201" to 300L, "202" to 2_000L)
        vm.onProgressChanged()
        assertEquals(listOf("202", "201"), vm.ids())
    }

    @Test
    fun `removing from the history never touches the progress records`() {
        val vm = setUpWithThreeMovies()
        val before = progress.value

        vm.removeFromHistory("202")

        assertEquals("la progression et le statut regardé sont intacts", before, progress.value)
        assertEquals(3, progress.value.size)
    }

    @Test
    fun `the movies category card count follows the history`() {
        startMovies("201" to 300L, "202" to 200L, "203" to 100L)
        val repo = repository().also { runBlocking { it.refresh(ContentType.MOVIE) } }
        val categories = viewModels.track(CategoriesViewModel(
            repo, ContentType.MOVIE, null, SessionStateManager(InMemorySnapshotStore(), clock, scope), progress, hidden,
        ) { WatchedPolicy() })
        fun count() = categories.state.value.cards.firstOrNull { it.id == CategoriesViewModel.RESUME_ID }?.count

        assertEquals(3, count())

        hide("202", 5_000)
        assertEquals("retirer une entrée met la carte « Reprendre » à jour", 2, count())

        hidden.value = emptyMap()
        assertEquals("l'annulation aussi", 3, count())

        hide("201", 5_000)
        hide("202", 5_000)
        hide("203", 5_000)
        assertNull("sans entrée, la carte « Reprendre » disparaît", count())
    }
}


