package fr.swisaif.tayef.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.watchnext.ResumeOutcome
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.domain.session.FocusNeighbor
import fr.swisaif.tayef.ui.common.ContentContextMenu
import fr.swisaif.tayef.ui.common.ContentMenuState
import fr.swisaif.tayef.ui.common.ContentMenuTarget
import fr.swisaif.tayef.ui.common.FocusTarget
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.MenuOutcome
import fr.swisaif.tayef.ui.common.SyncBanner
import fr.swisaif.tayef.ui.common.UndoBanner
import fr.swisaif.tayef.ui.common.UndoOffer
import fr.swisaif.tayef.ui.common.focusTargetFor
import fr.swisaif.tayef.ui.common.formatDuration
import fr.swisaif.tayef.ui.common.safeFocusRestorer
import fr.swisaif.tayef.ui.design.ContentCard
import fr.swisaif.tayef.ui.design.RowTitle
import fr.swisaif.tayef.ui.design.SectionTile
import fr.swisaif.tayef.ui.design.TayefScreen
import fr.swisaif.tayef.ui.design.TayefTopBar
import fr.swisaif.tayef.ui.navigation.PlayAction
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Design
import fr.swisaif.tayef.ui.theme.TayefType
import kotlinx.coroutines.launch

private class TileSpec(val type: ContentType, val section: String, val title: Int, val subtitle: Int, val accent: Color, val icon: Int)

/** Rangées de l'Accueil qui ouvrent un menu d'appui long : l'historique (« Continuer la lecture ») et les favoris. */
private enum class HomeRow { HISTORY, FAVORITES }

/**
 * Focus à rendre après une action sur une carte : [want] est la carte à focaliser (`null` : la rangée est vide, le focus
 * retourne aux tuiles), [absent] la carte retirée dont la disparition de la rangée est attendue d'abord.
 */
private data class PendingFocus(val row: HomeRow, val want: String?, val absent: String?)

/**
 * Ligne d'information d'une carte « Continuer la lecture » : « Reprendre à 12:30 » pour un film ; pour une série,
 * « S1 É3 · Reprendre à 12:30 » (épisode commencé) ou « S1 É4 · Épisode suivant » (épisode jamais commencé).
 */
@Composable
private fun continueMeta(card: HomeCard): String? {
    val resumeAt = card.indicator?.positionMs?.takeIf { it > 0 }?.let { stringResource(R.string.resume_at, formatDuration(it)) }
    val label = card.episodeLabel ?: return resumeAt
    val season = label.season
    val episode = label.episode
    val episodePart = if (season != null && season >= 0 && episode != null && episode > 0) {
        stringResource(R.string.player_season_episode_short, season, episode)
    } else {
        null
    }
    val statePart = if (label.isNext) stringResource(R.string.player_next_episode) else resumeAt
    val parts = listOfNotNull(episodePart, statePart)
    return if (parts.isEmpty()) null else parts.joinToString(stringResource(R.string.meta_separator))
}

private val Tiles = listOf(
    TileSpec(ContentType.LIVE, "LIVE", R.string.nav_live, R.string.tile_live_subtitle, AppColors.Marquee, R.drawable.ic_tayef_live),
    TileSpec(ContentType.SERIES, "SERIES", R.string.nav_series, R.string.tile_series_subtitle, AppColors.Violet, R.drawable.ic_tayef_series),
    TileSpec(ContentType.MOVIE, "MOVIES", R.string.nav_movies, R.string.tile_movies_subtitle, AppColors.Success, R.drawable.ic_tayef_movies),
)

/**
 * Accueil (maquettes v3 `02` et `03`) : barre supérieure, signature en titre, trois tuiles LIVE · SÉRIES · FILMS, puis les
 * rangées « Continuer la lecture » et « Favoris » (seulement si elles ne sont pas vides, remplies au fur et à mesure).
 * Aucun menu latéral : la navigation se fait par les tuiles, Recherche et Réglages.
 */
