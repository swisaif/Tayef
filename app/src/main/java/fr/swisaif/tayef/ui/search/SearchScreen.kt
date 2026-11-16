package fr.swisaif.tayef.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import fr.swisaif.tayef.ui.design.DesignButton
import fr.swisaif.tayef.domain.search.VoiceQuery
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.speech.RecognizerIntent
import android.app.Activity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.data.LiveStream
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.SearchResults
import fr.swisaif.tayef.data.SearchScope
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.toUserMessage
import fr.swisaif.tayef.domain.catalog.CatalogLayoutBuilder
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.search.SearchHistory
import fr.swisaif.tayef.domain.search.SearchHistoryRepository
import fr.swisaif.tayef.ui.browse.groupLabelRes
import fr.swisaif.tayef.ui.common.ContentContextMenu
import fr.swisaif.tayef.ui.common.ContentMenuState
import fr.swisaif.tayef.ui.common.ContentMenuTarget
import fr.swisaif.tayef.ui.common.ContentRow
import fr.swisaif.tayef.ui.common.EmptyHint
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.LoadingBox
import fr.swisaif.tayef.ui.common.LogoCard
import fr.swisaif.tayef.ui.common.PosterCard
import fr.swisaif.tayef.ui.common.SectionTitle
import fr.swisaif.tayef.ui.common.TvKeyboard
import fr.swisaif.tayef.ui.common.TvTextField
import fr.swisaif.tayef.ui.common.catalogIndicator
import fr.swisaif.tayef.ui.common.requestFocusWhenReady
import fr.swisaif.tayef.ui.design.FilterChip
import fr.swisaif.tayef.ui.navigation.PlayAction
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Design
import fr.swisaif.tayef.ui.theme.Dimens
import fr.swisaif.tayef.ui.theme.TayefType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Étiquette de test du champ de saisie. */
const val SEARCH_FIELD_TAG = "search_field"

/** Bouton micro de la recherche vocale (ticket #95). */
const val VOICE_SEARCH_TAG = "search_voice"

/** Délai avant de lancer une recherche locale après la dernière frappe : peu de lectures, résultats vite à jour. */
const val SEARCH_DEBOUNCE_MS = 250L

/**
 * Recherche locale (index plein texte Room), instantanée et sans réseau :
 * - délai de [debounceMs] après la dernière frappe, saisies identiques ignorées, recherche obsolète annulée (`collectLatest`) :
 *   une ancienne réponse ne remplace jamais la recherche courante ;
 * - périmètre : « groupe courant » (depuis un écran de catalogue : [scopeType], [scopeGroup]) ou tout le catalogue ;
 * - une saisie de moins de deux caractères ne lance rien (jamais de recherche non bornée) ;
 * - aucun endpoint de recherche n'existe dans l'API Xtream : rien n'est complété en ligne ; la couverture dépend de
 *   l'actualisation des catalogues, signalée discrètement par [UiState.incomplete].
 *
 * Historique : les [SearchHistory.MAX_ENTRIES] dernières recherches **validées** (touche « Rechercher » du clavier, ou
 * ouverture d'un résultat issu de la recherche) sont enregistrées par source dans [history] ; jamais chaque caractère
 * saisi. Les écritures partent dans [scope] (portée applicative) : une recherche validée juste avant de quitter l'écran
 * n'est jamais perdue.
 */
