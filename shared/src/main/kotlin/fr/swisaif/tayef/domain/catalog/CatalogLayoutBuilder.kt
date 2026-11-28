package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder

/**
 * Construit les grands groupes et leurs filtres à partir des **catégories du serveur et de leurs effectifs** (jamais des
 * contenus eux-mêmes : tout est décidé sur quelques centaines de noms, pas sur le catalogue). Règles dans
 * [CatalogGroupRules] et `LiveCategoryRules` (D18).
 *
 * Invariants (testés) :
 * - **aucun contenu perdu** : Films = « Aflem 3arabi » + « Autres catégories » (tout le reste, éléments sans catégorie
 *   compris) ; Séries = toutes ; Live = « Toutes les chaînes » inclut les non classées ;
 * - **aucun groupe vide** ni groupe qui ne contiendrait qu'un autre groupe ;
 * - une catégorie du serveur n'appartient qu'à un seul groupe thématique Live (premier gagnant), jamais deux ;
 * - noms et identifiants du serveur conservés ; rien n'est renommé, fusionné ni inventé ;
 * - langue et plateforme sont des dimensions **distinctes** ;
 * - aucun filtre « année » : la liste du serveur ne fournit que la date d'ajout, qui n'est pas l'année de sortie.
 */
object CatalogLayoutBuilder {

    fun build(
        type: ContentType,
        categories: List<Category>,
        counts: Map<String?, Int>,
        rules: LiveCategoryRules = LiveCategoryRules.DEFAULT,
        /** Films avec une note exploitable ([MovieRating]) dans l'index local : 0 = pas de groupe « Les mieux notés ». */
        ratedCount: Int = 0,
        /** Chaînes qui annoncent un rattrapage, par catégorie (index local) : vide = pas de groupe « Replay ». */
        catchUpCounts: Map<String?, Int> = emptyMap(),
    ): SectionLayout = when (type) {
        ContentType.SERIES -> SectionLayout(type, series(categories, counts))
        ContentType.MOVIE -> SectionLayout(type, movies(categories, counts, ratedCount))
        ContentType.LIVE -> SectionLayout(type, live(categories, counts, rules, catchUpCounts))
    }

    // ----------------------------------------------------------------- Séries

    /**
     * Groupes de séries, dans l'ordre exact du ticket #5 : Dernières séries (toutes, ajouts récents d'abord), Séries arabes,
     * Anglais / International, Netflix, Apple TV+, Autres catégories, Anime.
     *
     * - Langue et plateforme sont des dimensions **distinctes** : une catégorie « Netflix EN » est dans Anglais *et* Netflix
     *   (recoupement utile), jamais deux fois dans le même groupe (un groupe est un ensemble de catégories).
     * - Netflix / Apple TV+ : seulement si le **nom de la catégorie du serveur** le dit ; aucune attribution inventée.
     * - « Autres catégories » : tout ce qui n'est dans aucun groupe thématique, éléments sans catégorie compris.
     * - Aucun groupe vide ; un groupe thématique qui contiendrait toutes les séries ferait doublon avec « Dernières séries » :
     *   il est omis. « Dernières séries » donne toujours accès à toutes les séries (filtres langue et plateforme conservés).
     */
    private fun series(categories: List<Category>, counts: Map<String?, Int>): List<GroupSpec> {
        val total = counts.values.sum()
        if (total <= 0) return emptyList()
        val visible = withItems(categories, counts)
        val filters = languageOptions(visible, counts) + platformOptions(visible, counts)
        val groups = arrayListOf(GroupSpec(GroupId.SERIES, CategoryScope.All, total, filters))

        fun idsOf(matcher: NameMatcher) = visible.filter { matcher.matches(it.name) }.mapTo(LinkedHashSet()) { it.id }
        val platform = CatalogGroupRules.PLATFORMS.toMap()
        val arabic = idsOf(CatalogGroupRules.ARABIC_SERIES)
        val english = idsOf(CatalogGroupRules.ENGLISH)
        val netflix = platform[FilterKey.PLATFORM_NETFLIX]?.let(::idsOf).orEmpty()
        val apple = platform[FilterKey.PLATFORM_APPLE]?.let(::idsOf).orEmpty()
        val anime = idsOf(CatalogGroupRules.ANIME)
        val claimed = arabic + english + netflix + apple + anime

        fun themed(id: GroupId, ids: Set<String>): GroupSpec? {
            val n = count(ids, counts)
            if (n <= 0 || n >= total) return null
            val cats = visible.filter { it.id in ids }
            return GroupSpec(id, CategoryScope.Only(ids), n, categoryOptions(cats, counts))
        }

        val otherCount = total - count(claimed, counts)
        val other = if (otherCount > 0 && otherCount < total) {
            GroupSpec(GroupId.SERIES_OTHER, CategoryScope.AllExcept(claimed), otherCount, categoryOptions(visible.filter { it.id !in claimed }, counts))
        } else {
            null
        }

        groups += listOfNotNull(
            themed(GroupId.SERIES_ARABIC, arabic),
            themed(GroupId.SERIES_ENGLISH, english),
            themed(GroupId.SERIES_NETFLIX, netflix),
            themed(GroupId.SERIES_APPLE, apple),
            other,
            themed(GroupId.SERIES_ANIME, anime),
        )
        return groups
    }

