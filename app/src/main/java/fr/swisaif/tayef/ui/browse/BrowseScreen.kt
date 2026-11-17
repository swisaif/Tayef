package fr.swisaif.tayef.ui.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.data.LiveStream
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.ratingLabel
import fr.swisaif.tayef.domain.catalog.BrowseFamily
import fr.swisaif.tayef.domain.catalog.DisplayTitle
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.catalog.ImagePrefetchWindow
import fr.swisaif.tayef.domain.catalog.Subset
import fr.swisaif.tayef.domain.history.WatchHistory
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.ui.common.ContentContextMenu
import fr.swisaif.tayef.ui.common.ContentMenuState
import fr.swisaif.tayef.ui.common.ContentMenuTarget
import fr.swisaif.tayef.ui.common.FavoriteBadge
import fr.swisaif.tayef.ui.common.OpeningFocus
import fr.swisaif.tayef.ui.common.ParentalUnlockDialog
import fr.swisaif.tayef.ui.common.RemoteImage
import fr.swisaif.tayef.ui.common.addedLabel
import fr.swisaif.tayef.ui.common.catalogIndicator
import fr.swisaif.tayef.ui.common.openingTarget
import fr.swisaif.tayef.ui.common.rememberImagePrefetcher
import fr.swisaif.tayef.ui.common.requestFocusWhenReady
import fr.swisaif.tayef.ui.common.safeFocusRestorer
import fr.swisaif.tayef.ui.common.trackUserKeys
import fr.swisaif.tayef.ui.design.Breadcrumb
import fr.swisaif.tayef.ui.design.ContentCard
import fr.swisaif.tayef.ui.design.DesignButton
import fr.swisaif.tayef.ui.design.Gap
import fr.swisaif.tayef.ui.design.StateError
import fr.swisaif.tayef.ui.design.StateLoading
import fr.swisaif.tayef.ui.design.StateMessage
import fr.swisaif.tayef.ui.design.SyncingHint
import fr.swisaif.tayef.ui.design.TayefScreen
import fr.swisaif.tayef.ui.design.TayefTopBar
import fr.swisaif.tayef.ui.live.ChannelPreview
import fr.swisaif.tayef.ui.navigation.PlayAction
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Design
import fr.swisaif.tayef.ui.theme.TayefType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

/**
 * Catalogue par grands groupes (Direct, ou Films et Séries) : fil d'Ariane, raccourcis principaux côte à côte, barre
 * Rechercher · Filtres · Favoris, filtres actifs, puis **directement les contenus** du groupe (grille d'affiches, ou liste de
 * chaînes avec le programme de la chaîne survolée). Aucun dossier ni sous-niveau : les subdivisions sont des filtres.
 *
 * @param groupKey groupe à présélectionner (raccourci de la tuile d'accueil), ou `null` pour le raccourci correspondant à [type].
 * @param onSearch recherche : `(type, groupe)` pour une recherche dans le groupe courant, `(null, null)` pour tout le catalogue.
 */
