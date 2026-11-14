package fr.swisaif.tayef.ui.favorites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.SessionStore
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.ui.common.ContentRow
import fr.swisaif.tayef.ui.common.EmptyHint
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.LoadingBox
import fr.swisaif.tayef.ui.common.LogoCard
import fr.swisaif.tayef.ui.common.PosterCard
import fr.swisaif.tayef.ui.common.SectionTitle
import fr.swisaif.tayef.ui.common.catalogIndicator
import fr.swisaif.tayef.ui.navigation.PlayAction
import fr.swisaif.tayef.ui.theme.Dimens
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class FavoritesViewModel(
    private val repository: XtreamRepository,
    private val session: SessionStore,
) : ViewModel() {

    /** null tant que la lecture du stockage n'est pas terminée. */
    val favorites: StateFlow<List<FavoriteItem>?> =
        session.favorites.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun remove(item: FavoriteItem) {
        viewModelScope.launch { session.toggleFavorite(item) }
    }

    fun liveItems(list: List<FavoriteItem>): List<PlayItem> =
        list.map { repository.liveItem(it.id, it.title, it.image) }
}

@Composable
fun FavoritesScreen(container: AppContainer, onOpen: (CatalogItem) -> Unit, onPlay: PlayAction) {
    val vm: FavoritesViewModel = viewModel(key = "favorites") { FavoritesViewModel(container.repository, container.session) }
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val progress by container.progressByKey.collectAsStateWithLifecycle()
    val policy by container.watchedPolicy.collectAsStateWithLifecycle()
    val sourceId = container.repository.sourceId
    val firstFocus = remember { FocusRequester() }
    val list = favorites

    // Le contexte publié doit être celui des favoris à chaque affichage de la section.
    LaunchedEffect(Unit) {
        container.sessionState.update { it.copy(section = "FAVORITES", path = emptyList(), scroll = emptyList(), focusKey = null, selected = null) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = Dimens.ContentStart, end = Dimens.SafeH, top = Dimens.SafeV),
    ) {
        SectionTitle("Favoris")
        when {
            list == null -> LoadingBox()
            list.isEmpty() -> EmptyHint(
                "Aucun favori pour l’instant. Fais un appui long sur OK sur une chaîne, " +
                    "un film ou une série pour l’ajouter ici.",
            )
            else -> {
                InitialFocus(true, firstFocus)
                val live = list.filter { it.type == ContentType.LIVE }
                val movies = list.filter { it.type == ContentType.MOVIE }
                val series = list.filter { it.type == ContentType.SERIES }
                val firstRow = when {
                    live.isNotEmpty() -> ContentType.LIVE
                    movies.isNotEmpty() -> ContentType.MOVIE
                    else -> ContentType.SERIES
                }
                fun focusFor(type: ContentType, index: Int): Modifier =
                    if (type == firstRow && index == 0) Modifier.focusRequester(firstFocus) else Modifier

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                    contentPadding = PaddingValues(bottom = 40.dp),
                ) {
                    if (live.isNotEmpty()) {
                        item(key = "live") {
                            ContentRow("Chaînes", live.size) {
                                itemsIndexed(live, key = { _, f -> f.key }) { index, fav ->
                                    LogoCard(
                                        title = fav.title,
                                        image = fav.image,
                                        onClick = { onPlay(vm.liveItems(live), index, true, 0L) },
                                        onLongClick = { vm.remove(fav) },
                                        cardModifier = focusFor(ContentType.LIVE, index),
                                    )
                                }
                            }
                        }
                    }
                    if (movies.isNotEmpty()) {
                        item(key = "movies") {
                            ContentRow("Films", movies.size) {
                                itemsIndexed(movies, key = { _, f -> f.key }) { index, fav ->
                                    PosterCard(
                                        title = fav.title,
                                        image = fav.image,
                                        onClick = { onOpen(fav.toCatalogItem()) },
                                        onLongClick = { vm.remove(fav) },
                                        isFavorite = true,
                                        indicator = catalogIndicator(fav.toCatalogItem(), sourceId, progress, policy),
                                        modifier = Modifier.width(116.dp),
                                        cardModifier = focusFor(ContentType.MOVIE, index),
                                    )
                                }
                            }
                        }
                    }
                    if (series.isNotEmpty()) {
                        item(key = "series") {
                            ContentRow("Séries", series.size) {
                                itemsIndexed(series, key = { _, f -> f.key }) { index, fav ->
                                    PosterCard(
                                        title = fav.title,
                                        image = fav.image,
                                        onClick = { onOpen(fav.toCatalogItem()) },
                                        onLongClick = { vm.remove(fav) },
                                        isFavorite = true,
                                        indicator = catalogIndicator(fav.toCatalogItem(), sourceId, progress, policy),
                                        modifier = Modifier.width(116.dp),
                                        cardModifier = focusFor(ContentType.SERIES, index),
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