    private fun platformOptions(categories: List<Category>, counts: Map<String?, Int>): List<FilterOption> =
        CatalogGroupRules.PLATFORMS.mapNotNull { (key, matcher) -> keyedOption(key, categories, counts) { matcher.matches(it.name) } }

    // ------------------------------------------------------------------ Films

    /**
     * Groupes de films, dans l'ordre exact du ticket #6 : Derniers films, Films arabes, Films tunisiens, Films égyptiens,
     * Films d'animation, Les mieux notés de tous les temps, Autres catégories.
     *
     * - « Derniers films » : tous les films, toutes origines, ajouts récents d'abord (jamais l'année de sortie).
     * - Origine et animation : d'après le **nom de la catégorie du serveur** seulement ; recoupements utiles autorisés
     *   (« Films tunisiens » peut aussi être « arabe »), jamais deux fois dans un même groupe ; en cas de doute, la catégorie
     *   reste dans « Autres catégories » (classement plus général).
     * - « Les mieux notés » : films notés de l'index local ([ratedCount] > 0), triés par note ([MovieRating]) ; sans note
     *   exploitable, le groupe n'existe pas (aucun classement fabriqué).
     * - « Autres catégories » : tout ce qui n'a ni origine ni animation reconnue, films sans catégorie compris.
     * - Filtres de langue et de plateforme (ticket #92) sur « Derniers films » et « Autres catégories », mêmes règles que les
     *   séries (nom de la catégorie du serveur seulement) ; une dimension n'est proposée que si elle distingue au moins deux
     *   valeurs.
     * - Aucun groupe vide ; un groupe identique à « Derniers films » est omis.
     */
    private fun movies(categories: List<Category>, counts: Map<String?, Int>, ratedCount: Int): List<GroupSpec> {
        val total = counts.values.sum()
        if (total <= 0) return emptyList()
        val visible = withItems(categories, counts)

        fun idsOf(matcher: NameMatcher) = visible.filter { matcher.matches(it.name) }.mapTo(LinkedHashSet()) { it.id }
        val arabic = idsOf(CatalogGroupRules.ARABIC_MOVIES)
        val tunisian = idsOf(CatalogGroupRules.TUNISIAN_MOVIES)
        val egyptian = idsOf(CatalogGroupRules.EGYPTIAN_MOVIES)
        val animation = idsOf(CatalogGroupRules.ANIMATION_MOVIES)
        val claimed = arabic + tunisian + egyptian + animation

        fun themed(id: GroupId, ids: Set<String>): GroupSpec? {
            val n = count(ids, counts)
            if (n <= 0 || n >= total) return null
            return GroupSpec(id, CategoryScope.Only(ids), n, categoryOptions(visible.filter { it.id in ids }, counts))
        }

        val groups = arrayListOf(GroupSpec(GroupId.MOVIES_LATEST, CategoryScope.All, total, languageAndPlatformOptions(visible, counts)))
        groups += listOfNotNull(
            themed(GroupId.ARABIC_MOVIES, arabic),
            themed(GroupId.MOVIES_TUNISIAN, tunisian),
            themed(GroupId.MOVIES_EGYPTIAN, egyptian),
            themed(GroupId.MOVIES_ANIMATION, animation),
        )
        if (ratedCount > 0) {
            groups += GroupSpec(GroupId.MOVIES_TOP_RATED, CategoryScope.All, ratedCount, emptyList(), order = ItemOrder.RATING, ratedOnly = true)
        }
        val otherCount = total - count(claimed, counts)
        if (otherCount > 0 && otherCount < total) {
            // Le reste du catalogue, éléments sans catégorie compris : `AllExcept`, jamais une liste de toutes les autres.
            val others = visible.filter { it.id !in claimed }
            groups += GroupSpec(
                GroupId.OTHER_MOVIES,
                CategoryScope.AllExcept(claimed),
                otherCount,
                languageAndPlatformOptions(others, counts) + categoryOptions(others, counts),
            )
        }
        return groups
    }