@Composable
fun BrowseScreen(
    container: AppContainer,
    type: ContentType,
    groupKey: String?,
    onOpen: (CatalogItem) -> Unit,
    onPlay: PlayAction,
    onSearch: (ContentType?, String?) -> Unit,
    onSettings: () -> Unit,
    onOpenResume: (ContentType) -> Unit,
) {
    val family = BrowseFamily.of(type)
    val vm: BrowseViewModel = viewModel(key = "browse_${type.name}_${groupKey.orEmpty()}") {
        BrowseViewModel(
            repository = container.repository,
            sessionState = container.sessionState,
            favoriteItems = container.favoriteItems,
            recentIds = container.repository.sourceIdFlow.flatMapLatest { id ->
                if (id == null) flowOf(emptyList()) else container.recentChannels.observe(id)
            },
            syncState = container.sync.state,
            retrySection = { section -> container.sync.request(RefreshReason.USER_RETRY, priority = section, only = section) },
            family = family,
            initialType = type,
            initialGroupKey = groupKey,
            sourceOrderTypes = container.settings.sourceOrderTypes,
            saveSourceOrder = container.settings::setSourceOrder,
            catchUpIds = container.repository.updates(ContentType.LIVE)
                .mapLatest { attempt { container.repository.catchUpChannelIds() }.getOrDefault(emptySet()) }
                .flowOn(Dispatchers.IO),
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val total by vm.total.collectAsStateWithLifecycle()
    val items = vm.items.collectAsLazyPagingItems()
    val favorites by container.favoriteKeys.collectAsStateWithLifecycle()
    val progress by container.progressByKey.collectAsStateWithLifecycle()
    val hidden by container.hiddenHistory.collectAsStateWithLifecycle()
    val policy by container.watchedPolicy.collectAsStateWithLifecycle()
    val refocus by vm.refocus.collectAsStateWithLifecycle()
    val groupsMode by vm.groupsMode.collectAsStateWithLifecycle()
    val groupCovers by vm.groupCovers.collectAsStateWithLifecycle()
    val sourceId = container.repository.sourceId
    val scope = rememberCoroutineScope()
    val now = remember { container.clock.nowMs() }

    val group = state.group
    val groupType = group?.id?.type ?: type
    val live = groupType == ContentType.LIVE

    LaunchedEffect(Unit) { vm.publishContext() }

    val contentFocus = remember { FocusRequester() }
    val filtersFocus = remember { FocusRequester() }
    val carouselFocus = remember { FocusRequester() }
    var filtersOpen by remember { mutableStateOf(false) }
    // Ticket #86 : saisie du code pour afficher les catégories verrouillées pendant la session.
    var unlockOpen by remember { mutableStateOf(false) }
    // Ticket #67 : une sous-catégorie choisie ferme le panneau ; le focus va alors au premier contenu filtré.
    var filterPicks by remember { mutableIntStateOf(0) }

    // Focus d'ouverture (tickets #4, #42, #47), une garde par changement de mode (ouverture, OK sur une carte, Retour) : le
    // carrousel en mode groupes, sinon le dernier contenu survolé (ou le premier), sinon « Filtres » si le groupe est vide.
    // Le focus qui retombe ensuite sur « Rechercher » (liste remplacée, écran précédent qui part) est ramené sur la cible,
    // jamais après le premier appui de l'utilisateur. Les lectures ci-dessous sont des états Compose : un
    // `snapshotFlow { vm.state.value… }` ne se réévalue jamais (StateFlow), le carrousel ne recevait donc pas le focus.
    val opening = remember { OpeningFocus() }
    BrowseOpeningFocus(
        opening = opening,
        groupsMode = groupsMode,
        refocusKey = filterPicks,
        carouselReady = { state.shortcuts.isNotEmpty() },
        content = { contentReadiness(state, items) },
        carouselFocus = carouselFocus,
        contentFocus = contentFocus,
        filtersFocus = filtersFocus,
    )

    val menu = remember { ContentMenuState() }
    var variantsFor by remember { mutableStateOf<CatalogItem?>(null) }
    // Retour depuis les contenus : le carrousel revient sur le groupe ouvert (les fenêtres ouvertes se ferment d'abord).
    BackHandler(enabled = !groupsMode && !filtersOpen && variantsFor == null) { vm.showGroups() }

    // Contenu qui porte le demandeur de focus : le dernier survolé s'il est chargé, sinon le premier.

    val resumeCount = remember(progress, hidden, policy, sourceId, groupType) {
        if (sourceId == null || groupType == ContentType.LIVE) {
            0
        } else {
            WatchHistory.entries(sourceId, progress.values, policy, hidden).count { it.type == groupType }
        }
    }

    fun openMenu(item: CatalogItem) {
        val source = sourceId ?: return
        menu.open(ContentMenuTarget(favorite = FavoriteItem(item.type, item.id, item.title, item.image, item.extension, sourceId = source)))
    }

    TayefScreen {
        Column(Modifier.fillMaxSize().trackUserKeys(opening)) {
            TayefTopBar(onSearch = { onSearch(null, null) }, onSettings = onSettings)
            Gap(20)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Breadcrumb(
                        listOfNotNull(
                            stringResource(R.string.breadcrumb_home),
                            stringResource(sectionLabelRes(groupType)),
                            // Carrousel affiché : aucun groupe dans le fil (ce ne serait pas forcément celui au centre, #26).
                            group?.takeUnless { groupsMode }?.let { stringResource(groupLabelRes(it.id)) },
                        ),
                    )
                }
                if (state.syncing) SyncingHint()
            }
            if (groupsMode) {
                Box(Modifier.weight(1f).fillMaxWidth().openingTarget(opening), contentAlignment = Alignment.Center) {
                    val error = state.error
                    when {
                        state.loading && state.shortcuts.isEmpty() -> StateLoading()
                        error != null && state.shortcuts.isEmpty() -> StateError(error, onRetry = vm::retry)
                        state.shortcuts.isEmpty() -> StateMessage(stringResource(R.string.browse_no_groups))
                        else -> GroupCarousel(
                            shortcuts = state.shortcuts,
                            current = state.selection.group,
                            covers = groupCovers,
                            onOpen = vm::openGroup,
                            focusRequester = carouselFocus,
                        )
                    }
                }
                return@Column
            }
            Gap(12)
            BrowseToolbar(
                selection = state.selection,
                group = group,
                scopeLabel = state.selection.group?.let { stringResource(groupLabelRes(it)) } ?: stringResource(sectionLabelRes(groupType)),
                live = live,
                resumeCount = resumeCount,
                onSearch = { onSearch(groupType, state.selection.group?.key) },
                onOpenFilters = { filtersOpen = true },
                onToggleSubset = vm::toggleSubset,
                onResume = { onOpenResume(groupType) },
                onReset = vm::resetFilters,
                filtersModifier = Modifier.focusRequester(filtersFocus).openingTarget(opening, OPENING_SLOT_FILTERS),
                orderChoice = state.orderChoice,
                hiddenCategories = state.hiddenCategories,
                onHiddenCategories = onSettings,
                lockedCategories = state.lockedCategories,
                onUnlock = { unlockOpen = true },
            )
            if (group?.id == GroupId.MOVIES_TOP_RATED) {
                // Ticket #6 : périmètre explicite, jamais présenté comme un classement universel.
                Text(
                    stringResource(R.string.movies_top_rated_scope),
                    style = TayefType.Label,
                    color = AppColors.TextMuted,
                    modifier = Modifier.padding(horizontal = Design.SafeH, vertical = 4.dp),
                )
            }
            Gap(8)
            ActiveFilters(selection = state.selection, group = group, sourceOrder = state.sourceOrder)
            if (state.sectionFailed) {
                Gap(8)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Design.SafeH),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Text(
                        stringResource(R.string.browse_section_failed),
                        style = TayefType.Label,
                        color = AppColors.TextMuted,
                        modifier = Modifier.weight(1f),
                    )
                    DesignButton(stringResource(R.string.retry), primary = false, onClick = vm::retry, modifier = Modifier.width(240.dp).height(56.dp), icon = R.drawable.ic_tayef_refresh)
                }
            }
            Gap(14)

            val error = state.error
            val refresh = items.loadState.refresh
            Box(Modifier.weight(1f).fillMaxWidth().openingTarget(opening)) {
                when {
                    state.loading -> StateLoading()
                    error != null -> StateError(error, onRetry = vm::retry)
                    state.empty -> StateMessage(stringResource(R.string.browse_no_groups))
                    group == null -> StateLoading()
                    refresh is LoadState.Error -> StateError(refresh.error.message ?: stringResource(R.string.retry), onRetry = { items.retry() })
                    items.itemCount == 0 && refresh is LoadState.Loading -> StateLoading()
                    items.itemCount == 0 -> StateMessage(
                        stringResource(
                            when (state.selection.subset) {
                                Subset.FAVORITES -> R.string.browse_filtered_favorites_empty
                                Subset.RECENT -> R.string.browse_filtered_recent_empty
                                Subset.CATCHUP -> R.string.browse_filtered_catchup_empty
                                Subset.ALL -> if (state.selection.isFiltered) R.string.browse_empty_filtered else R.string.empty_category
                            },
                        ),
                    )
                    live -> LiveList(
                        vm = vm,
                        items = items,
                        container = container,
                        favorites = favorites,
                        contentFocus = contentFocus,
                        total = total,
                        onPlayList = { list, start -> onPlay(list, start, true, 0L) },
                        onLongClick = ::openMenu,
                        onVariants = { variantsFor = it },
                    )
                    else -> PosterGrid(
                        vm = vm,
                        items = items,
                        favorites = favorites,
                        progress = progress,
                        sourceId = sourceId,
                        policy = policy,
                        now = now,
                        contentFocus = contentFocus,
                        onOpen = onOpen,
                        onLongClick = ::openMenu,
                    )
                }
            }
        }
    }

    // Le contenu survolé a disparu (actualisation) ou une fenêtre est fermée : le focus revient sur le dernier contenu survolé.
    LaunchedEffect(refocus) {
        if (refocus > 0) contentFocus.requestFocusWhenReady()
    }

    if (unlockOpen) {
        ParentalUnlockDialog(container.parental) {
            unlockOpen = false
            scope.launch { filtersFocus.requestFocusWhenReady() }
        }
    }

    if (filtersOpen && group != null) {
        FilterPanel(
            group = group,
            selection = state.selection,
            onToggle = vm::toggleOption,
            onClear = vm::clearDimension,
            onReset = vm::resetFilters,
            sourceOrder = state.sourceOrder.takeIf { state.orderChoice },
            onSourceOrder = vm::setSourceOrder,
            onDismiss = {
                filtersOpen = false
                scope.launch { filtersFocus.requestFocusWhenReady() }
            },
            onPicked = {
                filtersOpen = false
                filterPicks++
            },
        )
    }

    ContentContextMenu(
        state = menu,
        favoriteKeys = favorites,
        onSetFavorite = { item, favorite -> container.library.setFavorite(item, favorite) },
        onClosed = { _, _ -> vm.requestRefocus() },
    )

    variantsFor?.let { channel ->
        var variants by remember(channel.id) { mutableStateOf<List<CatalogItem>?>(null) }
        LaunchedEffect(channel.id) {
            variants = attempt { container.repository.channelVariants(channel.id) }.getOrNull()
        }
        VariantsDialog(
            channelName = channel.title,
            variants = variants,
            onPlay = { variant ->
                variantsFor = null
                val loaded = items.itemSnapshotList.items
                val start = loaded.indexOfFirst { it.id == channel.id }.coerceAtLeast(0)
                val playlist = loaded.mapIndexed { index, c -> liveItemOf(container, if (index == start) variant else c, index) }
                onPlay(playlist, start, true, 0L)
            },
            onDismiss = {
                variantsFor = null
                vm.requestRefocus()
            },
        )
    }
}

