package fr.swisaif.tayef.testutil

import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.CatalogMeta
import fr.swisaif.tayef.data.CatalogQuery
import fr.swisaif.tayef.data.CatalogStore
import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.data.SectionWriter
import fr.swisaif.tayef.domain.catalog.CategoryCover
import fr.swisaif.tayef.domain.catalog.ChannelVariants
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.catalog.CoverCandidate
import fr.swisaif.tayef.domain.catalog.MovieRating
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.catalog.TitleVersions

/**
 * [CatalogStore] en mémoire pour les tests : mêmes règles que l'implémentation Room (génération par actualisation,
 * éléments visibles dès leur écriture, suppression des éléments retirés au `commit` seulement, première occurrence d'un
 * doublon conservée, ordres et niveaux de recherche identiques), sans SQLite.
 */
class InMemoryCatalogStore : CatalogStore {

    private class Row(
        val item: CatalogItem,
        val norm: String,
        val position: Int,
        val generation: Long,
        val variantKey: String? = null,
        val primary: Boolean = true,
    )

    private val lock = Any()
    private val rows = HashMap<Triple<String, ContentType, String>, Row>()
    private val categoryLists = HashMap<Pair<String, ContentType>, List<Category>>()
    private val metas = HashMap<Pair<String, ContentType>, CatalogMeta>()
    private val generations = HashMap<Pair<String, ContentType>, Long>()

    /** Nombre d'écritures de lots (pour vérifier l'écriture progressive). */
    @Volatile
    var batchesWritten = 0
        private set

    override suspend fun meta(sourceId: String, type: ContentType): CatalogMeta? = synchronized(lock) { metas[sourceId to type] }

    override suspend fun lastFetchedAt(sourceId: String): Long? =
        synchronized(lock) { metas.filterKeys { it.first == sourceId }.values.maxOfOrNull { it.fetchedAtMs } }

    override suspend fun categories(sourceId: String, type: ContentType): List<Category> =
        synchronized(lock) { categoryLists[sourceId to type].orEmpty() }

    override suspend fun categoryCounts(sourceId: String, type: ContentType, languages: Set<String>?): Map<String?, Int> = synchronized(lock) {
        rowsOf(sourceId, type).filter { (type == ContentType.LIVE || it.primary) && it.keeps(languages) }.groupingBy { it.item.categoryId }.eachCount()
    }

    override suspend fun categoryCovers(
        sourceId: String,
        type: ContentType,
        categoryIds: Collection<String>,
        languages: Set<String>?,
    ): Map<String, CoverCandidate> =
        synchronized(lock) {
            val wanted = categoryIds.toSet()
            rowsOf(sourceId, type)
                .filter { it.item.categoryId in wanted && it.keeps(languages) }
                .mapNotNull { row ->
                    val image = row.item.image?.trim().orEmpty()
                    if (image.isEmpty()) null else CoverCandidate(row.item.categoryId!!, image, row.item.rating, row.item.addedAt, row.position)
                }
                .groupBy { it.categoryId }
                .mapValues { (_, candidates) -> CategoryCover.best(candidates)!! }
        }

    override suspend fun page(
        sourceId: String,
        type: ContentType,
        categoryId: String?,
        order: ItemOrder,
        limit: Int,
        offset: Int,
    ): List<CatalogItem> = synchronized(lock) {
        val selected = rowsOf(sourceId, type).filter { categoryId == null || it.item.categoryId == categoryId }
        val comparator: Comparator<Row> = when (order) {
            ItemOrder.RECENT -> compareByDescending<Row> { it.item.addedAt ?: Long.MIN_VALUE }
                .thenBy { it.position }.thenBy { it.item.id }
            ItemOrder.SOURCE -> compareBy<Row> { it.position }.thenBy { it.item.id }
            ItemOrder.TITLE -> compareBy<Row> { it.norm }.thenBy { it.item.id }
            ItemOrder.RATING -> byRating
        }
        selected.sortedWith(comparator).drop(offset).take(limit).map { it.item }
    }

    override suspend fun count(sourceId: String, type: ContentType, categoryId: String?): Int = synchronized(lock) {
        rowsOf(sourceId, type).count { categoryId == null || it.item.categoryId == categoryId }
    }

