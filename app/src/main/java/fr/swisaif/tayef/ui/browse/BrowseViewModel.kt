package fr.swisaif.tayef.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingData
import androidx.paging.cachedIn
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.CatalogQuery
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.paging.BrowsePaging
import fr.swisaif.tayef.data.paging.CatalogPagingSource
import fr.swisaif.tayef.data.toUserMessage
import fr.swisaif.tayef.domain.catalog.BrowseFamily
import fr.swisaif.tayef.domain.catalog.BrowseQueries
import fr.swisaif.tayef.domain.catalog.BrowseSelection
import fr.swisaif.tayef.domain.catalog.CatalogLayoutBuilder
import fr.swisaif.tayef.domain.catalog.CoverCandidate
import fr.swisaif.tayef.domain.catalog.FilterDimension
import fr.swisaif.tayef.domain.catalog.FilterOption
import fr.swisaif.tayef.domain.catalog.GroupCoverReader
import fr.swisaif.tayef.domain.catalog.GroupCovers
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.catalog.GroupSpec
import fr.swisaif.tayef.domain.catalog.SectionLayout
import fr.swisaif.tayef.domain.catalog.Shortcut
import fr.swisaif.tayef.domain.catalog.Subset
import fr.swisaif.tayef.domain.refresh.SyncState
import fr.swisaif.tayef.domain.session.ScrollPosition
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.SessionStateManager
import fr.swisaif.tayef.ui.live.ChannelEpg
import fr.swisaif.tayef.ui.common.reloadOnEachUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Écran de catalogue par **grands groupes** (Direct, ou Films et Séries) : raccourcis principaux, filtres, puis les contenus
 * du groupe, directement. Tout se décide dans la base :
 * - les groupes et filtres viennent des catégories du serveur et de leurs effectifs ([CatalogLayoutBuilder]), quelques
 *   centaines de noms au plus ; jamais du catalogue ;
 * - les contenus viennent d'un [Pager] sur l'index local (pages de 40, [BrowsePaging]) ; un changement de groupe, de filtre ou
 *   de sous-ensemble ne fait qu'une **nouvelle lecture locale**, jamais un téléchargement ;
 * - une actualisation du catalogue (au plus une par 1,5 s pendant la première) recharge les groupes et invalide la source de
 *   pages : la liste se recharge autour de la position affichée, les clés (identifiants) gardent le focus ;
 * - seule la section affichée déclenche sa première actualisation ; les raccourcis des autres sections ne lisent que la base.
 *
 * Contexte de session : chemin = groupe et filtres (préfixe `local:`, valide sans catalogue), défilement et focus.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowseViewModel(
    private val repository: XtreamRepository,
    private val sessionState: SessionStateManager,
    private val favoriteItems: StateFlow<List<FavoriteItem>>,
    private val recentIds: Flow<List<String>>,
    private val syncState: StateFlow<SyncState>,
    private val retrySection: (ContentType) -> Unit,
    val family: BrowseFamily,
    private val initialType: ContentType,
    initialGroupKey: String?,
    /** Sections (films, séries) affichées dans l'ordre de la source (ticket #93), mémorisé par section. */
    private val sourceOrderTypes: Flow<Set<ContentType>> = flowOf(emptySet()),
    private val saveSourceOrder: suspend (ContentType, Boolean) -> Unit = { _, _ -> },
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val error: String? = null,
        val shortcuts: List<Shortcut> = emptyList(),
        val selection: BrowseSelection = BrowseSelection(),
        val group: GroupSpec? = null,
        /** Première actualisation de la section affichée encore en cours : le catalogue est partiel et grossit. */
        val syncing: Boolean = false,
        /** La dernière actualisation de la section affichée a échoué (données locales conservées). */
        val sectionFailed: Boolean = false,
        /** Section connue mais sans aucun contenu. */
        val empty: Boolean = false,
        /** Le groupe affiché propose « Ordre de la source » (ticket #93). */
        val orderChoice: Boolean = false,
        /** « Ordre de la source » choisi pour la section du groupe affiché. */
        val sourceOrder: Boolean = false,
        /** Catégories masquées par l'utilisateur dans la section affichée (ticket #85). */
        val hiddenCategories: Int = 0,
        /** Catégories verrouillées actives dans la section affichée (ticket #86). */
        val lockedCategories: Int = 0,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** Sérialise [publish] ; déclaré avant `init` : le premier chargement peut publier pendant le constructeur. */
    private val publishLock = Any()

    private val selectionFlow = MutableStateFlow(BrowseSelection())
    private val sourceOrderState = MutableStateFlow<Set<ContentType>>(emptySet())
    private val layoutsFlow = MutableStateFlow<Map<ContentType, SectionLayout>>(emptyMap())

    private val _total = MutableStateFlow(0)

    /**
     * Carrousel des grands groupes (ticket #4) affiché à la place des contenus : à l'ouverture d'une section depuis
     * l'Accueil (aucun groupe imposé, aucun contexte restauré). OK sur une carte ouvre ses contenus ([openGroup]) ; Retour
     * depuis les contenus revient au carrousel ([showGroups]), sur la même carte.
     */
    private val _groupsMode = MutableStateFlow(initialGroupKey == null)
    val groupsMode: StateFlow<Boolean> = _groupsMode.asStateFlow()

    private val _groupCovers = MutableStateFlow<Map<GroupId, String>>(emptyMap())

    /** Image représentative de chaque groupe (règles de [GroupCovers]), absente = illustration locale. */
    val groupCovers: StateFlow<Map<GroupId, String>> = _groupCovers.asStateFlow()

    /** Lectures locales de [GroupCovers] : aucune requête réseau, aucune fiche détaillée ; un échec local = pas de visuel. */
    private val groupCoverReader = object : GroupCoverReader {
        override suspend fun categoryCovers(type: ContentType, ids: Collection<String>): Map<String, CoverCandidate> =
            attempt { repository.categoryCovers(type, ids) }.getOrDefault(emptyMap())

        override suspend fun items(
            type: ContentType,
            categories: CategoryScope,
            order: ItemOrder,
            ratedOnly: Boolean,
            limit: Int,
        ): List<CatalogItem> {
            val sourceId = repository.sourceId ?: return emptyList()
            val query = CatalogQuery(sourceId, type, categories, order = order, ratedOnly = ratedOnly)
            return attempt { repository.queryPage(query, limit, 0) }.getOrDefault(emptyList())
        }
    }

    // Déclarés avant `init` : le premier chargement des groupes (lancé par `init`) calcule déjà les visuels.
    private val groupCoverRules = GroupCovers(groupCoverReader)
    private var coversJob: Job? = null

    /** Nombre de contenus du groupe et des filtres courants (lu une fois par chargement, jamais en parcourant la liste). */
    val total: StateFlow<Int> = _total.asStateFlow()

    // Le contexte restauré n'est consommé que s'il est celui de cet écran (groupe) ou vide : celui du regroupement « Reprendre »
    // (`local:resume`) appartient à l'écran des résultats ouvert par-dessus.
    private val restore: SessionSnapshot? = sessionState.currentSnapshot().path.let { path ->
        if (path.isEmpty() || path.first().startsWith(PATH_GROUP_PREFIX)) sessionState.takeLevelRestore(sectionNameFor(initialType)) else null
    }
    private var pendingScroll: ScrollPosition? = restore?.scroll?.firstOrNull { it.level == ITEM_LEVEL }
    private var lastScroll: ScrollPosition? = null

    /** Dernier contenu survolé : on y revient en fermant une fiche ou après une restauration. */
    var lastFocusedId: String? = restore?.focusKey
        private set

    /** Incrémenté pour replacer le focus sur le dernier contenu survolé (menu fermé, filtres fermés). */
    private val _refocus = MutableStateFlow(0)
    val refocus: StateFlow<Int> = _refocus.asStateFlow()

    private var loadJob: Job? = null

    @Volatile
    private var activeSource: CatalogPagingSource? = null

    /** Chaîne survolée (Direct) : son programme se charge seulement quand on s'y arrête (350 ms), jamais pour toute la liste. */
    private val focusedChannel = MutableStateFlow<CatalogItem?>(null)

    val focusedChannelState: StateFlow<CatalogItem?> = focusedChannel.asStateFlow()

    val epg: StateFlow<ChannelEpg?> = focusedChannel
        .debounce(350)
        .flatMapLatest { channel ->
            flow<ChannelEpg?> {
                if (channel == null) {
                    emit(null)
                } else {
                    emit(ChannelEpg(channel.id, emptyList(), loading = true))
                    emit(ChannelEpg(channel.id, attempt { repository.shortEpg(channel.id) }.getOrDefault(emptyList()), loading = false))
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Contenus du groupe, par pages. `cachedIn` : survit aux changements de configuration et aux retours d'écran. */
    val items: Flow<PagingData<CatalogItem>> = combine(
        selectionFlow, layoutsFlow, favoriteItems, recentIds, sourceOrderState,
    ) { selection, layouts, favorites, recents, sourceOrder ->
        queryFor(selection, layouts, favorites, recents, sourceOrder)
    }
        .distinctUntilChanged()
        .flatMapLatest { query ->
            if (query == null) {
                _total.value = 0
                flowOf(PagingData.empty())
            } else {
                Pager(BrowsePaging.config(placeholders = true)) {
                    CatalogPagingSource(repository, query, placeholders = true, onCount = { _total.value = it }).also { activeSource = it }
                }.flow
            }
        }
        .cachedIn(viewModelScope)

    init {
        selectionFlow.value = restoredSelection(restore, GroupId.fromKey(initialGroupKey))
        loadLayouts(initial = true)
        // Une actualisation de la base ne relance jamais un téléchargement : elle recharge seulement ce qui est affiché.
        family.types.forEach { type ->
            viewModelScope.launch {
                // Ticket #66 : un chargement en cours n'est jamais annulé par la mise à jour suivante (voir reloadOnEachUpdate).
                reloadOnEachUpdate(repository.updates(type), current = { loadJob }) {
                    loadLayouts(initial = false)
                    if (_state.value.group?.id?.type == type) activeSource?.invalidate()
                }
            }
        }
        viewModelScope.launch {
            syncState.collect { sync -> _state.update { it.copy(sectionFailed = sync.sectionFailures.containsKey(currentType())) } }
        }
        viewModelScope.launch {
            sourceOrderTypes.collect { types ->
                sourceOrderState.value = types
                publish()
            }
        }
    }

    // ------------------------------------------------------------ Chargement

    private fun currentType(): ContentType = _state.value.group?.id?.type ?: selectionFlow.value.group?.type ?: initialType

    /**
     * (Re)calcule les groupes. La section affichée passe par [XtreamRepository.categories] (première actualisation si elle
     * est vide) ; les autres sections de la famille ne lisent que la base : on ne télécharge pas ce qu'on n'affiche pas.
     */
    fun loadLayouts(initial: Boolean) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (initial) _state.update { it.copy(loading = true, error = null) }
            val shown = currentType()
            val layouts = HashMap(layoutsFlow.value)
            var failure: Throwable? = null
            for (type in family.types) {
                val categories = if (type == shown) {
                    attempt { repository.categories(type) }.getOrElse { failure = it; repository.localCategories(type) }
                } else {
                    attempt { repository.localCategories(type) }.getOrDefault(emptyList())
                }
                if (categories.isEmpty()) {
                    layouts.remove(type)
                } else {
                    val counts = attempt { repository.localCategoryCounts(type) }.getOrDefault(emptyMap())
                    val complete = attempt { repository.isComplete(type) }.getOrDefault(true)
                    // Calcul des groupes (quelques centaines de noms) : hors du thread principal.
                    // « Les mieux notés » (ticket #6) : nombre de films notés, une requête de comptage locale.
                    val rated = if (type == ContentType.MOVIE) ratedMovieCount() else 0
                    // « Replay » (ticket #146) : chaînes qui annoncent un rattrapage, une requête de comptage locale.
                    val catchUp = if (type == ContentType.LIVE) attempt { repository.catchUpCounts() }.getOrDefault(emptyMap()) else emptyMap()
                    val layout = withContext(Dispatchers.Default) {
                        CatalogLayoutBuilder.build(type, categories, counts, ratedCount = rated, catchUpCounts = catchUp)
                    }
                    // Première actualisation en cours : les catégories arrivent avant les premiers contenus. Une section sans
                    // contenu *et* incomplète reste « inconnue » (ses raccourcis restent proposés, rien ne saute à une autre
                    // section, aucun second téléchargement n'est déclenché).
                    if (layout.groups.isEmpty() && !complete) layouts.remove(type) else layouts[type] = layout
                }
            }
            layoutsFlow.value = layouts
            loadGroupCovers(layouts)
            val syncing = !(attempt { repository.isComplete(shown) }.getOrDefault(true))
            val error = failure?.takeIf { layouts[shown] == null }?.toUserMessage()
            publish { it.copy(loading = false, error = error, syncing = syncing) }
        }
    }

    /**
     * Images des cartes du carrousel (ticket #8) : la règle est dans [GroupCovers] (domaine, testée) ; ici seulement la
     * lecture locale et la publication. Le calcul part **après** la publication des groupes (le carrousel ne l'attend pas :
     * les cartes s'affichent avec leur illustration locale, l'image arrive ensuite) et ne refait rien pour un groupe dont
     * le visuel est déjà choisi : il n'est jamais recalculé au déplacement du focus ni à chaque actualisation.
     */
    private fun loadGroupCovers(layouts: Map<ContentType, SectionLayout>) {
        coversJob?.cancel()
        coversJob = viewModelScope.launch {
            _groupCovers.value = groupCoverRules.resolve(BrowseQueries.shortcuts(family, layouts))
        }
    }

    private suspend fun ratedMovieCount(): Int {
        val sourceId = repository.sourceId ?: return 0
        return attempt { repository.queryCount(CatalogQuery(sourceId, ContentType.MOVIE, ratedOnly = true)) }.getOrDefault(0)
    }

    /**
     * Recalcule l'état affiché depuis la sélection et les groupes : groupe valide, filtres existants. [change] ajuste
     * `loading`, `error` ou `syncing` : il s'applique à l'état **courant au moment de l'écriture**, jamais à une valeur lue
     * avant (ticket #149 : une valeur lue avant, puis écrite après la fin du chargement par un autre fil, remettait
     * `loading` à vrai pour toujours). Le recalcul entier est sérialisé : deux appels simultanés ne s'écrasent pas.
     */
    private fun publish(change: (UiState) -> UiState = { it }) {
        synchronized(publishLock) {
            val layouts = layoutsFlow.value
            val shortcuts = BrowseQueries.shortcuts(family, layouts)
            var selection = selectionFlow.value
            val group = BrowseQueries.initialGroup(initialType, selection.group, shortcuts)
            if (group != null && group != selection.group) selection = selection.withGroup(group)
            val spec = shortcuts.firstOrNull { it.id == selection.group }?.spec
            if (spec != null) selection = selection.pruned(spec)
            if (selection != selectionFlow.value) selectionFlow.value = selection
            val shown = spec?.id?.type ?: currentType()
            _state.update { current ->
                val base = change(current)
                base.copy(
                    shortcuts = shortcuts,
                    selection = selection,
                    group = spec,
                    orderChoice = BrowseQueries.offersOrderChoice(spec),
                    sourceOrder = BrowseQueries.chosenOrder(spec, shown in sourceOrderState.value) != null,
                    hiddenCategories = repository.hiddenCategories(shown).size,
                    lockedCategories = repository.lockedCategories(shown).size,
                    // Section connue et complète, mais sans aucun contenu : message plutôt qu'un écran vide.
                    empty = !base.loading && base.error == null && spec == null && layouts[shown]?.groups?.isEmpty() == true,
                )
            }
        }
        publishContext()
    }

    private fun queryFor(
        selection: BrowseSelection,
        layouts: Map<ContentType, SectionLayout>,
        favorites: List<FavoriteItem>,
        recents: List<String>,
        sourceOrder: Set<ContentType>,
    ): CatalogQuery? {
        val sourceId = repository.sourceId ?: return null
        val spec = BrowseQueries.shortcuts(family, layouts).firstOrNull { it.id == selection.group }?.spec ?: return null
        val subsetIds: Set<String> = when (selection.subset) {
            Subset.ALL -> emptySet()
            Subset.FAVORITES -> favorites.filter { it.type == spec.id.type && it.sourceId == sourceId }.mapTo(HashSet()) { it.id }
            Subset.RECENT -> if (spec.id.type == ContentType.LIVE) recents.toSet() else emptySet()
        }
        val order = BrowseQueries.chosenOrder(spec, spec.id.type in sourceOrder)
        return BrowseQueries.query(sourceId, selection.pruned(spec), spec, subsetIds, order)
    }

    // --------------------------------------------------------------- Actions

    /** Choisit un raccourci : le groupe change, ses filtres repartent de zéro, la lecture est locale. */
    fun select(group: GroupId) {
        if (selectionFlow.value.group == group) return
        lastScroll = null
        pendingScroll = null
        lastFocusedId = null
        selectionFlow.update { it.withGroup(group) }
        val needsLoad = group.type != currentType()
        publish()
        // Une section affichée pour la première fois : sa première actualisation démarre ici, pas avant.
        if (needsLoad) loadLayouts(initial = false)
    }

    /** OK sur une carte du carrousel : ses contenus s'affichent directement. */
    fun openGroup(group: GroupId) {
        select(group)
        _groupsMode.value = false
    }

    /** Retour depuis les contenus : le carrousel revient, centré sur le groupe ouvert. */
    fun showGroups() {
        _groupsMode.value = true
    }

    fun toggleOption(option: FilterOption) = changeFilters { it.toggle(option) }

    fun clearDimension(dimension: FilterDimension) = changeFilters { it.clear(dimension) }

    fun toggleSubset(subset: Subset) = changeFilters { it.withSubset(subset) }

    fun resetFilters() = changeFilters { it.reset() }

    /**
     * Ticket #93 : « Ordre de la source » (ou retour aux ajouts récents) pour la section du groupe affiché, mémorisé. La
     * liste se relit aussitôt depuis la base, depuis le début.
     */
    fun setSourceOrder(enabled: Boolean) {
        val spec = _state.value.group
        if (!BrowseQueries.offersOrderChoice(spec)) return
        val type = spec!!.id.type
        val current = sourceOrderState.value
        val next = if (enabled) current + type else current - type
        if (next == current) return
        lastScroll = null
        pendingScroll = null
        lastFocusedId = null
        sourceOrderState.value = next
        publish()
        viewModelScope.launch { attempt { saveSourceOrder(type, enabled) } }
    }

    private fun changeFilters(change: (BrowseSelection) -> BrowseSelection) {
        val before = selectionFlow.value
        val after = change(before)
        if (after == before) return
        lastScroll = null
        pendingScroll = null
        lastFocusedId = null
        selectionFlow.value = after
        publish()
    }

    /** « Réessayer » de la section affichée : cette seule section, une seule opération (jamais deux téléchargements). */
    fun retry() {
        _state.update { it.copy(error = null) }
        retrySection(currentType())
        loadLayouts(initial = true)
    }

    // ------------------------------------------------- Défilement et contexte

    fun takePendingScroll(): ScrollPosition? = pendingScroll.also { pendingScroll = null }

    fun onScrolled(index: Int, offsetPx: Int) {
        lastScroll = ScrollPosition(ITEM_LEVEL, index, offsetPx)
        sessionState.update { it.copy(scroll = listOf(ScrollPosition(ITEM_LEVEL, index, offsetPx))) }
    }

    fun onItemFocused(id: String) {
        lastFocusedId = id
        sessionState.update { it.copy(focusKey = id) }
    }

    /** Direct : la chaîne survolée (programme à droite) ; [onItemFocused] enregistre aussi sa place pour la restauration. */
    fun onChannelFocused(channel: CatalogItem) {
        focusedChannel.value = channel
        onItemFocused(channel.id)
    }

    fun requestRefocus() {
        _refocus.update { it + 1 }
    }

    /** À appeler à chaque affichage : le contexte publié est celui de ce groupe (restauration D16). */
    fun publishContext() {
        val selection = selectionFlow.value
        val type = selection.group?.type ?: initialType
        sessionState.update {
            it.copy(
                section = sectionNameFor(type),
                path = pathOf(selection),
                focusKey = lastFocusedId,
                scroll = listOfNotNull(lastScroll),
                selected = null,
            )
        }
    }

    companion object {
        private const val ITEM_LEVEL = 1
        const val PATH_GROUP_PREFIX = "local:browse:"
        const val PATH_OPTION_PREFIX = "local:opt:"

        fun sectionNameFor(type: ContentType): String = when (type) {
            ContentType.LIVE -> "LIVE"
            ContentType.MOVIE -> "MOVIES"
            ContentType.SERIES -> "SERIES"
        }

        /** Chemin de session : groupe puis filtres ; le préfixe `local:` reste valide sans catalogue (voir `AppNavHost`). */
        fun pathOf(selection: BrowseSelection): List<String> {
            val group = selection.group ?: return emptyList()
            return listOf(PATH_GROUP_PREFIX + group.key) +
                selection.options.entries.sortedBy { it.key.ordinal }.map { (dimension, id) -> "$PATH_OPTION_PREFIX${dimension.name}=$id" }
        }

        /** Groupe enregistré dans un chemin de session (`null` pour un chemin d'avant la navigation par groupes). */
        fun groupFromPath(path: List<String>): GroupId? =
            path.firstOrNull { it.startsWith(PATH_GROUP_PREFIX) }?.removePrefix(PATH_GROUP_PREFIX)?.let { GroupId.fromKey(it) }

        fun optionsFromPath(path: List<String>): Map<FilterDimension, String> =
            path.filter { it.startsWith(PATH_OPTION_PREFIX) }.mapNotNull { entry ->
                val body = entry.removePrefix(PATH_OPTION_PREFIX)
                val dimension = FilterDimension.entries.firstOrNull { body.startsWith(it.name + "=") } ?: return@mapNotNull null
                dimension to body.removePrefix(dimension.name + "=")
            }.toMap()

        private fun restoredSelection(restore: SessionSnapshot?, requested: GroupId?): BrowseSelection {
            val restoredGroup = restore?.path?.let { groupFromPath(it) }
            val group = requested ?: restoredGroup
            val options = if (restoredGroup != null && restoredGroup == group) optionsFromPath(restore.path) else emptyMap()
            return BrowseSelection(group = group, options = options)
        }
    }
}