private fun liveItemOf(container: AppContainer, channel: CatalogItem, index: Int): PlayItem =
    container.repository.liveItem(channel.id, channel.title, channel.image, channel.num?.toIntOrNull() ?: (index + 1))

// ------------------------------------------------------------ Films et séries

@Composable
private fun PosterGrid(
    vm: BrowseViewModel,
    items: LazyPagingItems<CatalogItem>,
    favorites: Set<FavoriteKey>,
    progress: Map<fr.swisaif.tayef.domain.progress.ProgressKey, fr.swisaif.tayef.domain.progress.ProgressRecord>,
    sourceId: String?,
    policy: fr.swisaif.tayef.domain.progress.WatchedPolicy,
    now: Long,
    contentFocus: FocusRequester,
    onOpen: (CatalogItem) -> Unit,
    onLongClick: (CatalogItem) -> Unit,
) {
    val focusTargetId = rememberFocusTargetId(vm, items)
    val state by vm.state.collectAsStateWithLifecycle()
    val selection = state.selection
    val initialScroll = remember(selection) { vm.takePendingScroll() }
    val gridState = rememberSaveable(selection.group, selection.options, selection.subset, saver = LazyGridState.Saver) {
        initialScroll?.let { LazyGridState(it.firstVisibleIndex, it.offsetPx) } ?: LazyGridState()
    }
    LaunchedEffect(gridState) {
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> vm.onScrolled(index, offset) }
    }
    // Ticket #11 : affiches de la portion suivante, dans le sens du défilement, parmi les pages déjà chargées (peek :
    // jamais de chargement de page déclenché ici, aucune seconde pagination).
    val prefetcher = rememberImagePrefetcher()
    LaunchedEffect(gridState, items) {
        var previousFirst: Int? = null
        snapshotFlow {
            val visible = gridState.layoutInfo.visibleItemsInfo
            Triple(visible.firstOrNull()?.index ?: -1, visible.lastOrNull()?.index ?: -1, items.itemCount)
        }.distinctUntilChanged().collect { (first, last, loaded) ->
            if (first < 0) return@collect
            val range = ImagePrefetchWindow.indices(first, last, previousFirst, loaded)
            previousFirst = first
            prefetcher.prefetch(range.mapNotNull { index -> items.peek(index)?.image })
        }
    }
    LazyVerticalGrid(
        columns = GridCells.FixedSize(Design.CardWidth),
        state = gridState,
        modifier = Modifier.fillMaxSize().safeFocusRestorer(),
        contentPadding = PaddingValues(start = Design.SafeH, end = Design.SafeH, top = 12.dp, bottom = 56.dp),
        horizontalArrangement = Arrangement.spacedBy(Design.CardGap),
        verticalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        // Ticket #53 : emplacements vides et affiches ont leur propre type, chacun recyclé avec les siens au défilement.
        items(count = items.itemCount, key = items.itemKey { it.id }, contentType = items.itemContentType { CARD_CONTENT }) { index ->
            val item = items[index]
            if (item == null) {
                // Emplacement d'une page pas encore chargée : jamais focalisable, même taille que la carte (aucun saut).
                Box(
                    Modifier
                        .width(Design.CardWidth)
                        .height(Design.CardHeight)
                        .clip(RoundedCornerShape(Design.RadiusLarge))
                        .background(AppColors.Panel),
                )
            } else {
                ContentCard(
                    title = item.title,
                    image = item.image,
                    meta = listOfNotNull(addedLabel(item.addedAt, now), item.rating.ratingLabel()?.let { "★ $it" })
                        .joinToString(" • ")
                        .ifEmpty { null },
                    indicator = catalogIndicator(item, sourceId, progress, policy),
                    isFavorite = sourceId != null && FavoriteKey(sourceId, item.type, item.id) in favorites,
                    onClick = {
                        vm.onItemFocused(item.id)
                        onOpen(item)
                    },
                    onLongClick = { onLongClick(item) },
                    onFocused = { vm.onItemFocused(item.id) },
                    modifier = if (item.id == focusTargetId) Modifier.focusRequester(contentFocus) else Modifier,
                )
            }
        }
    }
}

