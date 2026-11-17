package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.CatalogQuery
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder

/** Les deux « mondes » de la navigation : le direct, et la vidéo à la demande (Séries, Films arabes, Autres catégories). */
enum class BrowseFamily(val types: List<ContentType>) {
    LIVE(listOf(ContentType.LIVE)),

    /** Séries seulement : la tuile SÉRIES ne propose jamais de groupe de films (ticket #24). */
    SERIES(listOf(ContentType.SERIES)),

    /** Films seulement : la tuile FILMS ne propose jamais de groupe de séries (ticket #24). */
    MOVIES(listOf(ContentType.MOVIE)),
    ;

    companion object {
        fun of(type: ContentType): BrowseFamily = when (type) {
            ContentType.LIVE -> LIVE
            ContentType.SERIES -> SERIES
            ContentType.MOVIE -> MOVIES
        }
    }
}

/** Sous-ensemble personnel affiché dans le groupe courant : tout, les favoris, ou les chaînes regardées récemment. */
enum class Subset { ALL, FAVORITES, RECENT }

/** Raccourci principal affiché côte à côte ; [spec] vaut `null` tant que le catalogue de sa section n'est pas connu. */
data class Shortcut(val id: GroupId, val spec: GroupSpec?)

/**
 * Choix de l'utilisateur sur un écran de catalogue : un groupe, au plus une valeur par dimension de filtre, et un
 * sous-ensemble personnel. Immuable et sans dépendance Android : toutes les transitions sont testées en JVM.
 *
 * Les filtres appartiennent à un groupe : changer de groupe les efface (une valeur de « Netflix » n'a aucun sens dans
 * « Aflem 3arabi »). Le sous-ensemble (favoris) est conservé d'un groupe à l'autre.
 */
data class BrowseSelection(
    val group: GroupId? = null,
    /** Dimension → identifiant de l'option choisie ([FilterOption.id]). */
    val options: Map<FilterDimension, String> = emptyMap(),
    val subset: Subset = Subset.ALL,
) {
    /** Nombre de filtres actifs, sous-ensemble compris (pastille du bouton « Filtres »). */
    val activeCount: Int get() = options.size + if (subset != Subset.ALL) 1 else 0

    val isFiltered: Boolean get() = activeCount > 0

    fun withGroup(next: GroupId): BrowseSelection = if (next == group) this else BrowseSelection(group = next, subset = subset)

    /** Choisit [option] ; la choisir de nouveau la retire (« Toutes » de sa dimension). */
    fun toggle(option: FilterOption): BrowseSelection =
        if (options[option.dimension] == option.id) {
            copy(options = options - option.dimension)
        } else {
            copy(options = options + (option.dimension to option.id))
        }

    fun clear(dimension: FilterDimension): BrowseSelection = copy(options = options - dimension)

    fun withSubset(next: Subset): BrowseSelection = copy(subset = if (subset == next) Subset.ALL else next)

    /** Réinitialiser : plus aucun filtre ni sous-ensemble, le groupe reste. */
    fun reset(): BrowseSelection = BrowseSelection(group = group)

    /** Retire les options qui n'existent plus dans [spec] (catalogue actualisé) : jamais un filtre fantôme. */
    fun pruned(spec: GroupSpec?): BrowseSelection {
        if (spec == null) return copy(options = emptyMap())
        val valid = options.filter { (dimension, id) -> spec.filters.any { it.dimension == dimension && it.id == id } }
        return if (valid.size == options.size) this else copy(options = valid)
    }

    /** Options choisies, résolues dans [spec]. */
    fun resolved(spec: GroupSpec): List<FilterOption> =
        options.mapNotNull { (dimension, id) -> spec.filters.firstOrNull { it.dimension == dimension && it.id == id } }
}

/** Construction des raccourcis et de la requête à partir de la sélection : pure, sans réseau ni base. */
object BrowseQueries {

    /**
     * Raccourcis principaux de la section, dans l'ordre demandé (une section ne mélange jamais séries et films) ; un groupe vide d'une
     * section **connue** est masqué ; tant qu'une section n'est pas connue (première actualisation en cours), ses raccourcis
     * restent proposés pour que l'on puisse passer d'un univers à l'autre sans attendre. Direct : les groupes calculés.
     */
    fun shortcuts(family: BrowseFamily, layouts: Map<ContentType, SectionLayout>): List<Shortcut> = when (family) {
        BrowseFamily.LIVE -> layouts[ContentType.LIVE]?.groups.orEmpty().map { Shortcut(it.id, it) }
        BrowseFamily.SERIES -> ordered(SERIES_ORDER, layouts)
        BrowseFamily.MOVIES -> ordered(MOVIES_ORDER, layouts)
    }

