package fr.swisaif.tayef.ui.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.catalog.GroupSpec
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Ce que le focus d'ouverture peut faire du contenu affiché (ticket #47) : jamais de focus sur une liste qui charge ou qui
 * est en cours de remplacement, le contenu dès qu'il est là, « Filtres » quand il n'y en a pas.
 *
 * Paging traite ses données hors de la composition : chaque test attend que la liste soit réellement affichée (nombre
 * d'éléments, fin du chargement) avant de lire le résultat, sinon il lirait l'état initial « en chargement ». Les données
 * portent des états de chargement explicites, comme celles d'un vrai `Pager`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class ContentReadinessTest {

    @get:Rule
    val rule = createComposeRule()

    private var result: ContentReadiness? = null
    private var itemCount = 0
    private var refresh: LoadState? = null

    private val group = GroupSpec(GroupId.SERIES, CategoryScope.All, itemCount = 1, filters = emptyList())
    private val loaded = BrowseViewModel.UiState(loading = false, group = group)
    private val item = CatalogItem("1", "Titre 1", null, ContentType.SERIES)

    private val notLoading = LoadState.NotLoading(endOfPaginationReached = false)

    private fun states(refresh: LoadState) = LoadStates(refresh = refresh, prepend = notLoading, append = notLoading)

    private fun page(vararg items: CatalogItem, refresh: LoadState = notLoading) = PagingData.from(items.toList(), states(refresh))

    private fun show(data: Flow<PagingData<CatalogItem>>, state: BrowseViewModel.UiState = loaded) {
        rule.setContent { Probe(data, state) }
        rule.waitForIdle()
    }

    @Composable
    private fun Probe(data: Flow<PagingData<CatalogItem>>, state: BrowseViewModel.UiState) {
        val items = data.collectAsLazyPagingItems()
        val readiness = contentReadiness(state, items)
        val count = items.itemCount
        val currentRefresh = items.loadState.refresh
        SideEffect {
            result = readiness
            itemCount = count
            refresh = currentRefresh
        }
    }

    private fun waitForItems(count: Int) = rule.waitUntil(timeoutMillis = 5_000) { itemCount == count }

    private fun waitForRefreshEnd() = rule.waitUntil(timeoutMillis = 5_000) { refresh != null && refresh !is LoadState.Loading }

    @Test
    fun `a first page still loading is not a target`() {
        show(flow { awaitCancellation() })

        assertEquals(ContentReadiness.LOADING, result)
    }

    @Test
    fun `a loaded page is the target`() {
        show(flowOf(page(item)))
        waitForItems(1)
        waitForRefreshEnd()

        assertEquals(ContentReadiness.LOADED, result)
    }

    @Test
    fun `the previous list shown while the new one loads is not a target`() {
        show(flowOf(page(item, refresh = LoadState.Loading)))
        waitForItems(1)

        assertEquals(ContentReadiness.LOADING, result)
    }

    @Test
    fun `a category without content leaves the focus to the filters button`() {
        show(flowOf(PagingData.empty(states(LoadState.NotLoading(endOfPaginationReached = true)))))
        waitForRefreshEnd()

        assertEquals(ContentReadiness.EMPTY, result)
    }

    @Test
    fun `a failed load leaves the focus to the filters button`() {
        show(flowOf(page(refresh = LoadState.Error(RuntimeException("test")))))
        waitForRefreshEnd()

        assertEquals(ContentReadiness.EMPTY, result)
    }

    @Test
    fun `layouts still loading are never a target even with a loaded list`() {
        show(flowOf(page(item)), loaded.copy(loading = true))
        waitForItems(1)
        waitForRefreshEnd()

        assertEquals(ContentReadiness.LOADING, result)
    }

    @Test
    fun `no group resolved yet is never a target even with a loaded list`() {
        show(flowOf(page(item)), loaded.copy(group = null))
        waitForItems(1)
        waitForRefreshEnd()

        assertEquals(ContentReadiness.LOADING, result)
    }

    @Test
    fun `a screen error leaves the focus to the filters button even with a loaded list`() {
        show(flowOf(page(item)), loaded.copy(error = "indisponible"))
        waitForItems(1)
        waitForRefreshEnd()

        assertEquals(ContentReadiness.EMPTY, result)
    }

    @Test
    fun `a section without any content leaves the focus to the filters button`() {
        show(flowOf(page(item)), loaded.copy(empty = true))
        waitForItems(1)
        waitForRefreshEnd()

        assertEquals(ContentReadiness.EMPTY, result)
    }
}