// ----------------------------------------------------------------------- Direct

@Composable
private fun LiveList(
    vm: BrowseViewModel,
    items: LazyPagingItems<CatalogItem>,
    container: AppContainer,
    favorites: Set<FavoriteKey>,
    contentFocus: FocusRequester,
    total: Int,
    onPlayList: (List<PlayItem>, Int) -> Unit,
    onLongClick: (CatalogItem) -> Unit,
    onVariants: (CatalogItem) -> Unit,
) {
    val focusTargetId = rememberFocusTargetId(vm, items)
    val state by vm.state.collectAsStateWithLifecycle()
    val focused by vm.focusedChannelState.collectAsStateWithLifecycle()
    val epg by vm.epg.collectAsStateWithLifecycle()
    val sourceId = container.repository.sourceId
    val selection = state.selection
    val initialScroll = remember(selection) { vm.takePendingScroll() }
    val listState = rememberSaveable(selection.group, selection.options, selection.subset, saver = LazyListState.Saver) {
        initialScroll?.let { LazyListState(it.firstVisibleIndex, it.offsetPx) } ?: LazyListState()
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> vm.onScrolled(index, offset) }
    }
    Row(
        Modifier.fillMaxSize().padding(start = Design.SafeH, end = Design.SafeH, bottom = Design.SafeV),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxHeight().safeFocusRestorer(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            items(count = items.itemCount, key = items.itemKey { it.id }, contentType = items.itemContentType { CHANNEL_CONTENT }) { index ->
                val channel = items[index]
                if (channel == null) {
                    Box(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(Design.RadiusMedium)).background(AppColors.Panel))
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        LiveChannelRow(
                            number = channel.num?.toIntOrNull() ?: (index + 1),
                            channel = channel,
                            isFavorite = sourceId != null && FavoriteKey(sourceId, ContentType.LIVE, channel.id) in favorites,
                            onClick = {
                                val loaded = items.itemSnapshotList.items
                                val start = loaded.indexOfFirst { it.id == channel.id }.coerceAtLeast(0)
                                onPlayList(loaded.mapIndexed { i, c -> liveItemOf(container, c, i) }, start)
                            },
                            onLongClick = { onLongClick(channel) },
                            onFocused = { vm.onChannelFocused(channel) },
                            modifier = Modifier
                                .weight(1f)
                                .then(if (channel.id == focusTargetId) Modifier.focusRequester(contentFocus) else Modifier),
                        )
                        if (channel.variantCount > 1) {
                            VersionsButton(channel.variantCount) { onVariants(channel) }
                        }
                    }
                }
            }
        }
        ChannelPreview(
            channel = focused?.let { LiveStream(num = it.num, name = it.title, streamId = it.id, icon = it.image, categoryId = it.categoryId) },
            epg = epg,
            modifier = Modifier.width(560.dp).fillMaxHeight(),
        )
    }
}

