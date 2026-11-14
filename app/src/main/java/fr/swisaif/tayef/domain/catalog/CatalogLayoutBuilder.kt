package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType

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
    ): SectionLayout = when (type) {
        ContentType.SERIES -> SectionLayout(type, listOfNotNull(series(categories, counts)))
        ContentType.MOVIE -> SectionLayout(type, movies(categories, counts))
        ContentType.LIVE -> SectionLayout(type, live(categories, counts, rules))
    }

    // ----------------------------------------------------------------- Séries

    private fun series(categories: List<Category>, counts: Map<String?, Int>): GroupSpec? {
        val total = counts.values.sum()
        if (total <= 0) return null
        val visible = withItems(categories, counts)
        val filters = languageOptions(visible, counts) + platformOptions(visible, counts)
        return GroupSpec(GroupId.SERIES, CategoryScope.All, total, filters)
    }

    private fun platformOptions(categories: List<Category>, counts: Map<String?, Int>): List<FilterOption> =
        CatalogGroupRules.PLATFORMS.mapNotNull { (key, matcher) -> keyedOption(key, categories, counts) { matcher.matches(it.name) } }

    // ------------------------------------------------------------------ Films

    private fun movies(categories: List<Category>, counts: Map<String?, Int>): List<GroupSpec> {
        val total = counts.values.sum()
        if (total <= 0) return emptyList()
        val visible = withItems(categories, counts)
        val arabic = visible.filter { CatalogGroupRules.ARABIC_MOVIES.matches(it.name) }
        val arabicIds = arabic.mapTo(LinkedHashSet()) { it.id }
        val arabicCount = count(arabicIds, counts)
        val otherCount = total - arabicCount

        val groups = ArrayList<GroupSpec>(2)
        if (arabicCount > 0) {
            groups += GroupSpec(GroupId.ARABIC_MOVIES, CategoryScope.Only(arabicIds), arabicCount, categoryOptions(arabic, counts))
        }
        if (otherCount > 0) {
            val others = visible.filter { it.id !in arabicIds }
            // Le reste du catalogue, éléments sans catégorie compris : `AllExcept`, jamais une liste de toutes les autres.
            groups += GroupSpec(GroupId.OTHER_MOVIES, CategoryScope.AllExcept(arabicIds), otherCount, categoryOptions(others, counts))
        }
        return groups
    }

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

    private fun live(categories: List<Category>, counts: Map<String?, Int>, rules: LiveCategoryRules): List<GroupSpec> {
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
        val themed = if (redundant) emptyList() else groups
        return themed + GroupSpec(GroupId.LIVE_ALL, CategoryScope.All, total, emptyList())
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

