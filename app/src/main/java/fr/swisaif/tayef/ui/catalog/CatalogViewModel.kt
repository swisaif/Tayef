package fr.swisaif.tayef.ui.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.CategoryRow
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.SessionStore
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.toUserMessage
import fr.swisaif.tayef.domain.catalog.RecentSort
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.WatchStatus
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.session.FocusNeighbor
import fr.swisaif.tayef.domain.session.ScrollPosition
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.SessionStateManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Films ou séries : catégories à gauche, grille d'affiches à droite.
 * Tri par défaut « ajouts récents » (date fournie par la source) ; regroupement local « Reprendre » (repère « Local »)
 * pour les contenus commencés. Les données viennent du cache local ; une actualisation les remplace sur place sans
 * perdre catégorie, défilement ni focus.
 */
class CatalogViewModel(
    private val repository: XtreamRepository,
    private val session: SessionStore,
    private val sessionState: SessionStateManager,
    val type: ContentType,
    private val progress: StateFlow<Map<ProgressKey, ProgressRecord>>,
    private val watchedPolicy: () -> WatchedPolicy,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val error: String? = null,
        val categories: List<CategoryRow> = emptyList(),
        val selectedId: String? = null,
        val itemsLoading: Boolean = false,
        val itemsError: String? = null,
        val items: List<CatalogItem> = emptyList(),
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

    val favoriteKeys: StateFlow<Set<String>> = session.favorites
        .map { list -> list.mapTo(HashSet()) { it.key } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val section = if (type == ContentType.MOVIE) "MOVIES" else "SERIES"
    private val restore: SessionSnapshot? = sessionState.takeLevelRestore(section)
    private var restoredCategoryId: String? = restore?.path?.firstOrNull()
    private var pendingScroll: ScrollPosition? = restore?.scroll?.firstOrNull { it.level == ITEM_LEVEL }
    private var restoringFocus = restore != null
    private var lastScroll: ScrollPosition? = null

    private var resumeIds: List<String> = emptyList()

    private var loadJob: Job? = null
    private var itemsJob: Job? = null

    init {
        lastFocusedId = restore?.focusKey
        load(initial = true)
        viewModelScope.launch {
            var seen = repository.updates(type).value
            repository.updates(type).collect { version ->
                if (version != seen) {
                    seen = version
                    load(initial = false)
                }
            }
        }
    }

    fun load(initial: Boolean = true) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (initial) _state.update { it.copy(loading = true, error = null) }
            attempt { repository.categories(type) }
                .onSuccess { server ->
                    val resume = resumeItems()
                    resumeIds = resume.map { it.id }
                    val rows = buildRows(server.map { CategoryRow(it.id, it.name) }, resume.isNotEmpty())
                    val target = chooseSelection(rows)
                    _state.update { it.copy(loading = false, error = null, categories = rows) }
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
            else -> {
                // Catégorie disparue : le contexte restauré est abandonné, on retombe sur le niveau valide le plus proche.
                if (restored != null) dropRestore()
                rows.firstOrNull()?.id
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
                )
            }
            publishContext()
            attempt { itemsOf(categoryId) }
                .onSuccess { items -> applyItems(items) }
                .onFailure { e ->
                    _state.update { it.copy(itemsLoading = false, itemsError = if (inPlace) null else e.toUserMessage()) }
                }
        }
    }

    private suspend fun itemsOf(categoryId: String): List<CatalogItem> =
        if (categoryId == RESUME_ID) {
            resumeItems()
        } else {
            RecentSort.sort(repository.catalog(type, categoryId)) { it.addedAt }
        }

    private fun applyItems(new: List<CatalogItem>) {
        val old = _state.value.items
        val focusedId = lastFocusedId
        if (restoringFocus) {
            restoringFocus = false
            val keyValid = focusedId != null && new.any { it.id == focusedId }
            if (!keyValid) {
                lastFocusedId = pendingScroll
                    ?.let { new.getOrNull(it.firstVisibleIndex.coerceIn(0, (new.size - 1).coerceAtLeast(0)))?.id }
            }
        } else if (focusedId != null && old.isNotEmpty() && gridFocused && new.none { it.id == focusedId }) {
            lastFocusedId = FocusNeighbor.nearest(old.map { it.id }, new.map { it.id }, focusedId)
            _refocus.update { it + 1 }
        }
        _state.update { it.copy(itemsLoading = false, itemsError = null, items = new) }
    }

    fun retryItems() {
        _state.value.selectedId?.let { select(it, force = true) }
    }

    /**
     * Progression mise à jour (au retour du lecteur) : seul le regroupement « Reprendre » est recalculé, et seulement si
     * sa liste a changé ; le reste de l'écran n'est pas touché.
     */
    fun onProgressChanged() {
        if (_state.value.loading) return
        viewModelScope.launch {
            val resume = resumeItems()
            val ids = resume.map { it.id }
            if (ids == resumeIds) return@launch
            resumeIds = ids
            val server = _state.value.categories.filterNot { it.id == RESUME_ID }
            val rows = buildRows(server, ids.isNotEmpty())
            _state.update { it.copy(categories = rows) }
            val selected = _state.value.selectedId
            if (selected == RESUME_ID) {
                if (ids.isEmpty()) rows.firstOrNull()?.let { select(it.id, force = true) } else select(RESUME_ID, force = true)
            }
        }
    }

    /** Films commencés, ou séries ayant un épisode commencé, du plus récent au plus ancien ; seulement ceux encore au catalogue. */
    private suspend fun resumeItems(): List<CatalogItem> {
        val sourceId = repository.sourceId ?: return emptyList()
        val policy = watchedPolicy()
        val started = progress.value.values.filter { it.sourceId == sourceId && policy.status(it) == WatchStatus.STARTED }
        return when (type) {
            ContentType.MOVIE -> started
                .filter { it.type == ProgressType.MOVIE }
                .sortedByDescending { it.updatedAt }
                .mapNotNull { repository.findItem(ContentType.MOVIE, it.contentId) }
            ContentType.SERIES -> started
                .filter { it.type == ProgressType.EPISODE && it.seriesId != null }
                .groupBy { it.seriesId!! }
                .mapValues { (_, records) -> records.maxOf { it.updatedAt } }
                .entries.sortedByDescending { it.value }
                .mapNotNull { repository.findItem(ContentType.SERIES, it.key) }
            ContentType.LIVE -> emptyList()
        }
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
        val st = _state.value
        sessionState.update {
            it.copy(
                section = section,
                path = listOfNotNull(st.selectedId),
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

    fun toggleFavorite(item: CatalogItem) {
        viewModelScope.launch {
            session.toggleFavorite(FavoriteItem(item.type, item.id, item.title, item.image, item.extension))
        }
    }

    companion object {
        /** Identifiant du regroupement local « Reprendre » ; n'existe pas dans la source. */
        const val RESUME_ID = "local:resume"
        private const val ITEM_LEVEL = 1
    }
}