@Composable
private fun LiveChannelRow(
    number: Int,
    channel: CatalogItem,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Design.RadiusMedium)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.fillMaxWidth().height(96.dp).onFocusChanged { if (it.hasFocus) onFocused() },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = AppColors.Panel,
            contentColor = AppColors.Text,
            focusedContainerColor = AppColors.PanelHigh,
            focusedContentColor = AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(2.dp, AppColors.Outline), shape = shape),
            focusedBorder = Border(BorderStroke(Design.FocusStroke, AppColors.FocusRing), shape = shape),
        ),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Text(number.toString(), style = TayefType.Title, color = AppColors.TextDim, modifier = Modifier.width(72.dp), maxLines = 1)
            RemoteImage(
                url = channel.image,
                fallbackText = channel.title,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(width = 120.dp, height = 68.dp).clip(RoundedCornerShape(10.dp)),
            )
            Text(
                remember(channel.title) { DisplayTitle.of(channel.title) }.let { d -> listOf(d.text, d.badges.joinToString(" · ")).filter { it.isNotEmpty() }.joinToString("  ·  ") },
                style = TayefType.Title,
                color = AppColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // Ticket #146 : repère des chaînes qui annoncent un rattrapage (« Revoir » dans le menu d'appui long).
            channel.archiveDays?.let { days ->
                Text(
                    stringResource(R.string.live_catchup_badge, days),
                    style = MaterialTheme.typography.labelLarge,
                    color = AppColors.Marquee,
                    maxLines = 1,
                )
            }
            if (isFavorite) FavoriteBadge(size = 36.dp)
        }
    }
}

