package fr.swisaif.tayef.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.data.toUserMessage
import fr.swisaif.tayef.domain.catalog.CategoryCover
import fr.swisaif.tayef.domain.catalog.CategoryNode
import fr.swisaif.tayef.domain.catalog.CategoryTree
import fr.swisaif.tayef.domain.catalog.CoverCandidate
import fr.swisaif.tayef.domain.catalog.LiveCategoryRanking
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.history.WatchHistory
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.session.SessionStateManager
import fr.swisaif.tayef.ui.common.reloadOnEachUpdate
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Carte d'un niveau de catégories : catégorie du serveur, regroupement local ([isGroup]) ou regroupement « Reprendre ». */
data class CategoryCardUi(
    val id: String,
    val title: String,
    val count: Int?,
    val hasChildren: Boolean,
    val isGroup: Boolean,
    /** Libellé localisé d'un regroupement local sans nom serveur (« Reprendre », « Tous »). */
    val labelRes: Int? = null,
    /**
     * Miniature de la carte : image de l'élément illustré le mieux noté (puis le plus récent) de la catégorie ou, pour un
     * regroupement, de ses sous-catégories ([CategoryCover]). `null` : la carte garde son icône.
     */
    val imageUrl: String? = null,
)

/**
 * Un niveau de la hiérarchie des catégories d'une section : la racine ([parentId] = `null`) ou les sous-catégories d'un
 * regroupement ou d'une catégorie parente. La hiérarchie est dérivée sans invention ([CategoryTree]) ; les nombres
 * d'éléments viennent d'une seule requête d'index. Rien n'est chargé en mémoire au-delà des catégories.
 */