    /** Langue puis plateforme, chacune seulement si elle distingue au moins deux valeurs (ticket #92). */
    private fun languageAndPlatformOptions(categories: List<Category>, counts: Map<String?, Int>): List<FilterOption> =
        languageOptionsIfMixed(categories, counts) + (platformOptions(categories, counts).takeIf { it.size >= 2 } ?: emptyList())

    /** Une option par catégorie du serveur ayant des contenus (nom d'origine) : le « genre » quand la source le porte. */
    private fun categoryOptions(categories: List<Category>, counts: Map<String?, Int>): List<FilterOption> =
        if (categories.size < 2) {
            emptyList()
        } else {
            categories.map { c ->
                FilterOption("category:${c.id}", FilterDimension.CATEGORY, null, c.name, setOf(c.id), counts[c.id] ?: 0)
            }
        }

    // ------------------------------------------------------------------- Live

    private fun live(
        categories: List<Category>,
        counts: Map<String?, Int>,
        rules: LiveCategoryRules,
        catchUpCounts: Map<String?, Int>,
    ): List<GroupSpec> {
        val total = counts.values.sum()
        if (total <= 0) return emptyList()
        val visible = withItems(categories, counts)

        class Placed(val category: Category, val group: GroupId, val tunisian: Boolean, val eventIndex: Int)

        val placed = visible.map { c ->
            val classified = rules.classify(c.name)
            val tunisian = classified.group == LiveGroup.TUNISIAN || CatalogGroupRules.TUNISIA_CODE.matches(c.name)
            val group = when {
                tunisian -> GroupId.LIVE_MAGHREB
                CatalogGroupRules.MAGHREB_COUNTRIES.any { it.second.matches(c.name) } || CatalogGroupRules.MAGHREB_GENERAL.matches(c.name) -> GroupId.LIVE_MAGHREB
                classified.group == LiveGroup.BEIN -> GroupId.LIVE_BEIN
                classified.group == LiveGroup.SPORT_EVENT || CatalogGroupRules.SPORT.matches(c.name) -> GroupId.LIVE_SPORT
                CatalogGroupRules.NEWS.matches(c.name) -> GroupId.LIVE_NEWS
                CatalogGroupRules.ENTERTAINMENT.matches(c.name) -> GroupId.LIVE_ENTERTAINMENT
                CatalogGroupRules.DOCUMENTARY.matches(c.name) || CatalogGroupRules.KIDS.matches(c.name) -> GroupId.LIVE_DOC_KIDS
                else -> null
            }
            Placed(c, group ?: GroupId.LIVE_ALL, tunisian, if (classified.group == LiveGroup.SPORT_EVENT) classified.eventIndex else -1)
        }
        fun members(group: GroupId) = placed.filter { it.group == group }

        val groups = ArrayList<GroupSpec>()

        members(GroupId.LIVE_MAGHREB).takeIf { it.isNotEmpty() }?.let { m ->
            val cats = m.map { it.category }
            val tunisianIds = m.filter { it.tunisian }.mapTo(LinkedHashSet()) { it.category.id }
            val countries = ArrayList<FilterOption>()
            if (tunisianIds.isNotEmpty()) {
                countries += FilterOption(FilterKey.COUNTRY_TUNISIA.id, FilterDimension.COUNTRY, FilterKey.COUNTRY_TUNISIA, null, tunisianIds, count(tunisianIds, counts))
            }
            val claimed = HashSet(tunisianIds)
            CatalogGroupRules.MAGHREB_COUNTRIES.forEach { (key, matcher) ->
                val ids = cats.filter { it.id !in claimed && matcher.matches(it.name) }.mapTo(LinkedHashSet()) { it.id }
                if (ids.isNotEmpty()) {
                    claimed += ids
                    countries += FilterOption(key.id, FilterDimension.COUNTRY, key, null, ids, count(ids, counts))
                }
            }
            val ids = cats.mapTo(LinkedHashSet()) { it.id }
            groups += GroupSpec(GroupId.LIVE_MAGHREB, CategoryScope.Only(ids), count(ids, counts), countries, priorityCategoryIds = tunisianIds)
        }

        members(GroupId.LIVE_BEIN).takeIf { it.isNotEmpty() }?.let { m ->
            val cats = m.map { it.category }
            val ids = cats.mapTo(LinkedHashSet()) { it.id }
            groups += GroupSpec(GroupId.LIVE_BEIN, CategoryScope.Only(ids), count(ids, counts), languageOptionsIfMixed(cats, counts))
        }

        members(GroupId.LIVE_SPORT).takeIf { it.isNotEmpty() }?.let { m ->
            val cats = m.map { it.category }
            val ids = cats.mapTo(LinkedHashSet()) { it.id }
            val competitions = COMPETITIONS.mapIndexedNotNull { index, key ->
                val eventIds = m.filter { it.eventIndex == index }.mapTo(LinkedHashSet()) { it.category.id }
                if (eventIds.isEmpty()) null else FilterOption(key.id, FilterDimension.COMPETITION, key, null, eventIds, count(eventIds, counts))
            }
            groups += GroupSpec(GroupId.LIVE_SPORT, CategoryScope.Only(ids), count(ids, counts), competitions + languageOptionsIfMixed(cats, counts))
        }

        members(GroupId.LIVE_NEWS).takeIf { it.isNotEmpty() }?.let { m ->
            val cats = m.map { it.category }
            val ids = cats.mapTo(LinkedHashSet()) { it.id }
            groups += GroupSpec(GroupId.LIVE_NEWS, CategoryScope.Only(ids), count(ids, counts), languageOptionsIfMixed(cats, counts))
        }

        members(GroupId.LIVE_ENTERTAINMENT).takeIf { it.isNotEmpty() }?.let { m ->
            val cats = m.map { it.category }
            val ids = cats.mapTo(LinkedHashSet()) { it.id }
            groups += GroupSpec(GroupId.LIVE_ENTERTAINMENT, CategoryScope.Only(ids), count(ids, counts), languageOptionsIfMixed(cats, counts))
        }

        members(GroupId.LIVE_DOC_KIDS).takeIf { it.isNotEmpty() }?.let { m ->
            val cats = m.map { it.category }
            val ids = cats.mapTo(LinkedHashSet()) { it.id }
            val docs = keyedOption(FilterKey.THEME_DOCUMENTARY, cats, counts) { CatalogGroupRules.DOCUMENTARY.matches(it.name) }
            val kids = keyedOption(FilterKey.THEME_KIDS, cats, counts) { CatalogGroupRules.KIDS.matches(it.name) }
            // Deux thèmes distingués par filtre : un seul thème présent ne justifie aucun filtre.
            val themes = if (docs != null && kids != null) listOf(docs, kids) else emptyList()
            groups += GroupSpec(GroupId.LIVE_DOC_KIDS, CategoryScope.Only(ids), count(ids, counts), themes)
        }

        // Un groupe qui reprendrait à lui seul tout le catalogue ferait doublon avec « Toutes les chaînes ».
        val redundant = groups.size == 1 && groups.single().itemCount == total
        val themed = if (redundant) ArrayList() else groups
        replay(visible, placed.filter { it.tunisian }.mapTo(HashSet()) { it.category.id }, catchUpCounts, total)?.let { replay ->
            // Juste après « Tunisie / Maghreb » ; sans lui, avant « Toutes les chaînes » (jamais le groupe ouvert d'office).
            val maghreb = themed.indexOfFirst { it.id == GroupId.LIVE_MAGHREB }
            themed.add(if (maghreb >= 0) maghreb + 1 else themed.size, replay)
        }
        return themed + GroupSpec(GroupId.LIVE_ALL, CategoryScope.All, total, emptyList())
    }

