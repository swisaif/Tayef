package fr.swisaif.tayef.ui.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ratingLabel
import fr.swisaif.tayef.ui.common.CategoryList
import fr.swisaif.tayef.ui.common.EmptyHint
import fr.swisaif.tayef.ui.common.ErrorBox
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.LoadingBox
import fr.swisaif.tayef.ui.common.PosterCard
import fr.swisaif.tayef.ui.common.SectionTitle
import fr.swisaif.tayef.ui.common.safeFocusRestorer
import fr.swisaif.tayef.ui.common.addedLabel
import fr.swisaif.tayef.ui.common.catalogIndicator
import fr.swisaif.tayef.ui.theme.Dimens

@Composable
fun CatalogScreen(container: AppContainer, type: ContentType, onOpen: (CatalogItem) -> Unit) {
    val vm: CatalogViewModel = viewModel(key = "catalog_${type.name}") {
        CatalogViewModel(
            container.repository,
            container.session,
            container.sessionState,
            type,
            container.progressByKey,
            { container.watchedPolicy.value },
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val favorites by vm.favoriteKeys.collectAsStateWithLifecycle()
    val progress by container.progressByKey.collectAsStateWithLifecycle()
    val policy by container.watchedPolicy.collectAsStateWithLifecycle()
    val refocus by vm.refocus.collectAsStateWithLifecycle()
    val sourceId = container.repository.sourceId
    val now = remember { container.clock.nowMs() }

    // Au retour du lecteur, le regroupement « Reprendre » se met à jour sans toucher au reste de l'écran.
    LaunchedEffect(progress) { vm.onProgressChanged() }
    // Le contexte publié doit être celui de cette section à chaque affichage.
    LaunchedEffect(Unit) { vm.publishContext() }

    val itemFocus = remember { FocusRequester() }
    val categoryFocus = remember { FocusRequester() }
    val title = if (type == ContentType.MOVIE) "Films" else "Séries"
    val error = state.error

    when {
        state.loading -> LoadingBox()
        error != null -> ErrorBox(error, vm::load)
        state.categories.isEmpty() -> EmptyHint("Aucune catégorie disponible sur ce compte.")
        else -> {
            val restoreId = vm.lastFocusedId?.takeIf { id -> state.items.any { it.id == id } }
            InitialFocus(!state.itemsLoading, itemFocus, categoryFocus)

            Row(
                Modifier
                    .fillMaxSize()
                    .padding(start = Dimens.ContentStart, end = Dimens.SafeH, top = Dimens.SafeV),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(Modifier.width(220.dp).fillMaxHeight().padding(bottom = Dimens.SafeV)) {
                    SectionTitle(title)
                    CategoryList(
                        categories = state.categories,
                        selectedId = state.selectedId,
                        onSelect = vm::select,
                        modifier = Modifier.weight(1f),
                        focusRequester = categoryFocus,
                    )
                }

                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val categoryRow = state.categories.firstOrNull { it.id == state.selectedId }
                    SectionTitle(
                        categoryRow?.labelRes?.let { stringResource(it) } ?: categoryRow?.name.orEmpty(),
                        trailing = if (state.items.isNotEmpty()) "${state.items.size} titres" else null,
                    )
                    val itemsError = state.itemsError
                    when {
                        state.itemsLoading -> LoadingBox()
                        itemsError != null -> ErrorBox(itemsError, vm::retryItems)
                        state.items.isEmpty() -> EmptyHint("Rien dans cette catégorie pour l’instant.")
                        else -> {
                            val initialScroll = remember(state.selectedId) { vm.takePendingScroll(state.selectedId) }
                            val gridState = rememberSaveable(state.selectedId, saver = LazyGridState.Saver) {
                                initialScroll?.let { LazyGridState(it.firstVisibleIndex, it.offsetPx) } ?: LazyGridState()
                            }
                            LaunchedEffect(gridState) {
                                snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
                                    .collect { (index, offset) -> vm.onScrolled(index, offset) }
                            }
                            // L'affiche focalisée a disparu pendant une actualisation : le focus passe à son voisin.
                            LaunchedEffect(refocus) {
                                if (refocus > 0) {
                                    withFrameNanos { }
                                    runCatching { itemFocus.requestFocus() }
                                }
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(112.dp),
                                state = gridState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onFocusChanged { vm.gridFocused = it.hasFocus }
                                    .safeFocusRestorer(),
                                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 40.dp),
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                                verticalArrangement = Arrangement.spacedBy(22.dp),
                            ) {
                                items(state.items, key = { it.id }) { item ->
                                    PosterCard(
                                        title = item.title,
                                        image = item.image,
                                        rating = item.rating.ratingLabel(),
                                        isFavorite = item.favoriteKey in favorites,
                                        indicator = catalogIndicator(item, sourceId, progress, policy),
                                        subtitle = addedLabel(item.addedAt, now),
                                        onClick = {
                                            vm.onItemFocused(item)
                                            onOpen(item)
                                        },
                                        onLongClick = { vm.toggleFavorite(item) },
                                        onFocused = { vm.onItemFocused(item) },
                                        cardModifier = if (item.id == restoreId) Modifier.focusRequester(itemFocus) else Modifier,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
