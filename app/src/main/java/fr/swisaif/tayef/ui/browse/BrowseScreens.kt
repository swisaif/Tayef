package fr.swisaif.tayef.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.data.ratingLabel
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.ui.catalog.CatalogViewModel
import fr.swisaif.tayef.ui.common.ContentContextMenu
import fr.swisaif.tayef.ui.common.ContentMenuState
import fr.swisaif.tayef.ui.common.ContentMenuTarget
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.MenuOutcome
import fr.swisaif.tayef.ui.common.UndoBanner
import fr.swisaif.tayef.ui.common.UndoOffer
import fr.swisaif.tayef.ui.common.addedLabel
import fr.swisaif.tayef.ui.common.catalogIndicator
import fr.swisaif.tayef.ui.common.requestFocusWhenReady
import fr.swisaif.tayef.ui.common.safeFocusRestorer
import fr.swisaif.tayef.ui.design.Breadcrumb
import fr.swisaif.tayef.ui.design.CategoryCard
import fr.swisaif.tayef.ui.design.ContentCard
import fr.swisaif.tayef.ui.design.FilterChip
import fr.swisaif.tayef.ui.design.Gap
import fr.swisaif.tayef.ui.design.ScreenTitle
import fr.swisaif.tayef.ui.design.StateError
import fr.swisaif.tayef.ui.design.StateLoading
import fr.swisaif.tayef.ui.design.StateMessage
import fr.swisaif.tayef.ui.design.SyncingHint
import fr.swisaif.tayef.ui.design.TayefScreen
import fr.swisaif.tayef.ui.design.TayefTopBar
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Design

/** Libellé d'une section pour le fil d'Ariane (Direct, Séries, Films). */
fun sectionLabelRes(type: ContentType): Int = when (type) {
    ContentType.LIVE -> R.string.breadcrumb_live
    ContentType.SERIES -> R.string.breadcrumb_series
    ContentType.MOVIE -> R.string.breadcrumb_movies
}

/**
 * Résultats d'une catégorie (maquette v3 `04`) : fil d'Ariane, titre « Ajouts récents », puces de tri, grille de cartes
 * de 247 × 371. Les cartes arrivent **par pages** : la première s'affiche aussitôt, les suivantes s'ajoutent quand on
 * approche de la fin ; pendant la première actualisation du catalogue la liste grossit seule.
 */