class CategoriesViewModel(
    private val repository: XtreamRepository,
    private val type: ContentType,
    private val parentId: String?,
    private val sessionState: SessionStateManager,
    private val progress: StateFlow<Map<ProgressKey, ProgressRecord>>,
    private val hidden: StateFlow<Map<HistoryKey, Long>> = MutableStateFlow(emptyMap()),
    private val watchedPolicy: () -> WatchedPolicy,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val error: String? = null,
        val cards: List<CategoryCardUi> = emptyList(),
        /** Nom du regroupement ouvert (sous-niveau), `null` à la racine. */
        val parentTitle: String? = null,
        /** Première actualisation encore en cours : les cartes et les nombres grossissent. */
        val syncing: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    /** Catégories du serveur dont la meilleure miniature illustre chaque carte (clé : identifiant de la carte). */
    private var coverIds: Map<String, List<String>> = emptyMap()

    /** Dernières miniatures candidates lues ; conservées entre deux chargements pour éviter tout clignotement. */
    private var covers: Map<String, CoverCandidate> = emptyMap()

    init {
        load(initial = true)
        viewModelScope.launch {
            // Ticket #66 : un chargement en cours n'est jamais annulé par la mise à jour suivante (voir reloadOnEachUpdate).
            reloadOnEachUpdate(repository.updates(type), current = { loadJob }) { load(initial = false) }
        }
        // La carte « Reprendre » suit l'historique : retrait ou annulation d'un retrait, nouvelle lecture. Seul son nombre
        // compte (la progression change toutes les 10 s pendant une lecture), donc rien ne recharge tant qu'il est identique.
        viewModelScope.launch {
            combine(progress, hidden) { _, _ -> resumeCount() }
                .distinctUntilChanged()
                .drop(1)
                .collect { load(initial = false) }
        }
    }

    fun load(initial: Boolean = true) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (initial) _state.update { it.copy(loading = true, error = null) }
            attempt { repository.categories(type) }
                .onSuccess { server ->
                    val counts = attempt { repository.categoryCounts(type) }.getOrDefault(emptyMap())
                    val syncing = !repository.isComplete(type)
                    val tree = CategoryTree.build(ordered(server))
                    val level: List<CategoryNode>
                    var parentTitle: String? = null
                    if (parentId == null) {
                        level = tree
                    } else {
                        val parent = CategoryTree.find(tree, parentId)
                        parentTitle = parent?.name
                        level = parent?.children.orEmpty()
                    }
                    val cards = ArrayList<CategoryCardUi>()
                    val ids = HashMap<String, List<String>>()
                    if (parentId == null) resumeCard()?.let { cards += it }
                    // Une catégorie parente garde ses propres éléments : première carte « Tous » qui ouvre ses résultats.
                    val parent = parentId?.let { CategoryTree.find(tree, it) }
                    if (parent != null && !parent.isGroup && (counts[parent.id] ?: 0) > 0) {
                        cards += CategoryCardUi(parent.id, "", counts[parent.id], hasChildren = false, isGroup = false, labelRes = R.string.filter_all)
                        ids[parent.id] = listOf(parent.id)
                    }
                    level.forEach { node ->
                        cards += node.toCard(counts)
                        ids[node.id] = CategoryTree.serverIds(node)
                    }
                    coverIds = ids
                    // Les cartes s'affichent aussitôt, avec les miniatures déjà connues ; les nouvelles arrivent ensuite.
                    _state.update { it.copy(loading = false, error = null, cards = cards.withCovers(), parentTitle = parentTitle, syncing = syncing) }
                    publishContext()
                    refreshCovers(ids.values.flatten())
                }
                .onFailure { e ->
                    // Une actualisation qui échoue ne remplace jamais ce qui est déjà affiché.
                    if (_state.value.cards.isEmpty()) _state.update { it.copy(loading = false, error = e.toUserMessage()) }
                }
        }
    }

    /**
     * Lit les miniatures des catégories affichées et les applique aux cartes. Un échec (ou l'absence d'image) n'enlève
     * ni ne retarde aucune carte : elle garde simplement son icône.
     */
    private suspend fun refreshCovers(categoryIds: List<String>) {
        if (categoryIds.isEmpty()) return
        val fresh = attempt { repository.categoryCovers(type, categoryIds) }.getOrNull() ?: return
        covers = fresh
        _state.update { it.copy(cards = it.cards.withCovers()) }
    }

    /** Miniature de chaque carte : le meilleur candidat parmi les catégories du serveur qu'elle représente. */
    private fun List<CategoryCardUi>.withCovers(): List<CategoryCardUi> = map { card ->
        val url = coverIds[card.id]?.let { CategoryCover.bestOf(it, covers) }?.image
        if (card.imageUrl == url) card else card.copy(imageUrl = url)
    }

    /** LIVE : tunisiennes, beIN Sports, événements sportifs puis les autres (D18) ; films et séries : ordre du serveur. */
    private fun ordered(server: List<Category>): List<Category> =
        if (type == ContentType.LIVE) {
            LiveCategoryRanking.rank(server, id = { it.id }, name = { it.name }, parentId = { it.parentId })
        } else {
            server
        }

    private fun CategoryNode.toCard(counts: Map<String?, Int>): CategoryCardUi {
        val total = if (isGroup) children.sumOf { c -> CategoryTree.serverIds(c).sumOf { counts[it] ?: 0 } } else CategoryTree.serverIds(this).sumOf { counts[it] ?: 0 }
        return CategoryCardUi(id, name, total.takeIf { counts.isNotEmpty() }, hasChildren, isGroup)
    }

    /**
     * Regroupement local « Reprendre » : l'historique de visionnage (films, ou séries ayant un épisode commencé) sans les
     * entrées retirées par l'utilisateur, compté sans toucher au catalogue.
     */
    private fun resumeCard(): CategoryCardUi? {
        val count = resumeCount()
        return if (count > 0) CategoryCardUi(RESUME_ID, "", count, hasChildren = false, isGroup = true, labelRes = R.string.action_resume) else null
    }

    private fun resumeCount(): Int {
        if (type == ContentType.LIVE) return 0
        val sourceId = repository.sourceId ?: return 0
        val wanted = if (type == ContentType.MOVIE) ContentType.MOVIE else ContentType.SERIES
        return WatchHistory.entries(sourceId, progress.value.values, watchedPolicy(), hidden.value).count { it.type == wanted }
    }

    /** À appeler à chaque affichage : le contexte publié est celui de ce niveau (restauration D16). */
    fun publishContext() {
        val section = when (type) {
            ContentType.LIVE -> "LIVE"
            ContentType.MOVIE -> "MOVIES"
            ContentType.SERIES -> "SERIES"
        }
        sessionState.update {
            it.copy(section = section, path = listOfNotNull(parentId), scroll = emptyList(), focusKey = null, selected = null)
        }
    }

    companion object {
        /** Identifiant du regroupement local « Reprendre » (le même que celui des résultats). */
        const val RESUME_ID = "local:resume"
    }
}