    /**
     * Groupe à ouvrir : celui demandé s'il existe, sinon le **raccourci correspondant** à la section d'où l'on vient
     * (Séries → Dernières séries ; Films → Derniers films ; Direct → le premier groupe).
     */
    fun initialGroup(type: ContentType, requested: GroupId?, shortcuts: List<Shortcut>): GroupId? {
        if (requested != null && shortcuts.any { it.id == requested }) return requested
        val preferred = when (type) {
            ContentType.SERIES -> listOf(GroupId.SERIES)
            ContentType.MOVIE -> listOf(GroupId.MOVIES_LATEST, GroupId.ARABIC_MOVIES, GroupId.OTHER_MOVIES)
            ContentType.LIVE -> emptyList()
        }
        return preferred.firstOrNull { p -> shortcuts.any { it.id == p } } ?: shortcuts.firstOrNull()?.id
    }

    private fun ordered(order: List<GroupId>, layouts: Map<ContentType, SectionLayout>): List<Shortcut> = order.mapNotNull { id ->
        val layout = layouts[id.type]
        when {
            // Section pas encore connue : seuls ses raccourcis historiques sont proposés (pas de groupe thématique supposé).
            layout == null -> if (id in PROVISIONAL) Shortcut(id, null) else null
            else -> layout.group(id)?.let { Shortcut(id, it) }
        }
    }

    /** Ordre exact des groupes de séries (ticket #5). */
    private val SERIES_ORDER = listOf(
        GroupId.SERIES, GroupId.SERIES_ARABIC, GroupId.SERIES_ENGLISH, GroupId.SERIES_NETFLIX, GroupId.SERIES_APPLE,
        GroupId.SERIES_OTHER, GroupId.SERIES_ANIME,
    )

    /** Ordre exact des groupes de films (ticket #6). */
    private val MOVIES_ORDER = listOf(
        GroupId.MOVIES_LATEST, GroupId.ARABIC_MOVIES, GroupId.MOVIES_TUNISIAN, GroupId.MOVIES_EGYPTIAN,
        GroupId.MOVIES_ANIMATION, GroupId.MOVIES_TOP_RATED, GroupId.OTHER_MOVIES,
    )

    /** Raccourcis proposés tant que leur section n'est pas connue (première actualisation en cours). */
    private val PROVISIONAL = setOf(GroupId.SERIES, GroupId.MOVIES_LATEST)

    /** Ordre par défaut : ajouts récents (vidéo), ordre du serveur (Direct : une chaîne n'a pas de date d'ajout utile). */
    fun defaultOrder(type: ContentType): ItemOrder = if (type == ContentType.LIVE) ItemOrder.SOURCE else ItemOrder.RECENT

    /**
     * Ticket #93 : films et séries proposent « Ordre de la source » en plus des ajouts récents (le défaut), sauf un groupe à
     * ordre imposé (« Les mieux notés »). Le Direct suit déjà l'ordre de la source.
     */
    fun offersOrderChoice(spec: GroupSpec?): Boolean = spec != null && spec.id.type != ContentType.LIVE && spec.order == null

    /** Ordre choisi pour [spec] : l'ordre de la source si [sourceOrder] et si le groupe le permet, sinon `null` (défaut). */
    fun chosenOrder(spec: GroupSpec?, sourceOrder: Boolean): ItemOrder? =
        if (sourceOrder && offersOrderChoice(spec)) ItemOrder.SOURCE else null

    /**
     * Requête du groupe sélectionné, avec ses filtres et son sous-ensemble ; `null` si le groupe n'existe pas (encore).
     * [subsetIds] : identifiants serveur des favoris (ou des récentes) du type du groupe ; vide = aucun résultat.
     */
    fun query(
        sourceId: String,
        selection: BrowseSelection,
        spec: GroupSpec?,
        subsetIds: Set<String>,
        order: ItemOrder? = null,
    ): CatalogQuery? {
        spec ?: return null
        val type = spec.id.type
        return CatalogQuery(
            sourceId = sourceId,
            type = type,
            categories = spec.scopeFor(selection.resolved(spec)),
            ids = if (selection.subset == Subset.ALL) null else subsetIds,
            order = order ?: spec.order ?: defaultOrder(type),
            // Variantes d'une chaîne et versions d'une même œuvre (#109) : une seule carte, les autres depuis la fiche.
            // « Replay » : chaque chaîne avec rattrapage, la variante qui l'annonce n'étant pas toujours la principale.
            collapseVariants = !spec.catchUpOnly,
            priorityCategoryIds = if (selection.options.isEmpty()) spec.priorityCategoryIds else emptySet(),
            ratedOnly = spec.ratedOnly,
            catchUpOnly = spec.catchUpOnly,
        )
    }
}

