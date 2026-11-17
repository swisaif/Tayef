package fr.swisaif.tayef.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteQuery

/**
 * Accès SQL au catalogue. Toutes les lectures sont paginées (`LIMIT` / `OFFSET`) ou ponctuelles : aucune requête ne
 * charge une section entière. Les tris « récents » placent les dates absentes en dernier (SQLite classe NULL avant toute
 * valeur, donc en dernier en ordre décroissant), puis ordre de la source et identifiant : ordre total et stable.
 *
 * Les lectures combinant catégories, texte plein et identifiants sont construites par [CatalogSql] (paramètres liés) et
 * exécutées par [rawItems] et [rawCount].
 */
@Dao
interface CatalogDao {

    // ------------------------------------------------------------ Catégories

    @Query("SELECT * FROM category WHERE sourceId = :sourceId AND type = :type ORDER BY position ASC")
    suspend fun categories(sourceId: String, type: String): List<CategoryEntity>

    @Query("DELETE FROM category WHERE sourceId = :sourceId AND type = :type")
    suspend fun deleteCategories(sourceId: String, type: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(categories: List<CategoryEntity>)

    /** Films et séries : une œuvre à plusieurs versions compte une fois (ticket #109) ; chaînes : toutes les entrées. */
    @Query(
        "SELECT categoryId AS categoryId, COUNT(*) AS n FROM item WHERE sourceId = :sourceId AND type = :type " +
            "AND (type = 'LIVE' OR isPrimary = 1) GROUP BY categoryId",
    )
    suspend fun countsByCategory(sourceId: String, type: String): List<CategoryCount>

    /** Comme [countsByCategory], en ne comptant que les [languages] et les éléments de langue inconnue (ticket #108). */
    @Query(
        "SELECT categoryId AS categoryId, COUNT(*) AS n FROM item WHERE sourceId = :sourceId AND type = :type " +
            "AND (type = 'LIVE' OR isPrimary = 1) AND (language IS NULL OR language IN (:languages)) GROUP BY categoryId",
    )
    suspend fun countsByCategoryIn(sourceId: String, type: String, languages: List<String>): List<CategoryCount>

    /**
     * Élément représentatif d'une catégorie (miniature de sa carte) : l'élément **avec image** le mieux noté, puis le plus
     * récemment ajouté (dates absentes en dernier : SQLite classe NULL avant toute valeur), puis l'ordre de la source.
     * Note lue comme `CategoryCover.ratingScore` : virgule décimale acceptée, premier nombre du texte, absente ou
     * négative = 0. Un seul parcours de l'index `(sourceId, type, categoryId, addedAt)` pour la catégorie demandée.
     */
    @Query(
        """
        SELECT * FROM item
        WHERE sourceId = :sourceId AND type = :type AND categoryId = :categoryId
          AND image IS NOT NULL AND TRIM(image) <> ''
        ORDER BY ratingScore DESC, addedAt DESC, position ASC
        LIMIT 1
        """,
    )
    suspend fun bestCover(sourceId: String, type: String, categoryId: String): ItemEntity?

    /** Comme [bestCover], parmi les [languages] et les éléments de langue inconnue (ticket #108). */
    @Query(
        """
        SELECT * FROM item
        WHERE sourceId = :sourceId AND type = :type AND categoryId = :categoryId
          AND image IS NOT NULL AND TRIM(image) <> ''
          AND (language IS NULL OR language IN (:languages))
        ORDER BY ratingScore DESC, addedAt DESC, position ASC
        LIMIT 1
        """,
    )
    suspend fun bestCoverIn(sourceId: String, type: String, categoryId: String, languages: List<String>): ItemEntity?

    // -------------------------------------------------------------- Éléments

    /**
     * Insère ou met à jour (clé : source + type + identifiant), en deux temps pour **ne jamais lever d'exception par ligne
     * existante** (un `@Upsert` lève puis rattrape une contrainte par ligne déjà présente : 100 000 exceptions à chaque
     * actualisation sur un boîtier lent) : [insertIgnoring] ajoute les nouvelles lignes (identifiant de ligne, ou -1 pour
     * une ligne déjà présente, ignorée sans exception), puis [updateItems] met à jour les lignes déjà présentes.
     * Pas de `REPLACE` : il supprimerait la ligne sans déclencher la mise à jour de l'index plein texte ; une vraie mise à
     * jour la maintient.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoring(items: List<ItemEntity>): List<Long>

    @Update
    suspend fun updateItems(items: List<ItemEntity>)

    @Query("SELECT MAX(generation) FROM item WHERE sourceId = :sourceId AND type = :type")
    suspend fun maxGeneration(sourceId: String, type: String): Long?

    /** Recompte les variantes d'une section en une requête : voir [CatalogSql.RECOUNT_VARIANTS]. */
    @Query(CatalogSql.RECOUNT_VARIANTS)
    suspend fun recountVariants(sourceId: String, type: String)

    @Query("SELECT COUNT(*) FROM item WHERE sourceId = :sourceId AND type = :type")
    suspend fun countAll(sourceId: String, type: String): Int

    @Query("SELECT COUNT(*) FROM item WHERE sourceId = :sourceId AND type = :type AND categoryId = :categoryId")
    suspend fun countInCategory(sourceId: String, type: String, categoryId: String): Int

    @Query("SELECT * FROM item WHERE sourceId = :sourceId AND type = :type AND id = :id")
    suspend fun item(sourceId: String, type: String, id: String): ItemEntity?

    @Query("SELECT * FROM item WHERE sourceId = :sourceId AND type = :type AND id IN (:ids)")
    suspend fun itemsByIds(sourceId: String, type: String, ids: List<String>): List<ItemEntity>

    /** Chaînes qui annoncent un rattrapage, par catégorie (ticket #146). */
    @Query(
        "SELECT categoryId, COUNT(*) AS n FROM item WHERE sourceId = :sourceId AND type = 'LIVE' AND archiveDays IS NOT NULL " +
            "GROUP BY categoryId",
    )
    suspend fun catchUpCounts(sourceId: String): List<CategoryCount>

    /** Lignes aux positions `[from, to[` de la source (index `sourceId, type, position`) : un lot qui n'a pas bougé (#132). */
    @Query("SELECT * FROM item WHERE sourceId = :sourceId AND type = :type AND position >= :from AND position < :to")
    suspend fun itemsAtPositions(sourceId: String, type: String, from: Int, to: Int): List<ItemEntity>

    /**
     * Variantes (comprise l'entrée elle-même) d'une chaîne LIVE, ou versions d'un film / d'une série (ticket #109) : même
     * catégorie et même clé de variante.
     */
    @Query(
        """
        SELECT v.* FROM item p JOIN item v
          ON v.sourceId = p.sourceId AND v.type = p.type AND v.categoryId IS p.categoryId AND v.variantKey = p.variantKey
        WHERE p.sourceId = :sourceId AND p.type = :type AND p.id = :id AND p.variantKey IS NOT NULL
        ORDER BY v.position ASC, v.id ASC
        """,
    )
    suspend fun variants(sourceId: String, type: String, id: String): List<ItemEntity>

    /** Une meilleure version est arrivée plus tard dans la source (ticket #109) : ces entrées ne sont plus la carte. */
    @Query("UPDATE item SET isPrimary = 0 WHERE sourceId = :sourceId AND type = :type AND id IN (:ids)")
    suspend fun setNotPrimary(sourceId: String, type: String, ids: List<String>)

    // ----------------------------------------------------------------- Pages

    @Query(
        """
        SELECT * FROM item WHERE sourceId = :sourceId AND type = :type AND categoryId = :categoryId
        ORDER BY addedAt DESC, position ASC, id ASC LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun pageRecentInCategory(sourceId: String, type: String, categoryId: String, limit: Int, offset: Int): List<ItemEntity>

    @Query(
        """
        SELECT * FROM item WHERE sourceId = :sourceId AND type = :type
        ORDER BY addedAt DESC, position ASC, id ASC LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun pageRecentAll(sourceId: String, type: String, limit: Int, offset: Int): List<ItemEntity>

    @Query(
        """
        SELECT * FROM item WHERE sourceId = :sourceId AND type = :type AND categoryId = :categoryId
        ORDER BY position ASC, id ASC LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun pageSourceInCategory(sourceId: String, type: String, categoryId: String, limit: Int, offset: Int): List<ItemEntity>

    @Query(
        """
        SELECT * FROM item WHERE sourceId = :sourceId AND type = :type
        ORDER BY position ASC, id ASC LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun pageSourceAll(sourceId: String, type: String, limit: Int, offset: Int): List<ItemEntity>

    @Query(
        """
        SELECT * FROM item WHERE sourceId = :sourceId AND type = :type AND categoryId = :categoryId
        ORDER BY normTitle ASC, id ASC LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun pageTitleInCategory(sourceId: String, type: String, categoryId: String, limit: Int, offset: Int): List<ItemEntity>

    @Query(
        """
        SELECT * FROM item WHERE sourceId = :sourceId AND type = :type
        ORDER BY normTitle ASC, id ASC LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun pageTitleAll(sourceId: String, type: String, limit: Int, offset: Int): List<ItemEntity>

    // --------------------------------------------- Lectures composées (SQL lié)

    @RawQuery
    suspend fun rawItems(query: SupportSQLiteQuery): List<ItemEntity>

    @RawQuery
    suspend fun rawCount(query: SupportSQLiteQuery): Int

    // ---------------------------------------------------- État et effacements

    @Query("SELECT * FROM sync_state WHERE sourceId = :sourceId AND type = :type")
    suspend fun syncState(sourceId: String, type: String): SyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSyncState(state: SyncStateEntity)

    @Query("SELECT MAX(fetchedAtMs) FROM sync_state WHERE sourceId = :sourceId")
    suspend fun lastFetchedAt(sourceId: String): Long?

    @Query("DELETE FROM item WHERE sourceId = :sourceId")
    suspend fun deleteItems(sourceId: String)

    @Query("DELETE FROM category WHERE sourceId = :sourceId")
    suspend fun deleteCategories(sourceId: String)

    @Query("DELETE FROM sync_state WHERE sourceId = :sourceId")
    suspend fun deleteSyncStates(sourceId: String)

    @Query("DELETE FROM item")
    suspend fun deleteAllItems()

    @Query("DELETE FROM category")
    suspend fun deleteAllCategories()

    @Query("DELETE FROM sync_state")
    suspend fun deleteAllSyncStates()
}