    override suspend fun item(sourceId: String, type: ContentType, id: String): CatalogItem? =
        synchronized(lock) { rows[Triple(sourceId, type, id)]?.item }

    override suspend fun itemsByIds(sourceId: String, type: ContentType, ids: Collection<String>): List<CatalogItem> =
        synchronized(lock) { ids.distinct().mapNotNull { rows[Triple(sourceId, type, it)]?.item } }

    override suspend fun catchUpCounts(sourceId: String): Map<String?, Int> = synchronized(lock) {
        rows.filter { (key, row) -> key.first == sourceId && key.second == ContentType.LIVE && row.item.archiveDays != null }
            .values.groupingBy { it.item.categoryId }.eachCount()
    }

    override suspend fun query(query: CatalogQuery, limit: Int, offset: Int): List<CatalogItem> = synchronized(lock) {
        matching(query).drop(offset).take(limit).map { it.item }
    }

    override suspend fun queryCount(query: CatalogQuery): Int = synchronized(lock) { matching(query).size }

    override suspend fun candidates(
        sourceId: String,
        type: ContentType,
        prefix: String,
        limit: Int,
        languages: Set<String>?,
    ): List<CatalogItem> = synchronized(lock) {
        if (prefix.length < 2) return@synchronized emptyList()
        rowsOf(sourceId, type)
            .filter { it.primary && it.keeps(languages) && it.norm.split(' ').any { w -> w.startsWith(prefix) } }
            .sortedWith(compareByDescending<Row> { it.item.addedAt ?: Long.MIN_VALUE }.thenBy { it.position })
            .take(limit)
            .map { it.item }
    }

    override suspend fun variants(sourceId: String, id: String, type: ContentType): List<CatalogItem> = synchronized(lock) {
        val me = rows[Triple(sourceId, type, id)] ?: return@synchronized emptyList()
        val key = me.variantKey ?: return@synchronized emptyList()
        rowsOf(sourceId, type)
            .filter { it.item.categoryId == me.item.categoryId && it.variantKey == key }
            .sortedWith(compareBy<Row> { it.position }.thenBy { it.item.id })
            .map { it.item.copy(variantCount = me.item.variantCount) }
    }

    /** Comme `CatalogSql.languageFilter` (ticket #108) : langue inconnue toujours gardée ; chaînes jamais filtrées. */
    private fun Row.keeps(languages: Set<String>?): Boolean {
        if (languages == null || item.type == ContentType.LIVE) return true
        val language = ContentLanguage.of(item.title) ?: return true
        return language in languages
    }

    /** Note décroissante (non notés à 0), puis ajouts récents, puis ordre de la source : comme `CatalogSql.RATING_EXPR`. */
    private val byRating: Comparator<Row> = compareByDescending<Row> { MovieRating.score(it.item.rating) ?: 0.0 }
        .thenByDescending { it.item.addedAt ?: Long.MIN_VALUE }.thenBy { it.position }.thenBy { it.item.id }

    /** Mêmes règles que `CatalogSql` : catégories, identifiants, mots en préfixe, pertinence puis ordre total. */
    private fun matching(query: CatalogQuery): List<Row> {
        val tokens = SearchTextNormalizer.tokens(query.text)
        val phrase = tokens.joinToString(" ")
        val ids = query.ids // copie locale : propriété d'un autre module (shared, #152)
        val selected = rowsOf(query.sourceId, query.type).filter { row ->
            query.categories.accepts(row.item.categoryId) &&
                (ids == null || row.item.id in ids) &&
                (!query.collapseVariants || row.primary) &&
                (!query.ratedOnly || MovieRating.score(row.item.rating) != null) &&
                (!query.catchUpOnly || row.item.archiveDays != null) &&
                (!query.guideIdOnly || row.item.epgChannelId != null) &&
                row.keeps(query.languages) &&
                (row.item.categoryId == null || row.item.categoryId !in query.excludedCategories) &&
                (tokens.isEmpty() || tokens.all { t -> row.norm.split(' ').any { w -> w.startsWith(t) } })
        }
        val order: Comparator<Row> = when (query.order) {
            ItemOrder.RECENT -> compareByDescending<Row> { it.item.addedAt ?: Long.MIN_VALUE }.thenBy { it.position }.thenBy { it.item.id }
            ItemOrder.SOURCE -> compareBy<Row> { it.position }.thenBy { it.item.id }
            ItemOrder.TITLE -> compareBy<Row> { it.norm }.thenBy { it.item.id }
            ItemOrder.RATING -> byRating
        }
        val relevance = compareBy<Row> { row ->
            when {
                tokens.isEmpty() -> 0
                row.norm == phrase -> 0
                row.norm.startsWith(phrase) -> 1
                else -> 2
            }
        }
        val priority = compareBy<Row> { row ->
            if (query.priorityCategoryIds.isNotEmpty() && row.item.categoryId in query.priorityCategoryIds) 0 else 1
        }
        return selected.sortedWith(relevance.then(priority).then(order))
    }

