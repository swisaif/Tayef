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
import fr.swisaif.tayef.data.WriteCounts
import fr.swisaif.tayef.domain.catalog.CategoryCover
import fr.swisaif.tayef.domain.catalog.ChannelVariants
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.catalog.CoverCandidate
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.catalog.TitleVersions
import kotlinx.coroutines.CancellationException

/**
 * [CatalogStore] adossé à Room : lectures indexées (B-tree et plein texte FTS4) et paginées, écritures par lots.
 *
 * [afterCommit] est appelé une fois par actualisation **validée** (jamais après une annulation ni un échec) : c'est là que
 * le journal WAL est vidé (ticket #61). Il ne lève pas et ne bloque jamais la validation.
 */
class RoomCatalogStore(
    private val db: TayefDatabase,
    private val afterCommit: suspend () -> Unit = {},
) : CatalogStore {

    private val dao get() = db.catalogDao()

    override suspend fun meta(sourceId: String, type: ContentType): CatalogMeta? =
        dao.syncState(sourceId, type.name)?.let { CatalogMeta(it.fetchedAtMs, it.itemCount) }

    override suspend fun lastFetchedAt(sourceId: String): Long? = dao.lastFetchedAt(sourceId)

    override suspend fun categories(sourceId: String, type: ContentType): List<Category> =
        dao.categories(sourceId, type.name).map { Category(id = it.id, name = it.name, parentId = it.parentId) }

    override suspend fun categoryCounts(sourceId: String, type: ContentType, languages: Set<String>?): Map<String?, Int> =
        (if (languages == null) dao.countsByCategory(sourceId, type.name) else dao.countsByCategoryIn(sourceId, type.name, languages.toList()))
            .associate { it.categoryId to it.n }

    override suspend fun categoryCovers(
        sourceId: String,
        type: ContentType,
        categoryIds: Collection<String>,
        languages: Set<String>?,
    ): Map<String, CoverCandidate> {
        val covers = HashMap<String, CoverCandidate>()
        val kept = languages?.toList()
        for (id in categoryIds.distinct()) {
            val best = (if (kept == null) dao.bestCover(sourceId, type.name, id) else dao.bestCoverIn(sourceId, type.name, id, kept)) ?: continue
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

    override suspend fun candidates(
        sourceId: String,
        type: ContentType,
        prefix: String,
        limit: Int,
        languages: Set<String>?,
    ): List<CatalogItem> {
        val sql = CatalogSql.candidates(sourceId, type.name, prefix, limit, languages) ?: return emptyList()
        return dao.rawItems(sql).map { it.toItem() }
    }

    override suspend fun variants(sourceId: String, id: String, type: ContentType): List<CatalogItem> =
        dao.variants(sourceId, type.name, id).map { it.toItem() }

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

    /** Un groupe de variantes : la carte affichée ([primaryId], de rang [rank]). Le nombre d'entrées est compté en base à la validation. */
    private class VariantGroup(var primaryId: String, var rank: Int)

    private inner class RoomSectionWriter(
        private val sourceId: String,
        private val type: ContentType,
        private val generation: Long,
    ) : SectionWriter {

        private var position = 0
        private var closed = false

        /** Identifiants déjà écrits par cette actualisation : un doublon de la source garde sa première occurrence. */
        private val seen = HashSet<String>()

        /**
         * Variantes d'une même chaîne (LIVE) ou versions d'une même œuvre (films, séries, ticket #109), par catégorie + clé de
         * nom. La carte affichée est la première rencontrée ; pour les films et séries, une version en langue principale
         * arrivée plus tard la remplace (une version masquée par la langue ne cache jamais une version affichable).
         */
        private val variantGroups = HashMap<String, VariantGroup>()

        override var itemCount: Int = 0
            private set

        override var counts: WriteCounts = WriteCounts()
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
            val demoted = HashSet<String>()
            val built = fresh.map { item ->
                val variantKey = if (type == ContentType.LIVE) ChannelVariants.keyOf(item.title) else TitleVersions.keyOf(item.title)
                val rank = if (type == ContentType.LIVE) 0 else TitleVersions.rank(item.title)
                var primary = true
                if (variantKey != null) {
                    val groupKey = (item.categoryId ?: NO_CATEGORY) + '\u0000' + variantKey
                    val group = variantGroups[groupKey]
                    if (group == null) {
                        variantGroups[groupKey] = VariantGroup(item.id, rank)
                    } else {
                        if (rank < group.rank) {
                            demoted += group.primaryId
                            group.primaryId = item.id
                            group.rank = rank
                        } else {
                            primary = false
                        }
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
                    ratingScore = CategoryCover.ratingScore(item.rating),
                    language = if (type == ContentType.LIVE) null else ContentLanguage.of(item.title),
                )
            }
            val rows = if (demoted.isEmpty()) built else built.map { if (it.id in demoted) it.copy(isPrimary = false) else it }
            val earlier = demoted - rows.mapTo(HashSet()) { it.id }
            // Une transaction par lot : insertion des nouvelles lignes, puis mise à jour des seules lignes déjà présentes
            // **qui ont changé** (ticket #60). Chaque mise à jour réécrit aussi la ligne dans l'index plein texte : une
            // ligne identique n'est donc jamais réécrite (avant, tout le catalogue et son index l'étaient à chaque synchro).
            val batch = db.withTransaction {
                val inserted = dao.insertIgnoring(rows)
                val existing = rows.filterIndexed { index, _ -> inserted[index] == ALREADY_PRESENT }
                var changedCount = 0
                var positionOnly = 0
                for (chunk in existing.chunked(ID_CHUNK)) {
                    val stored = dao.itemsByIds(sourceId, type.name, chunk.map { it.id }).associateBy { it.id }
                    val changed = chunk.filter { row ->
                        val old = stored[row.id]
                        val differs = old?.sameContentAs(row) != true
                        if (differs && old != null && old.sameContentAs(row, ignoringPosition = true)) positionOnly++
                        differs
                    }
                    if (changed.isNotEmpty()) dao.updateItems(changed)
                    changedCount += changed.size
                }
                // Cartes remplacées par une meilleure version arrivée dans ce lot, écrites par un lot précédent.
                for (chunk in earlier.chunked(ID_CHUNK)) dao.setNotPrimary(sourceId, type.name, chunk)
                WriteCounts(
                    inserted = rows.size - existing.size,
                    changed = changedCount,
                    positionOnly = positionOnly,
                    unchanged = existing.size - changedCount,
                )
            }
            itemCount += rows.size
            counts = counts.copy(
                inserted = counts.inserted + batch.inserted,
                changed = counts.changed + batch.changed,
                positionOnly = counts.positionOnly + batch.positionOnly,
                unchanged = counts.unchanged + batch.unchanged,
            )
        }

        override suspend fun commit(fetchedAtMs: Long) {
            check(!closed) { "Actualisation déjà terminée." }
            closed = true
            db.withTransaction {
                counts = counts.copy(removed = deleteNotSeen())
                dao.recountVariants(sourceId, type.name)
                val kept = dao.countAll(sourceId, type.name)
                dao.putSyncState(SyncStateEntity(sourceId, type.name, generation, fetchedAtMs, kept))
            }
            // Génération validée : le journal WAL est vidé. Une erreur ici n'annule rien (la validation est déjà faite).
            try {
                afterCommit()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Entretien facultatif.
            }
        }

        override suspend fun abort() {
            closed = true
        }

        /**
         * Retire les éléments que la source ne liste plus (ticket #60) : ceux que cette actualisation n'a pas vus. Les
         * identifiants vus passent par une table **temporaire** (propre à la connexion, sans index plein texte), jamais
         * par une liste de variables (limite de 999 sur les anciens Android). À appeler dans la transaction de validation.
         * Rend le nombre de lignes supprimées.
         */
        private fun deleteNotSeen(): Int {
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TEMP TABLE IF NOT EXISTS $SEEN_TABLE (id TEXT NOT NULL PRIMARY KEY)")
            sql.execSQL("DELETE FROM temp.$SEEN_TABLE")
            for (chunk in seen.chunked(ID_CHUNK)) {
                sql.execSQL(
                    "INSERT OR IGNORE INTO temp.$SEEN_TABLE (id) VALUES " + chunk.joinToString(",") { "(?)" },
                    chunk.toTypedArray(),
                )
            }
            val removed = sql.compileStatement(
                "DELETE FROM item WHERE sourceId = ? AND type = ? AND id NOT IN (SELECT id FROM temp.$SEEN_TABLE)",
            ).use { statement ->
                statement.bindString(1, sourceId)
                statement.bindString(2, type.name)
                statement.executeUpdateDelete()
            }
            sql.execSQL("DELETE FROM temp.$SEEN_TABLE")
            return removed
        }
    }

    /**
     * Même contenu, quelle que soit l'actualisation qui l'a écrit : une ligne identique n'est jamais réécrite (#60).
     * `variantCount` est ignoré : il est recalculé en base à la validation ([CatalogDao.recountVariants]), la ligne neuve
     * porte donc toujours la valeur par défaut. Le comparer rendait « modifiée » toute entrée principale d'un groupe de
     * variantes, qui était réécrite (et réindexée) à chaque actualisation.
     */
    private fun ItemEntity.sameContentAs(other: ItemEntity, ignoringPosition: Boolean = false): Boolean =
        copy(
            generation = other.generation,
            variantCount = other.variantCount,
            position = if (ignoringPosition) other.position else position,
        ) == other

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

        /** Table temporaire des identifiants vus pendant une actualisation (ticket #60). */
        const val SEEN_TABLE = "sync_seen"
        const val NO_CATEGORY = "\u0001"

        /** Identifiant de ligne rendu par une insertion ignorée (la ligne existe déjà). */
        const val ALREADY_PRESENT = -1L
    }
}