/** Accès aux versions d'une chaîne (« 3 versions ») : atteint avec ▶ depuis la ligne ; OK ouvre la liste des versions. */
@Composable
private fun VersionsButton(count: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Design.RadiusMedium)
    Surface(
        onClick = onClick,
        modifier = Modifier.height(96.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = AppColors.Panel,
            contentColor = AppColors.TextMuted,
            focusedContainerColor = AppColors.PanelHigh,
            focusedContentColor = AppColors.Text,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(2.dp, AppColors.Outline), shape = shape),
            focusedBorder = Border(BorderStroke(Design.FocusStroke, AppColors.FocusRing), shape = shape),
        ),
    ) {
        Box(Modifier.padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.channel_versions, count), style = TayefType.Label, maxLines = 1)
        }
    }
}

/**
 * Ce que le focus d'ouverture peut faire du contenu affiché (ticket #47). Reprend l'ordre de la zone de contenu : jamais de
 * focus tant que le chargement ou le remplacement de la liste n'est pas terminé (une liste périmée, affichée pendant qu'une
 * autre arrive, n'est pas une cible).
 */
internal fun contentReadiness(state: BrowseViewModel.UiState, items: LazyPagingItems<CatalogItem>): ContentReadiness {
    val refresh = items.loadState.refresh
    return when {
        state.loading -> ContentReadiness.LOADING
        state.error != null || state.empty -> ContentReadiness.EMPTY
        state.group == null -> ContentReadiness.LOADING
        refresh is LoadState.Error -> ContentReadiness.EMPTY
        refresh is LoadState.Loading -> ContentReadiness.LOADING
        items.itemSnapshotList.items.isNotEmpty() -> ContentReadiness.LOADED
        items.itemCount == 0 -> ContentReadiness.EMPTY
        else -> ContentReadiness.LOADING
    }
}

/**
 * Contenu qui porte le demandeur de focus : le dernier survolé s'il est chargé, sinon le premier. Lu dans la grille ou la
 * liste elle-même (ticket #53) : avant, la lecture au niveau de l'écran recomposait tout l'écran à chaque page chargée.
 */
@Composable
private fun rememberFocusTargetId(vm: BrowseViewModel, items: LazyPagingItems<CatalogItem>): String? {
    val loaded = items.itemSnapshotList.items
    val last = vm.lastFocusedId
    return remember(loaded, last) { last?.takeIf { id -> loaded.any { it.id == id } } ?: loaded.firstOrNull()?.id }
}

/** Types de contenu des listes paginées (ticket #53) : les emplacements vides (`null`) restent un type à part. */
private const val CARD_CONTENT = "card"
private const val CHANNEL_CONTENT = "channel"