    override suspend fun beginSync(sourceId: String, type: ContentType): SectionWriter {
        val key = sourceId to type
        val generation = synchronized(lock) { (generations[key] ?: 0L) + 1 }
        synchronized(lock) { generations[key] = generation }
        return Writer(sourceId, type, generation)
    }

    override suspend fun clear(sourceId: String) = synchronized(lock) {
        rows.keys.removeAll { it.first == sourceId }
        categoryLists.keys.removeAll { it.first == sourceId }
        metas.keys.removeAll { it.first == sourceId }
        Unit
    }

    override suspend fun clearAll() = synchronized(lock) {
        rows.clear()
        categoryLists.clear()
        metas.clear()
    }

    private fun rowsOf(sourceId: String, type: ContentType): List<Row> =
        rows.filterKeys { it.first == sourceId && it.second == type }.values.toList()

    private inner class Writer(private val sourceId: String, private val type: ContentType, private val generation: Long) : SectionWriter {
        private var position = 0
        private var closed = false
        private val seen = HashSet<String>()
        /** Comme `RoomCatalogStore` : carte affichée, son rang (langue principale d'abord, #109), nombre d'entrées. */
        private inner class Group(var primaryId: String, var rank: Int, var count: Int = 1)

        private val groups = HashMap<String, Group>()

        override var itemCount: Int = 0
            private set

        override suspend fun putCategories(categories: List<Category>) = synchronized(lock) {
            check(!closed)
            categoryLists[sourceId to type] = categories
        }

        override suspend fun putItems(items: List<CatalogItem>) = synchronized(lock) {
            check(!closed)
            val fresh = items.filter { seen.add(it.id) }
            fresh.forEach { item ->
                val key = if (type == ContentType.LIVE) ChannelVariants.keyOf(item.title) else TitleVersions.keyOf(item.title)
                val rank = if (type == ContentType.LIVE) 0 else TitleVersions.rank(item.title)
                var primary = true
                if (key != null) {
                    val groupKey = (item.categoryId ?: "\u0001") + '\u0000' + key
                    val existing = groups[groupKey]
                    if (existing == null) {
                        groups[groupKey] = Group(item.id, rank)
                    } else {
                        existing.count++
                        if (rank < existing.rank) {
                            val old = Triple(sourceId, type, existing.primaryId)
                            rows[old]?.let { r -> rows[old] = Row(r.item, r.norm, r.position, r.generation, r.variantKey, primary = false) }
                            existing.primaryId = item.id
                            existing.rank = rank
                        } else {
                            primary = false
                        }
                    }
                }
                rows[Triple(sourceId, type, item.id)] =
                    Row(item, SearchTextNormalizer.normalize(item.title), position++, generation, key, primary)
            }
            itemCount += fresh.size
            if (fresh.isNotEmpty()) batchesWritten++
        }

        override suspend fun commit(fetchedAtMs: Long) = synchronized(lock) {
            check(!closed)
            closed = true
            rows.entries.removeAll { (key, row) -> key.first == sourceId && key.second == type && row.generation < generation }
            groups.values.filter { it.count > 1 }.forEach { group ->
                val key = Triple(sourceId, type, group.primaryId)
                rows[key]?.let { row -> rows[key] = Row(row.item.copy(variantCount = group.count), row.norm, row.position, row.generation, row.variantKey, row.primary) }
            }
            metas[sourceId to type] = CatalogMeta(fetchedAtMs, rowsOf(sourceId, type).size)
            Unit
        }

        override suspend fun abort() {
            closed = true
        }
    }
}