@Composable
fun ResultsScreen(
    container: AppContainer,
    type: ContentType,
    categoryId: String,
    onOpen: (CatalogItem) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val vm: CatalogViewModel = viewModel(key = "results_${type.name}_$categoryId") {
        CatalogViewModel(
            container.repository,
            container.sessionState,
            type,
            container.progressByKey,
            container.hiddenHistory,
            { container.watchedPolicy.value },
            initialCategoryId = categoryId,
            autoSelect = false,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val favorites by container.favoriteKeys.collectAsStateWithLifecycle()
    val progress by container.progressByKey.collectAsStateWithLifecycle()
    val hidden by container.hiddenHistory.collectAsStateWithLifecycle()
    val policy by container.watchedPolicy.collectAsStateWithLifecycle()
    val refocus by vm.refocus.collectAsStateWithLifecycle()
    val sourceId = container.repository.sourceId
    val now = remember { container.clock.nowMs() }
    val isHistory = categoryId == CatalogViewModel.RESUME_ID

    // Au retour du lecteur, ou quand une entrée est retirée de l'historique, le regroupement « Reprendre » se met à jour
    // sans toucher au reste de l'écran.
    LaunchedEffect(progress, hidden) { vm.onProgressChanged() }
    LaunchedEffect(Unit) { vm.publishContext() }

    val itemFocus = remember { FocusRequester() }
    val chipsFocus = remember { FocusRequester() }
    // Focus initial : l'affiche survolée avant d'ouvrir une fiche, sinon la première de la liste.
    val focusTargetId = vm.lastFocusedId?.takeIf { id -> state.items.any { it.id == id } } ?: state.items.firstOrNull()?.id
    InitialFocus(!state.itemsLoading && state.items.isNotEmpty(), itemFocus, chipsFocus)

    // Menu d'appui long : favoris sur toute affiche ; « Retirer de l'historique » sur la liste « Reprendre ».
    val menu = remember { ContentMenuState() }
    var undo by remember { mutableStateOf<UndoOffer?>(null) }
    val historyRemovedMessage = stringResource(R.string.history_removed_message)
    fun openMenu(item: CatalogItem) {
        val source = sourceId ?: return
        menu.open(
            ContentMenuTarget(
                favorite = item.toFavorite(source),
                history = if (isHistory) HistoryKey(source, item.type, item.id) else null,
            ),
        )
    }

    val category = state.categories.firstOrNull { it.id == categoryId }
    val categoryName = category?.labelRes?.let { stringResource(it) } ?: category?.name.orEmpty()

    TayefScreen {
        Column(Modifier.fillMaxSize()) {
            TayefTopBar(onSearch = onSearch, onSettings = onSettings)
            Gap(52)
            Breadcrumb(listOf(stringResource(sectionLabelRes(type)), categoryName).filter { it.isNotBlank() })
            Gap(30)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ScreenTitle(
                        title = stringResource(R.string.section_recent),
                        subtitle = state.total.takeIf { it > 0 }?.let { stringResource(R.string.count_titles, it) },
                    )
                }
                if (state.syncing) SyncingHint()
            }
            Gap(20)
            Row(Modifier.padding(horizontal = Design.SafeH), horizontalArrangement = Arrangement.spacedBy(Design.ChipGap)) {
                SortChip(R.string.section_recent, ItemOrder.RECENT, state.order, vm::setOrder, Modifier.focusRequester(chipsFocus))
                SortChip(R.string.sort_title_az, ItemOrder.TITLE, state.order, vm::setOrder)
                SortChip(R.string.sort_source_order, ItemOrder.SOURCE, state.order, vm::setOrder)
            }
            Gap(40)

            val error = state.error
            val itemsError = state.itemsError
            when {
                state.loading -> StateLoading()
                error != null -> StateError(error, onRetry = { vm.load(initial = true) })
                state.itemsLoading -> StateLoading()
                itemsError != null -> StateError(itemsError, onRetry = vm::retryItems)
                state.items.isEmpty() -> StateMessage(stringResource(if (isHistory) R.string.history_empty else R.string.empty_category))
                else -> {
                    val initialScroll = remember(state.selectedId) { vm.takePendingScroll(state.selectedId) }
                    val gridState = rememberSaveable(state.selectedId, state.order, saver = LazyGridState.Saver) {
                        initialScroll?.let { LazyGridState(it.firstVisibleIndex, it.offsetPx) } ?: LazyGridState()
                    }
                    LaunchedEffect(gridState) {
                        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
                            .collect { (index, offset) -> vm.onScrolled(index, offset) }
                    }
                    // Pages suivantes : chargées quand le dernier élément visible approche de la fin de la liste chargée.
                    LaunchedEffect(gridState, state.items.size, state.hasMore) {
                        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
                            .collect { last -> if (state.hasMore && last >= state.items.size - LOAD_AHEAD) vm.loadMore() }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.FixedSize(Design.CardWidth),
                        state = gridState,
                        modifier = Modifier
                            .fillMaxSize()
                            .onFocusChanged { vm.gridFocused = it.hasFocus }
                            .safeFocusRestorer(),
                        contentPadding = PaddingValues(start = Design.SafeH, end = Design.SafeH, top = 16.dp, bottom = 56.dp),
                        horizontalArrangement = Arrangement.spacedBy(Design.CardGap),
                        verticalArrangement = Arrangement.spacedBy(32.dp),
                    ) {
                        items(state.items, key = { it.id }) { item ->
                            ContentCard(
                                title = item.title,
                                image = item.image,
                                meta = listOfNotNull(addedLabel(item.addedAt, now), item.rating.ratingLabel()?.let { "★ $it" })
                                    .joinToString(" • ")
                                    .ifEmpty { null },
                                indicator = catalogIndicator(item, sourceId, progress, policy),
                                isFavorite = sourceId != null && FavoriteKey(sourceId, item.type, item.id) in favorites,
                                onClick = {
                                    vm.onItemFocused(item)
                                    onOpen(item)
                                },
                                onLongClick = { openMenu(item) },
                                onFocused = { vm.onItemFocused(item) },
                                modifier = if (item.id == focusTargetId) Modifier.focusRequester(itemFocus) else Modifier,
                            )
                        }
                    }
                }
            }
        }
        // Retrait de l'historique : information brève avec « Annuler » ; le focus reste sur l'affiche voisine (il ne passe
        // à « Annuler » que si la liste est devenue vide et qu'il n'y a plus rien d'autre à focaliser).
        UndoBanner(
            offer = undo,
            onFinished = { undo = null },
            takeFocus = isHistory && state.items.isEmpty() && !state.itemsLoading,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Design.SafeV),
        )
    }

    // L'affiche focalisée a disparu (actualisation du catalogue, retrait de l'historique) ou le menu est fermé : le focus
    // passe à son voisin, ou revient sur l'affiche d'origine. Sur une liste vide, « Annuler » (s'il est affiché) le garde ;
    // sinon il retombe sur les puces de tri.
    LaunchedEffect(refocus) {
        if (refocus > 0 && !itemFocus.requestFocusWhenReady() && undo == null) chipsFocus.requestFocusWhenReady()
    }
    // Liste d'historique vide et information « Annuler » terminée : le focus n'est jamais nulle part.
    LaunchedEffect(undo == null, state.items.isEmpty(), state.itemsLoading, state.loading) {
        if (isHistory && undo == null && state.items.isEmpty() && !state.itemsLoading && !state.loading) {
            chipsFocus.requestFocusWhenReady()
        }
    }

    ContentContextMenu(
        state = menu,
        favoriteKeys = favorites,
        onSetFavorite = { item, favorite -> container.library.setFavorite(item, favorite) },
        onRemoveFromHistory = { target ->
            val key = target.history ?: return@ContentContextMenu
            vm.onHistoryEntryRemoved()
            container.library.removeFromHistory(key)
            undo = UndoOffer(historyRemovedMessage) {
                vm.onHistoryEntryRestored(key.contentId)
                container.library.restoreToHistory(key)
            }
        },
        onClosed = { _, outcome ->
            // L'affiche d'origine garde le focus, sauf si elle vient de quitter la liste (le voisin le reçoit alors).
            if (outcome != MenuOutcome.HISTORY_REMOVED) vm.requestRefocus()
        },
    )
}

@Composable
private fun SortChip(label: Int, order: ItemOrder, current: ItemOrder, onSelect: (ItemOrder) -> Unit, modifier: Modifier = Modifier) {
    FilterChip(stringResource(label), selected = order == current, onClick = { onSelect(order) }, modifier = modifier)
}

/** Nombre d'éléments restants avant la fin de la liste chargée à partir duquel la page suivante est demandée. */
private const val LOAD_AHEAD = 18




