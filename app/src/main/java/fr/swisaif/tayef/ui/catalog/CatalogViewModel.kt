package fr.swisaif.tayef.ui.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.CategoryRow
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.toUserMessage
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.history.WatchHistory
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.session.FocusNeighbor
import fr.swisaif.tayef.domain.session.ScrollPosition
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.SessionStateManager
import fr.swisaif.tayef.ui.common.reloadOnEachUpdate
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Films ou séries : catégories, puis éléments d'une catégorie. Les éléments viennent de l'index local par **pages** : la
 * première page s'affiche aussitôt, les suivantes s'ajoutent à mesure que l'écran approche de sa fin ([loadMore]) ;
 * aucune section n'est jamais chargée en entier. Tri « ajouts récents » (date fournie par la source, absente en dernier) ;
 * regroupement local « Reprendre » (repère « Local ») : l'historique de visionnage ([WatchHistory]), sans les entrées
 * retirées par l'utilisateur ([hidden]). Une actualisation remplace les données sur place sans perdre catégorie,
 * défilement ni focus.
 *
 * Deux usages : la liste des catégories ([autoSelect] = `false`, aucune catégorie chargée) et les résultats d'une
 * catégorie ([initialCategoryId]).
 */
class CatalogViewModel(
    private val repository: XtreamRepository,
    private val sessionState: SessionStateManager,
    val type: ContentType,
    private val progress: StateFlow<Map<ProgressKey, ProgressRecord>>,
    private val hidden: StateFlow<Map<HistoryKey, Long>>,
    private val watchedPolicy: () -> WatchedPolicy,
    private val initialCategoryId: String? = null,
    private val autoSelect: Boolean = true,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val error: String? = null,
        val categories: List<CategoryRow> = emptyList(),
        val selectedId: String? = null,
        val itemsLoading: Boolean = false,
        val itemsError: String? = null,
        val items: List<CatalogItem> = emptyList(),
        /** Nombre total d'éléments de la catégorie (la liste affichée n'en contient que les pages chargées). */
        val total: Int = 0,
        val hasMore: Boolean = false,
        /** Première actualisation du catalogue encore en cours : la liste peut grossir sans action de l'utilisateur. */
        val syncing: Boolean = false,
        /** Tri des éléments de la catégorie : ajouts récents (par défaut), titre ou ordre de la source. */
        val order: ItemOrder = ItemOrder.RECENT,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** Dernière affiche survolée : on y revient en fermant la fiche ou après une restauration. */
    var lastFocusedId: String? = null
        private set

    /** Incrémenté quand l'affiche focalisée disparaît pendant une actualisation : l'écran replace le focus sur son voisin. */
    private val _refocus = MutableStateFlow(0)
    val refocus: StateFlow<Int> = _refocus.asStateFlow()

    /** Vrai tant que le focus est dans la grille (renseigné par l'écran). */
    @Volatile
    var gridFocused = false

    /**
     * Vrai entre le retrait d'une entrée d'historique et la mise à jour de la liste : le focus passe alors au voisin de
     * l'entrée retirée même si la fenêtre du menu, encore ouverte un instant, l'a fait quitter la grille.
     */
    @Volatile
    private var removalPending = false

    /** Entrée rétablie à focaliser dès qu'elle est dans la liste (annulation d'un retrait). */
    @Volatile
    private var focusWhenPresent: String? = null

    private val section = if (type == ContentType.MOVIE) "MOVIES" else "SERIES"
    private val browsing = autoSelect || initialCategoryId != null

    /** Cet écran est la liste d'historique (« Reprendre ») : elle reste affichée, vide, quand la dernière entrée est retirée. */
    private val showsHistory = initialCategoryId == RESUME_ID

    /** Contexte à restaurer (une seule fois) : consommé seulement par l'écran de résultats, jamais par la liste de catégories. */
    private val restore: SessionSnapshot? = if (browsing) sessionState.takeLevelRestore(section) else null
    private var restoredCategoryId: String? =
        restore?.path?.firstOrNull()?.takeIf { initialCategoryId == null || it == initialCategoryId }
    private var pendingScroll: ScrollPosition? = restore?.scroll?.firstOrNull { it.level == ITEM_LEVEL }
    private var restoringFocus = restore != null
    private var lastScroll: ScrollPosition? = null

    private var resumeIds: List<String> = emptyList()

    private var loadJob: Job? = null
    private var itemsJob: Job? = null

    @Volatile
    private var loadingMore = false

    init {
        lastFocusedId = restore?.focusKey
        load(initial = true)
        viewModelScope.launch {
            // Ticket #66 : un chargement en cours n'est jamais annulé par la mise à jour suivante (voir reloadOnEachUpdate).
            reloadOnEachUpdate(repository.updates(type), current = { loadJob }) { load(initial = false) }
        }
    }

    fun load(initial: Boolean = true) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (initial) _state.update { it.copy(loading = true, error = null) }
            attempt { repository.categories(type) }
                .onSuccess { server ->
                    val resume = if (browsing) resumeItems() else emptyList()
                    resumeIds = resume.map { it.id }
                    val rows = buildRows(server.map { CategoryRow(it.id, it.name) }, resume.isNotEmpty() || showsHistory)
                    val syncing = !repository.isComplete(type)
                    val target = chooseSelection(rows)
                    _state.update { it.copy(loading = false, error = null, categories = rows, syncing = syncing) }
                    if (target != null) select(target, force = true)
                }
                .onFailure { e ->
                    // Une actualisation qui échoue ne remplace jamais ce qui est déjà affiché.
                    if (_state.value.categories.isEmpty()) _state.update { it.copy(loading = false, error = e.toUserMessage()) }
                }
        }
    }

    private fun buildRows(server: List<CategoryRow>, withResume: Boolean): List<CategoryRow> =
        if (withResume) listOf(CategoryRow(RESUME_ID, "", labelRes = R.string.action_resume, isLocal = true)) + server else server

    private fun chooseSelection(rows: List<CategoryRow>): String? {
        val restored = restoredCategoryId
        val current = _state.value.selectedId
        return when {
            restored != null && rows.any { it.id == restored } -> restored
            current != null && rows.any { it.id == current } -> current
            initialCategoryId != null && rows.any { it.id == initialCategoryId } -> initialCategoryId
            else -> {
                // Catégorie disparue : le contexte restauré est abandonné, on retombe sur le niveau valide le plus proche.
                if (restored != null) dropRestore()
                if (autoSelect) rows.firstOrNull()?.id else null
            }
        }
    }

    private fun dropRestore() {
        restoredCategoryId = null
        pendingScroll = null
        restoringFocus = false
        lastFocusedId = null
    }

    fun select(categoryId: String, force: Boolean = false) {
        val current = _state.value
        if (!force && current.selectedId == categoryId && (current.items.isNotEmpty() || current.itemsLoading)) return
        val inPlace = current.selectedId == categoryId && current.items.isNotEmpty()
        if (current.selectedId != null && current.selectedId != categoryId) {
            lastScroll = null
            if (restoredCategoryId != categoryId) dropRestore()
        }
        itemsJob?.cancel()
        itemsJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    selectedId = categoryId,
                    itemsLoading = !inPlace,
                    itemsError = null,
                    items = if (inPlace) it.items else emptyList(),
                    hasMore = if (inPlace) it.hasMore else false,
                )
            }
            publishContext()
            // Mise à jour sur place : on recharge au moins autant d'éléments que ceux déjà affichés.
            val wanted = when {
                inPlace -> maxOf(PAGE_SIZE, current.items.size)
                restoringFocus -> maxOf(PAGE_SIZE, (pendingScroll?.firstVisibleIndex ?: 0) + PAGE_SIZE)
                else -> PAGE_SIZE
            }
            attempt { loadPage(categoryId, 0, wanted) }
                .onSuccess { (items, total) -> applyItems(items, total) }
                .onFailure { e ->
                    _state.update { it.copy(itemsLoading = false, itemsError = if (inPlace) null else e.toUserMessage()) }
                }
        }
    }

    private suspend fun loadPage(categoryId: String, offset: Int, limit: Int): Pair<List<CatalogItem>, Int> =
        if (categoryId == RESUME_ID) {
            val all = resumeItems()
            all.drop(offset).take(limit) to all.size
        } else {
            repository.catalogPage(type, categoryId, _state.value.order, limit, offset) to
                repository.catalogCount(type, categoryId)
        }

    private fun applyItems(new: List<CatalogItem>, total: Int) {
        val old = _state.value.items
        val focusedId = lastFocusedId
        if (restoringFocus) {
            restoringFocus = false
            val keyValid = focusedId != null && new.any { it.id == focusedId }
            if (!keyValid) {
                lastFocusedId = pendingScroll
                    ?.let { new.getOrNull(it.firstVisibleIndex.coerceIn(0, (new.size - 1).coerceAtLeast(0)))?.id }
            }
        } else if (focusedId != null && old.isNotEmpty() && (gridFocused || removalPending) && new.none { it.id == focusedId }) {
            // L'affiche focalisée a disparu (actualisation, ou retrait de l'historique) : voisin suivant, sinon précédent ;
            // `null` si la liste est vide (l'écran place alors le focus ailleurs).
            lastFocusedId = FocusNeighbor.nearest(old.map { it.id }, new.map { it.id }, focusedId)
            _refocus.update { it + 1 }
        }
        removalPending = false
        focusWhenPresent?.let { wanted ->
            if (new.any { it.id == wanted }) {
                focusWhenPresent = null
                lastFocusedId = wanted
                _refocus.update { it + 1 }
            }
        }
        _state.update { it.copy(itemsLoading = false, itemsError = null, items = new, total = total, hasMore = new.size < total) }
    }

    /** Charge la page suivante de la catégorie affichée ; sans effet si tout est déjà chargé ou si un chargement est en cours. */
    fun loadMore() {
        val st = _state.value
        val category = st.selectedId ?: return
        if (!st.hasMore || st.itemsLoading || loadingMore) return
        loadingMore = true
        viewModelScope.launch {
            attempt { loadPage(category, st.items.size, PAGE_SIZE) }
                .onSuccess { (more, total) ->
                    _state.update { s ->
                        if (s.selectedId != category) {
                            s
                        } else {
                            val seen = s.items.mapTo(HashSet()) { it.id }
                            val merged = s.items + more.filter { it.id !in seen }
                            s.copy(items = merged, total = total, hasMore = merged.size < total)
                        }
                    }
                }
            loadingMore = false
        }
    }

    /** Change le tri et recharge la première page (la liste repart du début). */
    fun setOrder(order: ItemOrder) {
        if (_state.value.order == order) return
        _state.update { it.copy(order = order) }
        lastScroll = null
        dropRestore()
        _state.value.selectedId?.let { select(it, force = true) }
    }

    fun retryItems() {
        _state.value.selectedId?.let { select(it, force = true) }
    }

    /**
     * Progression ou historique mis à jour (retour du lecteur, retrait d'une entrée) : seul le regroupement « Reprendre »
     * est recalculé, et seulement si sa liste a changé ; le reste de l'écran n'est pas touché. Sur l'écran « Reprendre »
     * lui-même, une liste devenue vide reste affichée vide (état vide clair) au lieu de sauter vers une autre catégorie.
     */
    fun onProgressChanged() {
        if (_state.value.loading || !browsing) return
        viewModelScope.launch {
            val resume = resumeItems()
            val ids = resume.map { it.id }
            if (ids == resumeIds) return@launch
            resumeIds = ids
            val server = _state.value.categories.filterNot { it.id == RESUME_ID }
            val rows = buildRows(server, ids.isNotEmpty() || showsHistory)
            _state.update { it.copy(categories = rows) }
            val selected = _state.value.selectedId
            if (selected == RESUME_ID) {
                if (ids.isEmpty() && !showsHistory) rows.firstOrNull()?.let { select(it.id, force = true) } else select(RESUME_ID, force = true)
            }
        }
    }

    /**
     * Une entrée vient d'être retirée de l'historique affiché : à la prochaine mise à jour de la liste, le focus passe à
     * son voisin (suivant d'abord, puis précédent), sans revenir au début.
     */
    fun onHistoryEntryRemoved() {
        removalPending = true
    }

    /** Une entrée retirée est rétablie (annulation) : le focus la rejoint dès qu'elle reparaît dans la liste. */
    fun onHistoryEntryRestored(itemId: String) {
        focusWhenPresent = itemId
    }

    /** Demande à l'écran de replacer le focus sur [lastFocusedId] (fermeture d'un menu contextuel, sans changement de liste). */
    fun requestRefocus() {
        _refocus.update { it + 1 }
    }

    /**
     * L'historique de la source (films commencés, séries ayant un épisode commencé), du plus récent au plus ancien, sans les
     * entrées retirées ; seulement ceux encore au catalogue. Une seule requête par identifiants : aucune section n'est chargée.
     */
    private suspend fun resumeItems(): List<CatalogItem> {
        val sourceId = repository.sourceId ?: return emptyList()
        val wanted = when (type) {
            ContentType.MOVIE, ContentType.SERIES -> type
            ContentType.LIVE -> return emptyList()
        }
        val ids = WatchHistory.entries(sourceId, progress.value.values, watchedPolicy(), hidden.value)
            .filter { it.type == wanted }
            .map { it.contentId }
        if (ids.isEmpty()) return emptyList()
        val found = repository.findItems(type, ids).associateBy { it.id }
        return ids.mapNotNull { found[it] }
    }

    /** Défilement de la grille à restaurer pour [categoryId], une seule fois (après un redémarrage du processus). */
    fun takePendingScroll(categoryId: String?): ScrollPosition? {
        if (categoryId == null || categoryId != restoredCategoryId) return null
        return pendingScroll.also { pendingScroll = null }
    }

    fun onScrolled(index: Int, offsetPx: Int) {
        lastScroll = ScrollPosition(ITEM_LEVEL, index, offsetPx)
        sessionState.update { it.copy(scroll = listOf(ScrollPosition(ITEM_LEVEL, index, offsetPx))) }
    }

    /** À appeler à chaque affichage de la section : le contexte publié doit être celui de cette section. */
    fun publishContext() {
        if (!browsing) {
            sessionState.update { it.copy(section = section, path = emptyList(), scroll = emptyList(), focusKey = null, selected = null) }
            return
        }
        val st = _state.value
        sessionState.update {
            it.copy(
                section = section,
                path = listOfNotNull(st.selectedId ?: initialCategoryId),
                focusKey = lastFocusedId,
                scroll = listOfNotNull(lastScroll),
                selected = null,
            )
        }
    }

    fun onItemFocused(item: CatalogItem) {
        lastFocusedId = item.id
        sessionState.update { it.copy(focusKey = item.id) }
    }

    companion object {
        /** Identifiant du regroupement local « Reprendre » ; n'existe pas dans la source. */
        const val RESUME_ID = "local:resume"
        const val PAGE_SIZE = XtreamRepository.PAGE_SIZE
        private const val ITEM_LEVEL = 1
    }
}