@Composable
fun HomeScreen(
    container: AppContainer,
    onOpenSection: (ContentType) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onOpen: (CatalogItem) -> Unit,
    onPlay: PlayAction,
    onResume: (ResumeOutcome.Play) -> Unit,
    onEditSource: () -> Unit,
) {
    val vm: HomeViewModel = viewModel(key = "home") {
        HomeViewModel(
            container.repository, container.favoriteItems, container.progressByKey, container.watchedPolicy, container.hiddenHistory,
            container.homeTileArt, container.expiryReminder,
        )
    }
    val continueCards by vm.continueCards.collectAsStateWithLifecycle()
    val favoriteCards by vm.favoriteCards.collectAsStateWithLifecycle()
    val tileArt by vm.tileArt.collectAsStateWithLifecycle()
    val expiryNotice by vm.expiryNotice.collectAsStateWithLifecycle()
    val favoriteKeys by container.favoriteKeys.collectAsStateWithLifecycle()
    val sync by container.sync.state.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val sourceId = container.repository.sourceId

    // L'Accueil est la racine : aucun niveau de section à restaurer ni à publier.
    LaunchedEffect(Unit) {
        container.sessionState.update { it.copy(section = null, path = emptyList(), scroll = emptyList(), focusKey = null, selected = null) }
    }

    // Focus initial : la dernière section utilisée, sinon LIVE.
    val tileFocus = remember { List(Tiles.size) { FocusRequester() } }
    val initial = Tiles.indexOfFirst { it.section == container.lastSectionName }.coerceAtLeast(0)
    InitialFocus(true, tileFocus[initial])

    // Menu d'appui long (historique, favoris) : focus restauré sur la carte d'origine, ou passé à sa voisine si elle quitte la rangée.
    val menu = remember { ContentMenuState() }
    val rowFocus = remember { HomeRow.entries.associateWith { FocusTarget<String>() } }
    var pendingFocus by remember { mutableStateOf<PendingFocus?>(null) }
    var undo by remember { mutableStateOf<UndoOffer?>(null) }
    val historyRemovedMessage = stringResource(R.string.history_removed_message)

    fun cardsOf(row: HomeRow): List<HomeCard> = if (row == HomeRow.HISTORY) continueCards else favoriteCards

    fun openMenu(row: HomeRow, card: HomeCard) {
        val source = sourceId ?: return
        val target = ContentMenuTarget(
            favorite = FavoriteItem(card.type, card.id, card.title, card.image, card.extension, source),
            history = if (row == HomeRow.HISTORY) HistoryKey(source, card.type, card.id) else null,
        )
        if (menu.open(target)) {
            rowFocus.getValue(row).key = card.key
            pendingFocus = null
        }
    }

    /** La carte [removed] quitte sa rangée : le focus passe à sa voisine, ou aux tuiles si la rangée se vide. */
    fun focusNeighbor(row: HomeRow, removed: String) {
        val keys = cardsOf(row).map { it.key }
        val neighbor = FocusNeighbor.nearest(keys, keys.filter { it != removed }, removed)?.takeIf { it != removed }
        pendingFocus = PendingFocus(row, want = neighbor, absent = removed)
    }

    LaunchedEffect(pendingFocus, continueCards, favoriteCards) {
        val pending = pendingFocus ?: return@LaunchedEffect
        val keys = cardsOf(pending.row).map { it.key }
        if (pending.absent != null && pending.absent in keys) return@LaunchedEffect // le retrait n'est pas encore arrivé
        if (pending.want != null && pending.want !in keys) return@LaunchedEffect // la carte à focaliser n'est pas encore là
        pendingFocus = null
        if (pending.want == null) {
            runCatching { tileFocus[initial].requestFocus() }
        } else {
            val target = rowFocus.getValue(pending.row)
            target.key = pending.want
            target.request()
        }
    }

    TayefScreen {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
            item(key = "top") { TayefTopBar(onSearch = onSearch, onSettings = onSettings) }
            item(key = "title") {
                Text(
                    stringResource(R.string.app_tagline),
                    style = TayefType.Display,
                    color = AppColors.Text,
                    modifier = Modifier.padding(start = Design.SafeH, end = Design.SafeH, top = 78.dp),
                    maxLines = 1,
                )
            }
            item(key = "tiles") {
                Row(
                    Modifier.padding(horizontal = Design.SafeH, vertical = 17.dp),
                    horizontalArrangement = Arrangement.spacedBy(Design.TileGap),
                ) {
                    Tiles.forEachIndexed { index, tile ->
                        SectionTile(
                            title = stringResource(tile.title),
                            subtitle = stringResource(tile.subtitle),
                            accent = tile.accent,
                            icon = tile.icon,
                            images = tileArt[tile.type].orEmpty(),
                            logos = tile.type == ContentType.LIVE,
                            onClick = {
                                container.lastSectionName = tile.section
                                scope.launch { container.settings.setLastSection(tile.section) }
                                onOpenSection(tile.type)
                            },
                            modifier = Modifier.focusRequester(tileFocus[index]),
                        )
                    }
                }
            }
            // Ticket #96 : sous les tuiles, pour ne jamais décaler la tuile qui a le focus quand le rappel arrive.
            expiryNotice?.let { notice ->
                item(key = "expiry") {
                    ExpiryBanner(
                        notice = notice,
                        onDismiss = {
                            vm.dismissExpiryNotice()
                            runCatching { tileFocus[initial].requestFocus() }
                        },
                        modifier = Modifier.padding(start = Design.SafeH, end = Design.SafeH, top = 8.dp),
                    )
                }
            }
            if (continueCards.isNotEmpty()) {
                item(key = "continue") {
                    Spacer(Modifier.height(78.dp))
                    RowTitle(stringResource(R.string.continue_watching))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Design.SafeH, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(Design.CardGap),
                        verticalAlignment = Alignment.Top,
                    ) {
                        items(continueCards, key = { it.key }) { card ->
                            ContentCard(
                                title = card.title,
                                image = card.image,
                                meta = continueMeta(card),
                                indicator = card.indicator,
                                isFavorite = sourceId != null && FavoriteKey(sourceId, card.type, card.id) in favoriteKeys,
                                // Ticket #57 : lecture directe ; la fiche reste accessible par l'appui long (« Voir la fiche »).
                                onClick = { card.resume?.let(onResume) ?: onOpen(card.toCatalogItem()) },
                                onLongClick = { openMenu(HomeRow.HISTORY, card) },
                                modifier = Modifier.focusTargetFor(rowFocus.getValue(HomeRow.HISTORY), card.key),
                            )
                        }
                    }
                }
            }
            if (favoriteCards.isNotEmpty()) {
                item(key = "favorites") {
                    Spacer(Modifier.height(40.dp))
                    RowTitle(stringResource(R.string.section_favorites))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Design.SafeH, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(Design.CardGap),
                        verticalAlignment = Alignment.Top,
                    ) {
                        items(favoriteCards, key = { it.key }) { card ->
                            ContentCard(
                                title = card.title,
                                image = card.image,
                                isFavorite = true,
                                onClick = {
                                    if (card.type == ContentType.LIVE) {
                                        onPlay(listOf(container.repository.liveItem(card.id, card.title, card.image)), 0, true, 0L)
                                    } else {
                                        onOpen(card.toCatalogItem())
                                    }
                                },
                                onLongClick = { openMenu(HomeRow.FAVORITES, card) },
                                modifier = Modifier.focusTargetFor(rowFocus.getValue(HomeRow.FAVORITES), card.key),
                            )
                        }
                    }
                }
            }
        }
        // Information discrète d'actualisation : ne prend jamais le focus d'elle-même (maître 3.17).
        SyncBanner(
            state = sync,
            onRetry = { container.sync.request(RefreshReason.USER_RETRY) },
            onEditSource = onEditSource,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = Design.SafeH, bottom = Design.SafeV),
        )
        // Retrait de l'historique : information brève avec « Annuler » ; le focus reste sur la carte voisine.
        UndoBanner(
            offer = undo,
            onFinished = { undo = null },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Design.SafeV),
        )
    }

    ContentContextMenu(
        state = menu,
        favoriteKeys = favoriteKeys,
        onSetFavorite = { item, favorite -> container.library.setFavorite(item, favorite) },
        onOpenDetail = { target ->
            val item = target.favorite
            onOpen(CatalogItem(id = item.id, title = item.title, image = item.image, type = item.type, extension = item.extension))
        },
        onRemoveFromHistory = { target ->
            val key = target.history ?: return@ContentContextMenu
            container.library.removeFromHistory(key)
            val card = "${key.type.name}:${key.contentId}"
            undo = UndoOffer(historyRemovedMessage) {
                container.library.restoreToHistory(key)
                // L'entrée rétablie reparaît dans la rangée : le focus la rejoint dès qu'elle y est.
                pendingFocus = PendingFocus(HomeRow.HISTORY, want = card, absent = null)
            }
        },
        onClosed = { target, outcome ->
            val row = if (target.history != null) HomeRow.HISTORY else HomeRow.FAVORITES
            val card = "${target.favorite.type.name}:${target.favorite.id}"
            when {
                outcome == MenuOutcome.HISTORY_REMOVED -> focusNeighbor(HomeRow.HISTORY, card)
                outcome == MenuOutcome.FAVORITE_REMOVED && row == HomeRow.FAVORITES -> focusNeighbor(HomeRow.FAVORITES, card)
                else -> pendingFocus = PendingFocus(row, want = card, absent = null)
            }
        },
    )
}

