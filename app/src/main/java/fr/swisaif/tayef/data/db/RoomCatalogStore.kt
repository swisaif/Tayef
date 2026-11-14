package fr.swisaif.tayef.data.db

import androidx.room.withTransaction
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.CatalogMeta
import fr.swisaif.tayef.data.CatalogQuery
import fr.swisaif.tayef.data.CatalogStore
import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.data.SectionWriter
import fr.swisaif.tayef.domain.catalog.ChannelVariants
import fr.swisaif.tayef.domain.catalog.CoverCandidate
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer

/** [CatalogStore] adossé à Room : lectures indexées (B-tree et plein texte FTS4) et paginées, écritures par lots. */
class RoomCatalogStore(private val db: TayefDatabase) : CatalogStore {

    private val dao get() = db.catalogDao()

    override suspend fun meta(sourceId: String, type: ContentType): CatalogMeta? =
        dao.syncState(sourceId, type.name)?.let { CatalogMeta(it.fetchedAtMs, it.itemCount) }

    override suspend fun lastFetchedAt(sourceId: String): Long? = dao.lastFetchedAt(sourceId)

    override suspend fun categories(sourceId: String, type: ContentType): List<Category> =
        dao.categories(sourceId, type.name).map { Category(id = it.id, name = it.name, parentId = it.parentId) }

    override suspend fun categoryCounts(sourceId: String, type: ContentType): Map<String?, Int> =
        dao.countsByCategory(sourceId, type.name).associate { it.categoryId to it.n }

    override suspend fun categoryCovers(sourceId: String, type: ContentType, categoryIds: Collection<String>): Map<String, CoverCandidate> {
        val covers = HashMap<String, CoverCandidate>()
        for (id in categoryIds.distinct()) {
            val best = dao.bestCover(sourceId, type.name, id) ?: continue
            val image = best.image?.trim().orEmpty()
            if (image.isNotEmpty()) covers[id] = CoverCandidate(id, image, best.rating, best.addedAt, best.position)
        }
        return covers
    }

    override suspend fun page(
        sourceId: String,
        type: ContentType,
        categoryId: String?,
        order: ItemOrder,
        limit: Int,
        offset: Int,
    ): List<CatalogItem> {
        val t = type.name
        if (order == ItemOrder.RATING) {
            val scope = categoryId?.let { CategoryScope.Only(setOf(it)) } ?: CategoryScope.All
            return query(CatalogQuery(sourceId, type, scope, order = ItemOrder.RATING), limit, offset)
        }
        val rows = if (categoryId == null) {
            when (order) {
                ItemOrder.RECENT -> dao.pageRecentAll(sourceId, t, limit, offset)
                ItemOrder.SOURCE -> dao.pageSourceAll(sourceId, t, limit, offset)
                ItemOrder.TITLE -> dao.pageTitleAll(sourceId, t, limit, offset)
                ItemOrder.RATING -> error("traité plus haut")
            }
        } else {
            when (order) {
                ItemOrder.RECENT -> dao.pageRecentInCategory(sourceId, t, categoryId, limit, offset)
                ItemOrder.SOURCE -> dao.pageSourceInCategory(sourceId, t, categoryId, limit, offset)
                ItemOrder.TITLE -> dao.pageTitleInCategory(sourceId, t, categoryId, limit, offset)
                ItemOrder.RATING -> error("traité plus haut")
            }
        }
        return rows.map { it.toItem() }
    }

    override suspend fun count(sourceId: String, type: ContentType, categoryId: String?): Int =
        if (categoryId == null) dao.countAll(sourceId, type.name) else dao.countInCategory(sourceId, type.name, categoryId)

    override suspend fun query(query: CatalogQuery, limit: Int, offset: Int): List<CatalogItem> =
        dao.rawItems(CatalogSql.select(query, limit, offset)).map { it.toItem() }

    override suspend fun queryCount(query: CatalogQuery): Int = dao.rawCount(CatalogSql.count(query))

    override suspend fun candidates(sourceId: String, type: ContentType, prefix: String, limit: Int): List<CatalogItem> {
        val sql = CatalogSql.candidates(sourceId, type.name, prefix, limit) ?: return emptyList()
        return dao.rawItems(sql).map { it.toItem() }
    }

    override suspend fun variants(sourceId: String, id: String): List<CatalogItem> =
        dao.variants(sourceId, id).map { it.toItem() }

    override suspend fun item(sourceId: String, type: ContentType, id: String): CatalogItem? =
        dao.item(sourceId, type.name, id)?.toItem()

    override suspend fun itemsByIds(sourceId: String, type: ContentType, ids: Collection<String>): List<CatalogItem> =
        // SQLite limite le nombre de variables d'une requête : lots de 500.
        ids.distinct().chunked(ID_CHUNK).flatMap { chunk -> dao.itemsByIds(sourceId, type.name, chunk) }.map { it.toItem() }

