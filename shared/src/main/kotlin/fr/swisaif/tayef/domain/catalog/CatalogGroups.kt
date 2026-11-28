package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder

/**
 * Grands groupes de la navigation des catalogues. Un groupe ouvre **directement ses contenus** ; ses subdivisions sont des
 * filtres ([FilterOption]), jamais de nouveaux niveaux. Les types de contenu ne se mélangent jamais : un groupe appartient à
 * un seul [type].
 *
 * [key] est stable (restauration de session, routes) : ne jamais le renommer.
 */
enum class GroupId(val key: String, val type: ContentType) {
    /** « Dernières séries » : toutes les séries, ajouts récents d'abord (clé historique conservée). */
    SERIES("series", ContentType.SERIES),
    SERIES_ARABIC("series-arabic", ContentType.SERIES),
    SERIES_ENGLISH("series-english", ContentType.SERIES),
    SERIES_NETFLIX("series-netflix", ContentType.SERIES),
    SERIES_APPLE("series-apple", ContentType.SERIES),
    SERIES_OTHER("series-other", ContentType.SERIES),
    SERIES_ANIME("series-anime", ContentType.SERIES),
    /** « Derniers films » : tous les films, ajouts récents d'abord (ticket #6). */
    MOVIES_LATEST("movies-latest", ContentType.MOVIE),
    ARABIC_MOVIES("movies-arabic", ContentType.MOVIE),
    MOVIES_TUNISIAN("movies-tunisian", ContentType.MOVIE),
    MOVIES_EGYPTIAN("movies-egyptian", ContentType.MOVIE),
    MOVIES_ANIMATION("movies-animation", ContentType.MOVIE),
    /** « Les mieux notés de tous les temps » : parmi les films du catalogue, note de la source ([MovieRating]). */
    MOVIES_TOP_RATED("movies-top-rated", ContentType.MOVIE),
    OTHER_MOVIES("movies-other", ContentType.MOVIE),

    LIVE_MAGHREB("live-maghreb", ContentType.LIVE),
    /** « Replay » : seulement les chaînes qui annoncent un rattrapage (ticket #146). */
    LIVE_REPLAY("live-replay", ContentType.LIVE),
    LIVE_BEIN("live-bein", ContentType.LIVE),
    LIVE_SPORT("live-sport", ContentType.LIVE),
    LIVE_NEWS("live-news", ContentType.LIVE),
    LIVE_ENTERTAINMENT("live-entertainment", ContentType.LIVE),
    LIVE_DOC_KIDS("live-doc-kids", ContentType.LIVE),
    LIVE_ALL("live-all", ContentType.LIVE),
    ;

    companion object {
        fun fromKey(key: String?): GroupId? = entries.firstOrNull { it.key == key }
    }
}

/** Dimensions de filtre. Langue et plateforme sont **indépendantes** : un contenu peut être des deux, aucune n'exclut l'autre. */
enum class FilterDimension { LANGUAGE, PLATFORM, COUNTRY, COMPETITION, THEME, CATEGORY }

/**
 * Libellés connus des filtres. Un libellé de plateforme ne désigne qu'un **nom de catégorie de la source** : il n'indique ni
 * partenariat ni attribution vérifiée du contenu.
 */
enum class FilterKey(val id: String, val dimension: FilterDimension) {
    LANG_ENGLISH("lang:en", FilterDimension.LANGUAGE),
    LANG_FRENCH("lang:fr", FilterDimension.LANGUAGE),
    LANG_ARABIC("lang:ar", FilterDimension.LANGUAGE),
    LANG_TURKISH("lang:tr", FilterDimension.LANGUAGE),

    PLATFORM_NETFLIX("platform:netflix", FilterDimension.PLATFORM),
    PLATFORM_APPLE("platform:apple", FilterDimension.PLATFORM),
    PLATFORM_DISNEY("platform:disney", FilterDimension.PLATFORM),
    PLATFORM_PRIME("platform:prime", FilterDimension.PLATFORM),
    PLATFORM_HBO("platform:hbo", FilterDimension.PLATFORM),
    PLATFORM_PARAMOUNT("platform:paramount", FilterDimension.PLATFORM),
    PLATFORM_SHAHID("platform:shahid", FilterDimension.PLATFORM),