    /**
     * « Replay » (ticket #146) : seulement les chaînes qui **annoncent** un rattrapage (`tv_archive`, index local), dans les
     * catégories du serveur qui en ont ; ces catégories, sous leur nom d'origine, servent de filtres (s'il y en a au moins
     * deux). Tunisiennes d'abord, comme « Tunisie / Maghreb ». Aucun groupe sans rattrapage annoncé, ni s'il reprendrait
     * toutes les chaînes (doublon de « Toutes les chaînes », où le repère « Revoir » suffit).
     */
    private fun replay(visible: List<Category>, tunisianIds: Set<String>, catchUpCounts: Map<String?, Int>, total: Int): GroupSpec? {
        val cats = visible.filter { (catchUpCounts[it.id] ?: 0) > 0 }
        val ids = cats.mapTo(LinkedHashSet()) { it.id }
        val n = count(ids, catchUpCounts)
        if (n <= 0 || n >= total) return null
        return GroupSpec(
            GroupId.LIVE_REPLAY,
            CategoryScope.Only(ids),
            n,
            categoryOptions(cats, catchUpCounts),
            priorityCategoryIds = ids.filterTo(LinkedHashSet()) { it in tunisianIds },
            catchUpOnly = true,
        )
    }

    // ---------------------------------------------------------------- Commun