    override suspend fun beginSync(sourceId: String, type: ContentType): SectionWriter {
        val previous = dao.syncState(sourceId, type.name)?.generation ?: 0L
        val written = dao.maxGeneration(sourceId, type.name) ?: 0L
        return RoomSectionWriter(sourceId, type, generation = maxOf(previous, written) + 1)
    }

    override suspend fun clear(sourceId: String) {
        db.withTransaction {
            dao.deleteItems(sourceId)
            dao.deleteCategories(sourceId)
            dao.deleteSyncStates(sourceId)
        }
    }

    override suspend fun clearAll() {
        db.withTransaction {
            dao.deleteAllItems()
            dao.deleteAllCategories()
            dao.deleteAllSyncStates()
        }
    }

    private class VariantGroup(val primaryId: String) {
        var count = 1
    }

    private inner class RoomSectionWriter(
        private val sourceId: String,
        private val type: ContentType,
        private val generation: Long,
    ) : SectionWriter {

        private var position = 0
        private var closed = false

        /** Identifiants déjà écrits par cette actualisation : un doublon de la source garde sa première occurrence. */
        private val seen = HashSet<String>()

        /** LIVE : variantes d'une même chaîne (catégorie + clé de nom) ; la première rencontrée est l'entrée principale. */
        private val variantGroups = HashMap<String, VariantGroup>()

        override var itemCount: Int = 0
            private set

        override suspend fun putCategories(categories: List<Category>) {
            check(!closed) { "Actualisation déjà terminée." }
            val rows = categories.mapIndexed { index, c ->
                CategoryEntity(sourceId, type.name, c.id, c.name, c.parentId, index)
            }
            db.withTransaction {
                dao.deleteCategories(sourceId, type.name)
                dao.insertCategories(rows)
            }
        }

        override suspend fun putItems(items: List<CatalogItem>) {
            check(!closed) { "Actualisation déjà terminée." }
            val fresh = items.filter { seen.add(it.id) }
            if (fresh.isEmpty()) return
            val rows = fresh.map { item ->
                val variantKey = if (type == ContentType.LIVE) ChannelVariants.keyOf(item.title) else null
                var primary = true
                if (variantKey != null) {
                    val groupKey = (item.categoryId ?: NO_CATEGORY) + '\u0000' + variantKey
                    val group = variantGroups[groupKey]
                    if (group == null) {
                        variantGroups[groupKey] = VariantGroup(item.id)
                    } else {
                        group.count++
                        primary = false
                    }
                }
                ItemEntity(
                    sourceId = sourceId,
                    type = type.name,
                    id = item.id,
                    categoryId = item.categoryId,
                    title = item.title,
                    normTitle = SearchTextNormalizer.normalize(item.title),
                    image = item.image,
                    rating = item.rating,
                    extension = item.extension,
                    num = item.num,
                    addedAt = item.addedAt,
                    position = position++,
                    generation = generation,
                    variantKey = variantKey,
                    isPrimary = primary,
                )
            }
            // Une transaction par lot : insertion des nouvelles lignes, mise à jour des lignes déjà présentes (voir le DAO).
            db.withTransaction {
                val inserted = dao.insertIgnoring(rows)
                val existing = rows.filterIndexed { index, _ -> inserted[index] == ALREADY_PRESENT }
                if (existing.isNotEmpty()) dao.updateItems(existing)
            }
            itemCount += rows.size
        }

        override suspend fun commit(fetchedAtMs: Long) {
            check(!closed) { "Actualisation déjà terminée." }
            closed = true
            db.withTransaction {
                dao.deleteOlderThan(sourceId, type.name, generation)
                variantGroups.values.filter { it.count > 1 }.forEach { dao.setVariantCount(sourceId, type.name, it.primaryId, it.count) }
                val kept = dao.countAll(sourceId, type.name)
                dao.putSyncState(SyncStateEntity(sourceId, type.name, generation, fetchedAtMs, kept))
            }
        }

        override suspend fun abort() {
            closed = true
        }
    }

    private fun ItemEntity.toItem() = CatalogItem(
        id = id,
        title = title,
        image = image,
        type = ContentType.valueOf(type),
        rating = rating,
        extension = extension,
        addedAt = addedAt,
        categoryId = categoryId,
        num = num,
        variantCount = variantCount,
    )

    private companion object {
        const val ID_CHUNK = 500
        const val NO_CATEGORY = "\u0001"

        /** Identifiant de ligne rendu par une insertion ignorée (la ligne existe déjà). */
        const val ALREADY_PRESENT = -1L
    }
}