class SearchViewModel(
    private val repository: XtreamRepository,
    private val scopeType: ContentType? = null,
    private val scopeGroup: GroupId? = null,
    private val debounceMs: Long = SEARCH_DEBOUNCE_MS,
    private val history: SearchHistoryRepository? = null,
    private val historyScope: CoroutineScope? = null,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = false,
        val searched: Boolean = false,
        val results: SearchResults = SearchResults(),
        val error: String? = null,
        /** Un catalogue interrogé n'a pas encore abouti à une actualisation complète : des résultats peuvent arriver. */
        val incomplete: Boolean = false,
    )

    var query by mutableStateOf("")
        private set

    /** Vrai : tout le catalogue ; faux : le groupe courant. Sans groupe connu, toujours tout le catalogue. */
    var wholeCatalog by mutableStateOf(scopeGroup == null)
        private set

    /** Le périmètre « groupe courant » est calculé (catégories locales connues) : le choix de périmètre est alors proposé. */
    var hasGroupScope by mutableStateOf(false)
        private set

    private var groupScope: SearchScope? = null

    /** Focus, défilement et résultat ouvert : restaurés au retour sur l'écran (voir [SearchScreenMemory]). */
    val memory = SearchScreenMemory()

    private val _state = MutableStateFlow(UiState())

    /**
     * État de la recherche. Il vit tant que le ViewModel vit : un retour sur l'écran après une longue absence (fiche,
     * lecteur) ne relance pas la requête et ne vide donc pas les résultats ni le focus qu'ils portent.
     */
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** Les recherches récentes de la source courante, la plus récente d'abord ; vide sans historique ni source. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val recentSearches: StateFlow<List<String>> = repository.sourceIdFlow
        .flatMapLatest { id -> if (id == null || history == null) flowOf(emptyList()) else history.observe(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Dernière recherche (au moins deux caractères) réellement lancée : c'est d'elle que sont issus les résultats affichés. */
    private var lastSearched: String = ""

    init {
        if (scopeType != null && scopeGroup != null) {
            viewModelScope.launch {
                groupScope = attempt { loadGroupScope(scopeType, scopeGroup) }.getOrNull()
                if (groupScope != null) {
                    hasGroupScope = true
                    wholeCatalog = false
                }
            }
        }
        viewModelScope.launch {
            snapshotFlow { Triple(query.trim(), wholeCatalog, hasGroupScope) }
                .debounce(debounceMs)
                .distinctUntilChanged()
                .collectLatest { (q, whole, _) -> search(q, whole) }
        }
    }

    private suspend fun loadGroupScope(type: ContentType, group: GroupId): SearchScope? {
        val categories = repository.localCategories(type)
        val counts = repository.localCategoryCounts(type)
        val layout = withContext(Dispatchers.Default) { CatalogLayoutBuilder.build(type, categories, counts) }
        return layout.group(group)?.let { SearchScope(type, it.scope) }
    }

    fun chooseWholeCatalog(whole: Boolean) {
        if (hasGroupScope) wholeCatalog = whole
    }

    /**
     * Recherche locale progressive : un résultat arrive dès qu'une section a répondu ; `loading` reste vrai jusqu'à la
     * dernière. Les résultats précédents restent affichés tant que la nouvelle requête n'en a pas produit : la liste (et le
     * focus qu'elle porte) ne disparaît pas derrière un écran de chargement.
     */
    private suspend fun search(q: String, whole: Boolean) {
        if (q.length < XtreamRepository.MIN_QUERY_LENGTH) {
            lastSearched = ""
            _state.value = UiState()
            return
        }
        val scope = if (whole) null else groupScope
        lastSearched = q
        _state.update { it.copy(loading = true, error = null) }
        var last = SearchResults()
        attempt {
            repository.search(q, scope).collect { found ->
                last = found
                _state.update { current ->
                    current.copy(
                        loading = true,
                        searched = true,
                        results = SearchRestore.displayedResults(current.results, found),
                    )
                }
            }
        }
            .onFailure { _state.value = UiState(searched = true, error = it.toUserMessage()) }
            .onSuccess {
                val incomplete = attempt { repository.isCatalogIncomplete(scope?.let { listOf(it.type) } ?: ContentType.entries) }.getOrDefault(false)
                _state.value = UiState(searched = true, results = last, incomplete = incomplete)
            }
    }

    fun onQueryChange(value: String) {
        query = value
    }

    /** Validation explicite (touche « Rechercher » du clavier) : la saisie courante entre dans l'historique. */
    fun commitQuery() = recordSearch(query)

    /** Un résultat issu de la recherche est ouvert : la recherche qui l'a produit entre dans l'historique. */
    fun commitOpenedResult() = recordSearch(lastSearched)

    /** OK sur une recherche récente : la saisie est reprise, la recherche relancée et remontée en première position. */
    fun selectRecent(text: String) {
        query = text
        recordSearch(text)
    }

    fun deleteRecent(text: String) = launchHistory { id -> remove(id, text) }

    fun clearRecents() = launchHistory { id -> clear(id) }

    private fun recordSearch(text: String) = launchHistory { id -> record(id, text) }

    private fun launchHistory(block: suspend SearchHistoryRepository.(String) -> Unit) {
        val store = history ?: return
        val id = repository.sourceId ?: return
        (historyScope ?: viewModelScope).launch { attempt { store.block(id) } }
    }

    fun liveItems(list: List<LiveStream>): List<PlayItem> =
        list.map { repository.liveItem(it.streamId, it.name, it.icon) }
}

@Composable
fun SearchScreen(
    container: AppContainer,
    onOpen: (CatalogItem) -> Unit,
    onPlay: PlayAction,
    scopeType: ContentType? = null,
    scopeGroup: GroupId? = null,
) {
    val vm: SearchViewModel = viewModel(key = "search_${scopeType?.name}_${scopeGroup?.key}") {
        SearchViewModel(
            container.repository, scopeType, scopeGroup,
            history = container.searchHistory, historyScope = container.appScope,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val recentSearches by vm.recentSearches.collectAsStateWithLifecycle()
    val progress by container.progressByKey.collectAsStateWithLifecycle()
    val policy by container.watchedPolicy.collectAsStateWithLifecycle()
    val favoriteKeys by container.favoriteKeys.collectAsStateWithLifecycle()

    // Ticket #95 : micro proposé seulement si l'appareil a un service de reconnaissance vocale ; le texte reconnu est
    // traité comme une saisie validée (même recherche locale), rien d'autre n'est conservé.
    val context = LocalContext.current
    val voiceAvailable = remember { VoiceSearch.isAvailable(context) }
    val locale = LocalConfiguration.current.locales[0]
    val voicePrompt = stringResource(R.string.search_voice_prompt)
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val text = VoiceQuery.best(result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)) ?: return@rememberLauncherForActivityResult
        vm.onQueryChange(text)
        vm.commitQuery()
    }

    // Le contexte publié doit être celui de la recherche (la saisie elle-même n'est jamais enregistrée).
    LaunchedEffect(Unit) {
        container.sessionState.update { it.copy(section = "SEARCH", path = emptyList(), scroll = emptyList(), focusKey = null, selected = null) }
    }

    SearchContent(
        query = vm.query,
        onQueryChange = vm::onQueryChange,
        state = state,
        memory = vm.memory,
        sourceId = container.repository.sourceId,
        progress = progress,
        policy = policy,
        liveItems = vm::liveItems,
        onOpen = onOpen,
        onPlay = onPlay,
        favoriteKeys = favoriteKeys,
        onSetFavorite = { item, favorite -> container.library.setFavorite(item, favorite) },
        scopeLabel = if (vm.hasGroupScope) scopeGroup?.let { stringResource(groupLabelRes(it)) } else null,
        wholeCatalog = vm.wholeCatalog,
        onWholeCatalogChange = vm::chooseWholeCatalog,
        recentSearches = recentSearches,
        onQueryValidated = vm::commitQuery,
        onResultOpened = vm::commitOpenedResult,
        onRecentSelected = vm::selectRecent,
        onRecentDeleted = vm::deleteRecent,
        onRecentsCleared = vm::clearRecents,
        voiceSearch = if (voiceAvailable) {
            { runCatching { voiceLauncher.launch(VoiceSearch.intent(locale, voicePrompt)) } }
        } else {
            null
        },
    )
}

/**
 * Contenu de la recherche, sans accès aux données : champ de saisie et rangées de résultats.
 *
 * Focus : à la première entrée le champ de saisie le prend ; au retour d'un contenu ouvert, c'est le résultat qui avait le
 * focus (s'il existe encore) qui le reprend, au même défilement, et le champ ne le prend pas (son clavier ne revient pas
 * par-dessus). Les mises à jour de résultats ne redemandent jamais le focus : les cartes ont des clés stables.
 *
 * Appui long sur un résultat (chaîne, film, série) : menu « Ajouter aux favoris » ou « Retirer des favoris » / « Annuler » ;
 * OK garde son rôle. Le menu fermé, le focus revient sur le résultat d'origine.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SearchContent(
    query: String,
    onQueryChange: (String) -> Unit,
    state: SearchViewModel.UiState,
    memory: SearchScreenMemory,
    sourceId: String?,
    progress: Map<ProgressKey, ProgressRecord>,
    policy: WatchedPolicy,
    liveItems: (List<LiveStream>) -> List<PlayItem>,
    onOpen: (CatalogItem) -> Unit,
    onPlay: PlayAction,
    favoriteKeys: Set<FavoriteKey> = emptySet(),
    onSetFavorite: (FavoriteItem, Boolean) -> Unit = { _, _ -> },
    /** Nom du groupe d'où l'on vient (périmètre « groupe courant »), ou `null` : seule la recherche dans tout le catalogue. */
    scopeLabel: String? = null,
    wholeCatalog: Boolean = true,
    onWholeCatalogChange: ((Boolean) -> Unit)? = null,
    /** Recherches récentes (champ vide) : OK relance, une action supprime une entrée, « Effacer l'historique » les efface toutes. */
    recentSearches: List<String> = emptyList(),
    /** Validation explicite de la saisie (touche « Rechercher » du clavier). */
    onQueryValidated: () -> Unit = {},
    /** Un résultat issu de la recherche est ouvert ou lancé. */
    onResultOpened: () -> Unit = {},
    onRecentSelected: (String) -> Unit = {},
    onRecentDeleted: (String) -> Unit = {},
    onRecentsCleared: () -> Unit = {},
    /** Ticket #95 : lance la recherche vocale ; `null` = pas de service vocal, pas de bouton micro. */
    voiceSearch: (() -> Unit)? = null,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    // Entrée sur l'écran : si un résultat avait le focus avant l'ouverture d'un contenu (et existe encore), c'est lui qui
    // le reprend ; le champ de saisie ne le prend qu'à la première entrée, sinon son clavier reviendrait par-dessus.
    val restoreTarget = remember { SearchRestore.target(memory.focused, state.results) }
    val fieldFocus = remember { FocusRequester() }
    val restoreFocus = remember { FocusRequester() }
    // Résultat qui porte le demandeur de focus : celui de la restauration, puis celui d'où s'ouvre un menu contextuel.
    var focusRef by remember { mutableStateOf(restoreTarget) }
    val menu = remember { ContentMenuState() }
    var menuClosed by remember { mutableIntStateOf(0) }
    InitialFocus(restoreTarget == null, fieldFocus)

    // Clavier TV intégré (ticket #21) : OK sur le champ l'ouvre sous le champ, focus sur la première lettre ; « Rechercher »
    // valide et descend vers les résultats ; Retour le referme (focus rendu au champ). Le clavier système ne s'ouvre jamais.
    var keyboardOpen by rememberSaveable { mutableStateOf(false) }
    val firstKeyFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(keyboardOpen) {
        if (keyboardOpen) firstKeyFocus.requestFocusWhenReady()
    }
    BackHandler(enabled = keyboardOpen) {
        keyboardOpen = false
        runCatching { fieldFocus.requestFocus() }
    }
    LaunchedEffect(restoreTarget) {
        if (restoreTarget != null) restoreFocus.requestFocusWhenReady()
    }
    LaunchedEffect(menuClosed) {
        if (menuClosed > 0) restoreFocus.requestFocusWhenReady()
    }

    fun openMenu(ref: ResultRef, favorite: FavoriteItem) {
        if (sourceId == null) return
        if (menu.open(ContentMenuTarget(favorite = favorite.copy(sourceId = sourceId)))) focusRef = ref
    }
    fun isFavorite(favorite: FavoriteItem): Boolean = sourceId != null && FavoriteKey(sourceId, favorite.type, favorite.id) in favoriteKeys

    // Défilements : rendus à l'identique au retour (position enregistrée à la sortie de l'écran).
    val listState = rememberLazyListState(memory.listScroll.index, memory.listScroll.offset)
    val liveRowState = rememberLazyListState(memory.rowScroll(SearchSection.LIVE).index, memory.rowScroll(SearchSection.LIVE).offset)
    val movieRowState = rememberLazyListState(memory.rowScroll(SearchSection.MOVIES).index, memory.rowScroll(SearchSection.MOVIES).offset)
    val seriesRowState = rememberLazyListState(memory.rowScroll(SearchSection.SERIES).index, memory.rowScroll(SearchSection.SERIES).offset)
    DisposableEffect(listState, liveRowState, movieRowState, seriesRowState) {
        onDispose {
            memory.listScroll = ScrollPosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            memory.saveRowScroll(SearchSection.LIVE, ScrollPosition(liveRowState.firstVisibleItemIndex, liveRowState.firstVisibleItemScrollOffset))
            memory.saveRowScroll(SearchSection.MOVIES, ScrollPosition(movieRowState.firstVisibleItemIndex, movieRowState.firstVisibleItemScrollOffset))
            memory.saveRowScroll(SearchSection.SERIES, ScrollPosition(seriesRowState.firstVisibleItemIndex, seriesRowState.firstVisibleItemScrollOffset))
        }
    }

    /** Ouvrir un résultat : le clavier ne reste jamais actif derrière le nouvel écran. */
    fun leaveForContent(ref: ResultRef) {
        memory.focused = ref
        keyboardOpen = false
        keyboard?.hide()
        onResultOpened()
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = Dimens.ContentStart, end = Dimens.SafeH, top = Dimens.SafeV),
    ) {
        SectionTitle(stringResource(R.string.nav_search))
        // Aucune session de saisie système : le clavier intégré remplace le clavier Android (ligne des chiffres toujours visible).
        Row(verticalAlignment = Alignment.CenterVertically) {
        InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
            TvTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = stringResource(R.string.search_hint),
                leadingIcon = R.drawable.ic_tayef_search,
                imeAction = ImeAction.Search,
                onImeAction = {
                    onQueryValidated()
                    focusManager.moveFocus(FocusDirection.Down)
                },
                modifier = Modifier.width(560.dp),
                fieldModifier = Modifier
                    .focusRequester(fieldFocus)
                    .onFocusChanged { if (it.isFocused) memory.focused = null }
                    // OK ouvre le clavier intégré au **relâchement** (l'appui est absorbé : rien ne fuit vers une touche).
                    .onPreviewKeyEvent { event ->
                        if (event.key != Key.DirectionCenter && event.key != Key.Enter && event.key != Key.NumPadEnter) {
                            return@onPreviewKeyEvent false
                        }
                        if (event.type == KeyEventType.KeyUp) keyboardOpen = true
                        true
                    }
                    .testTag(SEARCH_FIELD_TAG),
            )
        }
        if (voiceSearch != null) {
            Spacer(Modifier.width(16.dp))
            DesignButton(
                label = stringResource(R.string.search_voice),
                primary = false,
                onClick = voiceSearch,
                icon = R.drawable.ic_tayef_mic,
                modifier = Modifier.height(64.dp).testTag(VOICE_SEARCH_TAG),
            )
        }
        }
        // Périmètre clairement affiché : le groupe d'où l'on vient, ou tout le catalogue (Recherche locale, sans réseau).
        if (scopeLabel != null && onWholeCatalogChange != null) {
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(Design.ChipGap)) {
                FilterChip(
                    label = stringResource(R.string.browse_scope_label, scopeLabel),
                    selected = !wholeCatalog,
                    onClick = { onWholeCatalogChange(false) },
                )
                FilterChip(
                    label = stringResource(R.string.search_scope_all),
                    selected = wholeCatalog,
                    onClick = { onWholeCatalogChange(true) },
                )
            }
        }
        if (state.incomplete) {
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.search_catalog_incomplete), style = TayefType.Label, color = AppColors.TextDim)
        }
        Spacer(Modifier.height(24.dp))

        val results = state.results
        val error = state.error
        when {
            // Champ vide : les dernières recherches validées ; OK en relance une, ✕ la supprime, « Effacer » les efface toutes.
            query.isBlank() && recentSearches.isNotEmpty() -> RecentSearches(
                entries = recentSearches,
                onSelect = { text ->
                    onRecentSelected(text)
                    // La liste des récentes disparaît dès que le champ n'est plus vide : le focus ne reste jamais sur une ligne retirée.
                    runCatching { fieldFocus.requestFocus() }
                },
                onDelete = onRecentDeleted,
                onClear = onRecentsCleared,
                onEmptied = { runCatching { fieldFocus.requestFocus() } },
            )
            error != null -> EmptyHint(error)
            !state.searched && !state.loading -> EmptyHint(stringResource(R.string.search_hint_min))
            results.isEmpty && state.loading -> LoadingBox(text = stringResource(R.string.search_in_progress))
            results.isEmpty && scopeLabel != null && !wholeCatalog -> EmptyHint(stringResource(R.string.search_no_result_scoped, scopeLabel, query.trim()))
            results.isEmpty -> EmptyHint(stringResource(R.string.search_no_result, query.trim()))
            else -> LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(24.dp),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                if (results.live.isNotEmpty()) {
                    item(key = "live") {
                        ContentRow(stringResource(R.string.player_live_channels), results.live.size, state = liveRowState) {
                            itemsIndexed(results.live, key = { _, ch -> ch.streamId }) { index, channel ->
                                val ref = ResultRef(SearchSection.LIVE, channel.streamId)
                                val favorite = FavoriteItem(ContentType.LIVE, channel.streamId, channel.name, channel.icon)
                                LogoCard(
                                    title = channel.name,
                                    image = channel.icon,
                                    onClick = {
                                        leaveForContent(ref)
                                        onPlay(liveItems(results.live), index, true, 0L)
                                    },
                                    onLongClick = { openMenu(ref, favorite) },
                                    isFavorite = isFavorite(favorite),
                                    cardModifier = if (ref == focusRef) Modifier.focusRequester(restoreFocus) else Modifier,
                                    onFocused = { memory.focused = ref },
                                )
                            }
                        }
                    }
                }
                if (results.movies.isNotEmpty()) {
                    item(key = "movies") {
                        ContentRow(stringResource(R.string.breadcrumb_movies), results.movies.size, state = movieRowState) {
                            items(results.movies, key = { it.id }) { movie ->
                                val ref = ResultRef(SearchSection.MOVIES, movie.id)
                                val favorite = movie.toFavorite(sourceId.orEmpty())
                                PosterCard(
                                    title = movie.title,
                                    image = movie.image,
                                    onClick = {
                                        leaveForContent(ref)
                                        onOpen(movie)
                                    },
                                    onLongClick = { openMenu(ref, favorite) },
                                    isFavorite = isFavorite(favorite),
                                    indicator = catalogIndicator(movie, sourceId, progress, policy),
                                    modifier = Modifier.width(116.dp),
                                    cardModifier = if (ref == focusRef) Modifier.focusRequester(restoreFocus) else Modifier,
                                    onFocused = { memory.focused = ref },
                                )
                            }
                        }
                    }
                }
                if (results.series.isNotEmpty()) {
                    item(key = "series") {
                        ContentRow(stringResource(R.string.breadcrumb_series), results.series.size, state = seriesRowState) {
                            items(results.series, key = { it.id }) { series ->
                                val ref = ResultRef(SearchSection.SERIES, series.id)
                                val favorite = series.toFavorite(sourceId.orEmpty())
                                PosterCard(
                                    title = series.title,
                                    image = series.image,
                                    onClick = {
                                        leaveForContent(ref)
                                        onOpen(series)
                                    },
                                    onLongClick = { openMenu(ref, favorite) },
                                    isFavorite = isFavorite(favorite),
                                    indicator = catalogIndicator(series, sourceId, progress, policy),
                                    modifier = Modifier.width(116.dp),
                                    cardModifier = if (ref == focusRef) Modifier.focusRequester(restoreFocus) else Modifier,
                                    onFocused = { memory.focused = ref },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
        // Clavier flottant : panneau centré en bas, par-dessus les résultats (la ligne des chiffres reste en haut du clavier).
        if (keyboardOpen) {
            Box(
                Modifier
                    .align(androidx.compose.ui.Alignment.BottomCenter)
                    .padding(bottom = 24.dp)
                    .width(552.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .background(AppColors.Night.copy(alpha = 0.82f))
                    .border(1.dp, AppColors.Outline, androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .padding(horizontal = 22.dp, vertical = 16.dp),
            ) {
                TvKeyboard(
                    text = query,
                    onTextChange = onQueryChange,
                    onSearch = {
                        onQueryValidated()
                        keyboardOpen = false
                        scope.launch {
                            fieldFocus.requestFocusWhenReady()
                            focusManager.moveFocus(FocusDirection.Down)
                        }
                    },
                    firstKeyFocus = firstKeyFocus,
                )
            }
        }
    }

    ContentContextMenu(
        state = menu,
        favoriteKeys = favoriteKeys,
        onSetFavorite = onSetFavorite,
        onClosed = { _, _ -> menuClosed++ },
    )
}
