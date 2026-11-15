package fr.swisaif.tayef.ui.browse

import fr.swisaif.tayef.data.CatalogStore
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.XtreamApi
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.domain.catalog.CoverCandidate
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
import java.io.IOException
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
import org.junit.Before
import org.junit.Test

/**
 * Miniatures des cartes de catégories : chaque carte reprend l'image de l'élément illustré le mieux noté (puis le plus
 * récent) de sa catégorie, un regroupement celle du meilleur de ses sous-catégories ; sans image, la carte garde son
 * icône ; une lecture de miniatures qui échoue n'enlève aucune carte. Serveur et catalogue factices, aucune vraie source.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CategoriesViewModelCoversTest {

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

    private fun category(id: String, name: String, parent: String? = null): String {
        val parentField = if (parent == null) "" else ",\"parent_id\":\"$parent\""
        return "{\"category_id\":\"$id\",\"category_name\":\"$name\"$parentField}"
    }

    private fun movie(id: String, category: String, rating: String, image: String) =
        """{"stream_id":"$id","name":"Film $id","stream_icon":"$image","rating":"$rating","container_extension":"mp4","category_id":"$category","added":"1700000000"}"""

    private fun movies(categories: List<String>, items: List<String>) = mapOf(
        XtreamFixtures.VOD_CATEGORIES to XtreamFixtures.array(*categories.toTypedArray()),
        XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(*items.toTypedArray()),
    )

    private fun repository(on: CatalogStore = store): XtreamRepository {
        val repository = XtreamRepository(XtreamApi(server.client, json), json, on, clock)
        repository.restore(Fixtures.credentials())
        return repository
    }

    private fun viewModel(repository: XtreamRepository, type: ContentType = ContentType.MOVIE, parentId: String? = null) =
        viewModels.track(CategoriesViewModel(
            repository,
            type,
            parentId,
            SessionStateManager(InMemorySnapshotStore(), clock, scope),
            MutableStateFlow(emptyMap<ProgressKey, ProgressRecord>()),
        ) { WatchedPolicy() })

    private fun CategoriesViewModel.images() = state.value.cards.associate { it.id to it.imageUrl }

    @Test
    fun `a category card shows the best rated illustrated item and keeps its icon when no item has an image`() = runBlocking<Unit> {
        server.setContent(
            XtreamFixtures.contentA() + movies(
                listOf(category("10", "Action"), category("20", "Drame"), category("30", "Docu")),
                listOf(
                    movie("1", "10", "6", "a.png"), movie("2", "10", "8.4", "b.png"), movie("3", "10", "9.9", ""),
                    movie("4", "20", "", ""), movie("5", "30", "7", ""),
                ),
            ),
        )
        val repo = repository().also { it.refresh(ContentType.MOVIE) }

        val vm = viewModel(repo)

        assertEquals(mapOf("10" to "b.png", "20" to null, "30" to null), vm.images())
        assertEquals("aucune carte n'est perdue", listOf("10", "20", "30"), vm.state.value.cards.map { it.id })
    }

    @Test
    fun `a group shows the best item of its sub categories, each sub category its own`() = runBlocking<Unit> {
        server.setContent(
            XtreamFixtures.contentA() + movies(
                listOf(category("11", "AR | Action"), category("12", "AR | Drame"), category("13", "Docu")),
                listOf(movie("1", "11", "6", "x.png"), movie("2", "12", "8.1", "y.png"), movie("3", "13", "9", "")),
            ),
        )
        val repo = repository().also { it.refresh(ContentType.MOVIE) }

        val root = viewModel(repo)
        val children = viewModel(repo, parentId = "local:group:AR")

        assertEquals(mapOf("local:group:AR" to "y.png", "13" to null), root.images())
        assertEquals(mapOf("11" to "x.png", "12" to "y.png"), children.images())
    }

    @Test
    fun `a parent category covers all its descendants while its own all card uses only its own items`() = runBlocking<Unit> {
        server.setContent(
            XtreamFixtures.contentA() + movies(
                listOf(category("10", "Action"), category("11", "Action classique", parent = "10")),
                listOf(movie("1", "10", "5", "p.png"), movie("2", "11", "9", "c.png")),
            ),
        )
        val repo = repository().also { it.refresh(ContentType.MOVIE) }

        val root = viewModel(repo)
        val level = viewModel(repo, parentId = "10")

        assertEquals(mapOf("10" to "c.png"), root.images())
        assertEquals("« Tous » : ses propres éléments ; la sous-catégorie : les siens", mapOf("10" to "p.png", "11" to "c.png"), level.images())
        assertEquals(listOf("10", "11"), level.state.value.cards.map { it.id })
    }

    @Test
    fun `live channels without a rating are illustrated by the most recent channel logo`() = runBlocking<Unit> {
        server.setContent(XtreamFixtures.contentA())
        val repo = repository().also { it.refresh(ContentType.LIVE) }

        val vm = viewModel(repo, type = ContentType.LIVE)

        assertEquals(mapOf("1" to "tn1.png", "2" to null), vm.images())
    }

    @Test
    fun `a failing cover lookup never removes a card`() = runBlocking<Unit> {
        class FailingCovers(private val inner: CatalogStore) : CatalogStore by inner {
            override suspend fun categoryCovers(
                sourceId: String,
                type: ContentType,
                categoryIds: Collection<String>,
                languages: Set<String>?,
            ): Map<String, CoverCandidate> =
                throw IOException("lecture impossible")
        }
        server.setContent(XtreamFixtures.contentA())
        val repo = repository(on = FailingCovers(store)).also { it.refresh(ContentType.MOVIE) }

        val vm = viewModel(repo)

        val state = vm.state.value
        assertFalse(state.loading)
        assertNull(state.error)
        assertEquals(listOf("10", "20"), state.cards.map { it.id })
        assertEquals(listOf<String?>(null, null), state.cards.map { it.imageUrl })
    }

    @Test
    fun `thumbnails follow the catalog updates`() = runBlocking<Unit> {
        server.setContent(
            XtreamFixtures.contentA() + movies(listOf(category("10", "Action")), listOf(movie("1", "10", "6", "old.png"))),
        )
        val repo = repository().also { it.refresh(ContentType.MOVIE) }
        val vm = viewModel(repo)
        assertEquals(mapOf("10" to "old.png"), vm.images())

        server.setContent(
            XtreamFixtures.contentA() + movies(listOf(category("10", "Action")), listOf(movie("2", "10", "9", "new.png"))),
        )
        clock.advance(1_000)
        repo.refresh(ContentType.MOVIE)

        assertEquals(mapOf("10" to "new.png"), vm.images())
    }
}



