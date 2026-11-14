package fr.swisaif.tayef.ui.search

import androidx.compose.runtime.snapshots.Snapshot
import fr.swisaif.tayef.data.DataStoreSearchHistoryRepository
import fr.swisaif.tayef.data.XtreamApi
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.domain.search.SearchHistory
import fr.swisaif.tayef.testutil.DataStoreFixture
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.ViewModelTracker
import fr.swisaif.tayef.testutil.awaitCondition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Historique des 6 dernières recherches côté ViewModel : jamais un caractère saisi, seulement une validation explicite
 * ou l'ouverture d'un résultat ; entrées vides ignorées, doublons FR/AR fusionnés, six au plus, suppression, effacement,
 * persistance après redémarrage, un historique par source. Vrai DataStore, fixtures fictives.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchHistoryViewModelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val source = Fixtures.SOURCE_A

    private lateinit var fixture: DataStoreFixture
    private lateinit var history: DataStoreSearchHistoryRepository
    private lateinit var repository: XtreamRepository

    private val viewModels = ViewModelTracker()

    @Before
    fun setUp() {
        // Délais réels (anti-rebond court) : le Main de test délègue à Default.
        Dispatchers.setMain(Dispatchers.Default)
        fixture = DataStoreFixture(tmp.root, "settings")
        history = DataStoreSearchHistoryRepository(fixture.store, json)
        repository = XtreamRepository(XtreamApi(FakeXtreamServer().client, json), json, InMemoryCatalogStore(), FakeClock())
        repository.restore(Fixtures.credentials(source))
    }

    @After
    fun tearDown() = runBlocking {
        viewModels.closeAll()
        scope.cancel()
        fixture.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(h: DataStoreSearchHistoryRepository = history) =
        viewModels.track(SearchViewModel(repository, debounceMs = 10, history = h, historyScope = scope))

    /** Saisie comme à l'écran : la valeur change, puis le runtime Compose publie l'état aux observateurs. */
    private fun SearchViewModel.type(text: String) {
        onQueryChange(text)
        Snapshot.sendApplyNotifications()
    }

    private suspend fun stored() = history.observe(source).first()

    private suspend fun awaitSearched(vm: SearchViewModel) = awaitCondition("recherche terminée") { vm.state.value.searched && !vm.state.value.loading }

    @Test
    fun `typing never writes the history, one character at a time`() = runBlocking<Unit> {
        val vm = viewModel()
        scope.launch { vm.recentSearches.collect { } }

        "matrix".forEachIndexed { index, _ ->
            vm.type("matrix".take(index + 1))
            delay(40)
        }
        awaitSearched(vm)

        assertEquals("aucune écriture sans validation", emptyList<String>(), stored())
    }

    @Test
    fun `an explicit validation records the typed search, blanks are ignored`() = runBlocking<Unit> {
        val vm = viewModel()

        vm.type("   ")
        vm.commitQuery()
        vm.type("")
        vm.commitQuery()
        vm.type("Matrix")
        vm.commitQuery()

        awaitCondition("recherche enregistrée") { stored() == listOf("Matrix") }
    }

    @Test
    fun `opening a result records the search that produced it`() = runBlocking<Unit> {
        val vm = viewModel()
        vm.type("Dune")
        awaitSearched(vm)

        vm.commitOpenedResult()

        awaitCondition("recherche enregistrée à l'ouverture d'un résultat") { stored() == listOf("Dune") }
    }

    @Test
    fun `opening a result with no search behind it records nothing`() = runBlocking<Unit> {
        val vm = viewModel()
        vm.commitOpenedResult()
        delay(150)

        assertEquals(emptyList<String>(), stored())
    }

    @Test
    fun `only the six latest validated searches are kept, a reused one moves first`() = runBlocking<Unit> {
        val vm = viewModel()
        (1..8).forEach {
            vm.type("Recherche $it")
            vm.commitQuery()
            awaitCondition("écriture $it") { stored().firstOrNull() == "Recherche $it" }
        }
        assertEquals((8 downTo 3).map { "Recherche $it" }, stored())

        vm.selectRecent("Recherche 4")

        awaitCondition("recherche 4 remontée en tête") { stored().firstOrNull() == "Recherche 4" }
        assertEquals(SearchHistory.MAX_ENTRIES, stored().size)
        assertEquals("OK sur une entrée reprend la saisie", "Recherche 4", vm.query)
    }

    @Test
    fun `french and arabic duplicates are merged on the normalized form`() = runBlocking<Unit> {
        val vm = viewModel()
        listOf("Éléphant", "elephant", "مُسَلْسَل", "مسلسل").forEach {
            vm.type(it)
            vm.commitQuery()
            awaitCondition("écriture de $it") { stored().firstOrNull() == it }
        }

        assertEquals(listOf("مسلسل", "elephant"), stored())
    }

    @Test
    fun `deleting one entry and clearing the history`() = runBlocking<Unit> {
        val vm = viewModel()
        scope.launch { vm.recentSearches.collect { } }
        listOf("Dune", "Matrix", "Alien").forEach {
            vm.type(it)
            vm.commitQuery()
            awaitCondition("écriture de $it") { stored().firstOrNull() == it }
        }
        awaitCondition("rangée observée") { vm.recentSearches.value == listOf("Alien", "Matrix", "Dune") }

        vm.deleteRecent("Matrix")
        awaitCondition("entrée supprimée") { vm.recentSearches.value == listOf("Alien", "Dune") }

        vm.clearRecents()
        awaitCondition("historique effacé") { vm.recentSearches.value.isEmpty() }
        assertTrue(stored().isEmpty())
    }

    @Test
    fun `the history survives a restart`() = runBlocking<Unit> {
        val vm = viewModel()
        vm.type("Dune")
        vm.commitQuery()
        awaitCondition("écriture") { stored() == listOf("Dune") }

        val reopened = DataStoreSearchHistoryRepository(fixture.reopen(), json)
        val restarted = viewModel(reopened)
        scope.launch { restarted.recentSearches.collect { } }

        awaitCondition("historique relu après redémarrage") { restarted.recentSearches.value == listOf("Dune") }
    }

    @Test
    fun `without history or source nothing is written and nothing fails`() = runBlocking<Unit> {
        val noHistory = viewModels.track(SearchViewModel(repository, debounceMs = 10))
        noHistory.type("Matrix")
        noHistory.commitQuery()
        noHistory.selectRecent("Matrix")
        noHistory.deleteRecent("Matrix")
        noHistory.clearRecents()

        repository.logout()
        val vm = viewModel()
        vm.type("Matrix")
        vm.commitQuery()
        delay(150)

        assertEquals(emptyList<String>(), stored())
    }
}