    COUNTRY_TUNISIA("country:tn", FilterDimension.COUNTRY),
    COUNTRY_ALGERIA("country:dz", FilterDimension.COUNTRY),
    COUNTRY_MOROCCO("country:ma", FilterDimension.COUNTRY),
    COUNTRY_LIBYA("country:ly", FilterDimension.COUNTRY),
    COUNTRY_MAURITANIA("country:mr", FilterDimension.COUNTRY),

    COMPETITION_WORLD_CUP("competition:world-cup", FilterDimension.COMPETITION),
    COMPETITION_CHAMPIONS("competition:champions-league", FilterDimension.COMPETITION),
    COMPETITION_EUROPA("competition:europa-league", FilterDimension.COMPETITION),
    COMPETITION_AFCON("competition:afcon", FilterDimension.COMPETITION),
    COMPETITION_ARAB_CUP("competition:arab-cup", FilterDimension.COMPETITION),
    COMPETITION_OLYMPICS("competition:olympics", FilterDimension.COMPETITION),

    THEME_DOCUMENTARY("theme:documentary", FilterDimension.THEME),
    THEME_KIDS("theme:kids", FilterDimension.THEME),
    ;

    companion object {
        fun fromId(id: String?): FilterKey? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Une valeur d'un filtre. [label] : soit un libellé connu ([FilterKey]), soit le **nom d'origine** d'une catégorie du
 * serveur ([categoryName], jamais modifié). [categoryIds] : catégories du serveur retenues (non vides : une option sans
 * contenu n'existe pas).
 */
data class FilterOption(
    val id: String,
    val dimension: FilterDimension,
    val key: FilterKey?,
    val categoryName: String?,
    val categoryIds: Set<String>,
    val itemCount: Int,
)

/** Un grand groupe prêt à être affiché : ses catégories, ses filtres et le nombre de contenus qu'il rassemble. */
data class GroupSpec(
    val id: GroupId,
    /** Catégories du serveur qui le composent (`Only`) ou qu'il exclut (`AllExcept`) ; `All` pour tout le catalogue. */
    val scope: CategoryScope,
    val itemCount: Int,
    val filters: List<FilterOption>,
    /** Catégories dont les contenus passent en premier (Maghreb : tunisiennes d'abord) ; vide : ordre normal. */
    val priorityCategoryIds: Set<String> = emptySet(),
    /** Ordre propre au groupe (« Les mieux notés » : note) ; `null` : ordre par défaut de la section. */
    val order: ItemOrder? = null,
    /** Seulement les contenus avec une note exploitable ([MovieRating]). */
    val ratedOnly: Boolean = false,
    /** Seulement les chaînes qui annoncent un rattrapage (« Replay », ticket #146). */
    val catchUpOnly: Boolean = false,
) {
    /** Dimensions présentes, dans l'ordre d'affichage. */
    val dimensions: List<FilterDimension> get() = filters.map { it.dimension }.distinct()

    fun optionsOf(dimension: FilterDimension): List<FilterOption> = filters.filter { it.dimension == dimension }

    /**
     * Catégories retenues par ce groupe et les [selected] options (une par dimension, au plus) : intersection du groupe et
     * de chaque option choisie. Sans option, le groupe seul.
     */
    fun scopeFor(selected: Collection<FilterOption>): CategoryScope {
        if (selected.isEmpty()) return scope
        val chosen = selected.map { it.categoryIds }.reduce { a, b -> a intersect b }
        return when (scope) {
            CategoryScope.All -> CategoryScope.Only(chosen)
            is CategoryScope.Only -> CategoryScope.Only(chosen intersect scope.ids)
            is CategoryScope.AllExcept -> CategoryScope.Only(chosen - scope.ids)
        }
    }
}

/** Les groupes d'une section, dans l'ordre d'affichage (jamais de groupe vide). */
data class SectionLayout(val type: ContentType, val groups: List<GroupSpec>) {
    fun group(id: GroupId): GroupSpec? = groups.firstOrNull { it.id == id }
}