    /** Catégories ayant au moins un contenu, sans doublon d'identifiant, dans l'ordre du serveur. */
    private fun withItems(categories: List<Category>, counts: Map<String?, Int>): List<Category> {
        val seen = HashSet<String>()
        return categories.filter { it.id.isNotBlank() && (counts[it.id] ?: 0) > 0 && seen.add(it.id) }
    }

    private fun count(ids: Set<String>, counts: Map<String?, Int>): Int = ids.sumOf { counts[it] ?: 0 }

    private fun languageOptions(categories: List<Category>, counts: Map<String?, Int>): List<FilterOption> =
        CatalogGroupRules.LANGUAGES.mapNotNull { (key, matcher) -> keyedOption(key, categories, counts) { matcher.matches(it.name) } }

    /** Filtre de langue seulement s'il en distingue au moins deux (sinon il ne filtrerait rien d'utile). */
    private fun languageOptionsIfMixed(categories: List<Category>, counts: Map<String?, Int>): List<FilterOption> =
        languageOptions(categories, counts).takeIf { it.size >= 2 } ?: emptyList()

    private fun keyedOption(
        key: FilterKey,
        categories: List<Category>,
        counts: Map<String?, Int>,
        matches: (Category) -> Boolean,
    ): FilterOption? {
        val ids = categories.filter(matches).mapTo(LinkedHashSet()) { it.id }
        return if (ids.isEmpty()) null else FilterOption(key.id, key.dimension, key, null, ids, count(ids, counts))
    }

    /** Compétitions dans l'ordre de la table d'événements de `LiveCategoryRules.DEFAULT` (D18). */
    private val COMPETITIONS = listOf(
        FilterKey.COMPETITION_WORLD_CUP,
        FilterKey.COMPETITION_CHAMPIONS,
        FilterKey.COMPETITION_EUROPA,
        FilterKey.COMPETITION_AFCON,
        FilterKey.COMPETITION_ARAB_CUP,
        FilterKey.COMPETITION_OLYMPICS,
    )
}

