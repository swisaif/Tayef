package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import java.sql.Connection
import java.sql.SQLException
import java.sql.Timestamp
import javax.sql.DataSource

/** Ce que la base sait de la copie d'une source. */
class CatalogRecord(
    val lastSyncAtMs: Long?,
    val liveCount: Int,
    val movieCount: Int,
    val seriesCount: Int,
    val lastFailureAtMs: Long?,
    val lastFailure: String?,
) {
    fun count(section: CatalogSection): Int = when (section) {
        CatalogSection.LIVE -> liveCount
        CatalogSection.MOVIE -> movieCount
        CatalogSection.SERIES -> seriesCount
    }
}

/** Un résultat de recherche : identifiant, titre brut et adresse de l'image (jamais envoyée au navigateur, #168). */
class SearchHit(val id: String, val name: String, val image: String?, val variantCount: Int? = null)

/** Une entrée d'un groupe de variantes (ticket #214) : identifiant, titre brut, adresse de l'image (jamais envoyée) et conteneur (films). */
class VariantHit(val id: String, val name: String, val image: String?, val extension: String?)

/**
 * Écriture des lignes d'une section dans la transaction de remplacement : elles arrivent une à une (lecture en flux), elles
 * sont écrites par lots ([batchSize]) ; rien n'est gardé en mémoire au-delà d'un lot. Un élément déjà vu dans la même réponse
 * (même identifiant) remplace le précédent, comme sur la box.
 */
class RowSink internal constructor(
    connection: Connection,
    private val sourceId: String,
    section: CatalogSection,
    private val batchSize: Int,
    private val onBatchWritten: () -> Unit,
    /** Nombre d'éléments de la copie remplacée. */
    val previousCount: Int,
) {
    private val statement = connection.prepareStatement(section.insertSql)
    private var pending = 0

    /** Éléments lus jusqu'ici (doublons compris). */
    var count = 0
        private set

    fun add(row: CatalogRow) {
        row.bind(statement, sourceId, count)
        statement.addBatch()
        count++
        if (++pending >= batchSize) flush()
    }

    internal fun flush() {
        if (pending == 0) return
        statement.executeBatch()
        pending = 0
        onBatchWritten()
    }

    internal fun close() = statement.close()
}

/**
 * Copie du catalogue en base (tickets #164 et #165), uniquement par requêtes paramétrées (les noms de tables viennent de
 * [CatalogSection], jamais d'une saisie). Le remplacement d'une section est **atomique** : une seule transaction supprime son
 * ancienne copie, écrit la nouvelle et met son compteur à jour ; une erreur ou un refus (`rollback`) laisse l'ancienne copie
 * intacte, et les lecteurs ne voient la nouvelle qu'une fois validée.
 */
class CatalogStore(private val dataSource: DataSource) {

    /** Identifiant de source du compte s'il est **actif** et a un abonnement ; `null` sinon. */
    fun activeSourceId(accountId: Long): String? = dataSource.connection.use { c ->
        c.prepareStatement(
            "SELECT s.source_id FROM xtream_subscription s JOIN account a ON a.id = s.account_id " +
                "WHERE s.account_id = ? AND a.status = 'active'",
        ).use { st ->
            st.setLong(1, accountId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    /** Identifiant de source du compte (actif ou non) ; `null` sans abonnement. */
    fun sourceId(accountId: Long): String? = dataSource.connection.use { c ->
        c.prepareStatement("SELECT source_id FROM xtream_subscription WHERE account_id = ?").use { st ->
            st.setLong(1, accountId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    fun record(sourceId: String): CatalogRecord? = dataSource.connection.use { c -> record(c, sourceId) }

    private fun record(c: Connection, sourceId: String): CatalogRecord? =
        c.prepareStatement(
            "SELECT last_sync_at, live_count, movie_count, series_count, last_failure_at, last_failure FROM catalog_state WHERE source_id = ?",
        ).use { st ->
            st.setString(1, sourceId)
            st.executeQuery().use { rs ->
                if (rs.next()) {
                    CatalogRecord(rs.getTimestamp(1)?.time, rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getTimestamp(5)?.time, rs.getString(6))
                } else {
                    null
                }
            }
        }

    /** Comptes actifs dont la copie est à rafraîchir : jamais faite, ou plus vieille que [successBeforeMs] (et pas échouée depuis [failureBeforeMs]). */
    fun dueAccounts(successBeforeMs: Long, failureBeforeMs: Long): List<Long> = dataSource.connection.use { c ->
        c.prepareStatement(
            "SELECT s.account_id FROM xtream_subscription s JOIN account a ON a.id = s.account_id AND a.status = 'active' " +
                "LEFT JOIN catalog_state k ON k.source_id = s.source_id " +
                "WHERE (k.last_sync_at IS NULL OR k.last_sync_at < ?) AND (k.last_failure_at IS NULL OR k.last_failure_at < ?) " +
                "ORDER BY s.account_id",
        ).use { st ->
            st.setTimestamp(1, Timestamp(successBeforeMs))
            st.setTimestamp(2, Timestamp(failureBeforeMs))
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getLong(1)) } }
        }
    }

    /** Une synchronisation complète (toutes les sections) a réussi : date de réussite, échec effacé. */
    fun markSynced(sourceId: String, nowMs: Long) = ignoringVanishedSource {
        dataSource.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO catalog_state (source_id, last_sync_at) VALUES (?, ?) ON CONFLICT (source_id) DO UPDATE SET " +
                    "last_sync_at = EXCLUDED.last_sync_at, last_failure_at = NULL, last_failure = NULL",
            ).use { st ->
                st.setString(1, sourceId)
                st.setTimestamp(2, Timestamp(nowMs))
                st.executeUpdate()
            }
        }
    }

    /** Note l'échec d'une synchronisation (code neutre) ; sans effet si l'abonnement a disparu entre-temps. */
    fun recordFailure(sourceId: String, code: String, nowMs: Long) = ignoringVanishedSource {
        dataSource.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO catalog_state (source_id, last_failure_at, last_failure) VALUES (?, ?, ?) " +
                    "ON CONFLICT (source_id) DO UPDATE SET last_failure_at = EXCLUDED.last_failure_at, last_failure = EXCLUDED.last_failure",
            ).use { st ->
                st.setString(1, sourceId)
                st.setTimestamp(2, Timestamp(nowMs))
                st.setString(3, code)
                st.executeUpdate()
            }
        }
    }

    /** L'abonnement a été supprimé ou remplacé entre-temps : plus rien à noter. Le message de l'erreur n'est jamais gardé. */
    private inline fun ignoringVanishedSource(block: () -> Unit) {
        try {
            block()
        } catch (e: SQLException) {
            // rien
        }
    }

    /** Éléments de la section déjà gardés (pour les refus de séries inconnues). */
    fun hasItem(sourceId: String, section: CatalogSection, itemId: String): Boolean = itemId.storable() && dataSource.connection.use { c ->
        c.prepareStatement("SELECT 1 FROM ${section.itemTable} WHERE source_id = ? AND ${section.idColumn} = ?").use { st ->
            st.setString(1, sourceId)
            st.setString(2, itemId)
            st.executeQuery().use { it.next() }
        }
    }

    /**
     * Les entrées du même groupe de variantes que [itemId] (ticket #214, `CatalogDao.variants` de la box) : même catégorie (la
     * catégorie vide forme un groupe), même clé, **l'élément demandé compris**, dans l'ordre du fournisseur puis par identifiant,
     * filtrées par [visibility] (la langue, sans regroupement). `null` si l'élément n'existe pas dans la copie ; vide s'il n'a pas de
     * clé. Au plus [MAX_VARIANTS] entrées (la box n'a pas de plafond ; une source qui donnerait des milliers de variantes ne doit pas
     * produire une réponse de cette taille). Tout est lié en paramètres ; l'index `(source_id, variant_key)` retrouve le groupe.
     */
    fun variants(sourceId: String, section: CatalogSection, itemId: String, visibility: Visibility): List<VariantHit>? = if (!itemId.storable()) null else dataSource.connection.use { c ->
        val table = section.itemTable
        val id = section.idColumn
        val (category, key) = c.prepareStatement("SELECT category_id, variant_key FROM $table WHERE source_id = ? AND $id = ?").use { st ->
            st.setString(1, sourceId)
            st.setString(2, itemId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) to rs.getString(2) else return@use null }
        } ?: return@use null
        if (key == null) return@use emptyList()
        val extension = if (section == CatalogSection.MOVIE) "extension" else "NULL"
        c.prepareStatement(
            "SELECT $id, name, ${section.imageColumn}, $extension FROM $table WHERE source_id = ? AND variant_key = ? AND variant_key IS NOT NULL " +
                "AND category_id IS NOT DISTINCT FROM ?${visibility.sql} ORDER BY position, $id LIMIT $MAX_VARIANTS",
        ).use { st ->
            st.setString(1, sourceId)
            st.setString(2, key)
            st.setString(3, category)
            visibility.bind(c, st, 4)
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(VariantHit(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4))) } }
        }
    }

    /**
     * Recherche dans la copie de [sourceId] (ticket #166) : tous les mots de [tokens] (déjà normalisés par `SearchTextNormalizer`)
     * doivent commencer un mot de `search_key` (**préfixe de mot**, comme la recherche FTS de la box). Classement de la box :
     * titre égal à [phrase], puis titre qui commence par elle, puis le reste ; à égalité, l'ordre du fournisseur. Les caractères
     * joker (`%`, `_`, `\`) sont neutralisés dans chaque mot, et rien de la saisie n'entre dans le texte SQL.
     */
    fun search(
        sourceId: String,
        section: CatalogSection,
        tokens: List<String>,
        phrase: String,
        limit: Int,
        visibility: Visibility = Visibility.search(section),
    ): List<SearchHit> {
        if (tokens.isEmpty()) return emptyList()
        val count = if (section == CatalogSection.LIVE) "variant_count" else "NULL::int"
        val sql = "SELECT ${section.idColumn}, name, ${section.imageColumn}, $count FROM ${section.itemTable} WHERE source_id = ?${visibility.sql} " +
            tokens.joinToString("") { " AND (' ' || search_key) LIKE ? ESCAPE '\\'" } +
            " ORDER BY CASE WHEN search_key = ? THEN 0 WHEN search_key LIKE ? ESCAPE '\\' THEN 1 ELSE 2 END, position LIMIT ?"
        return dataSource.connection.use { c ->
            c.prepareStatement(sql).use { st ->
                var i = 1
                st.setString(i++, sourceId)
                i = visibility.bind(c, st, i)
                tokens.forEach { st.setString(i++, "% " + escapeLike(it) + "%") }
                st.setString(i++, phrase)
                st.setString(i++, escapeLike(phrase) + "%")
                st.setInt(i, limit)
                st.executeQuery().use { rs -> buildList { while (rs.next()) add(SearchHit(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4).takeUnless { rs.wasNull() })) } }
            }
        }
    }

    private fun escapeLike(text: String): String = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    /** Adresse de l'image d'un élément de la copie de [sourceId] (logo, affiche ou jaquette), ou `null` s'il n'en a pas (#168). */
    fun imageUrl(sourceId: String, section: CatalogSection, itemId: String): String? = if (!itemId.storable()) null else dataSource.connection.use { c ->
        c.prepareStatement("SELECT ${section.imageColumn} FROM ${section.itemTable} WHERE source_id = ? AND ${section.idColumn} = ?").use { st ->
            st.setString(1, sourceId)
            st.setString(2, itemId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    /**
     * Remplace la copie de [section] : [produce] reçoit le [RowSink] et lit la réponse du fournisseur en flux ; il rend `null` si
     * tout va bien, ou un code d'échec. Dans ce cas, comme en cas d'exception, **rien n'est changé**. Une réponse **vide** (ou sans
     * catégories) alors qu'une copie de la section existe est un échec (`empty_answer`) : un fournisseur qui répond mal ne vide pas
     * le catalogue. Rend le code d'échec, ou `null` si la copie a été remplacée.
     */
    fun replaceSection(
        sourceId: String,
        section: CatalogSection,
        categories: List<Category>,
        batchSize: Int,
        onBatchWritten: () -> Unit,
        produce: (RowSink) -> String?,
    ): String? = dataSource.connection.use { c ->
        c.autoCommit = false
        var sink: RowSink? = null
        try {
            val previous = record(c, sourceId)?.count(section) ?: 0
            if (categories.isEmpty() && previous > 0) return@use "empty_answer"
            for (table in listOf(section.itemTable, section.categoryTable)) {
                c.prepareStatement("DELETE FROM $table WHERE source_id = ?").use { st ->
                    st.setString(1, sourceId)
                    st.executeUpdate()
                }
            }
            insertCategories(c, sourceId, section, categories)
            sink = RowSink(c, sourceId, section, batchSize, onBatchWritten, previous)
            val failure = produce(sink) ?: run {
                sink.flush()
                if (sink.count == 0 && previous > 0) "empty_answer" else null
            }
            if (failure != null) {
                c.rollback()
                return@use failure
            }
            chooseDisplayedEntries(c, sourceId, section)
            writeCount(c, sourceId, section, countRows(c, sourceId, section))
            c.commit()
            null
        } catch (e: Throwable) {
            try {
                c.rollback()
            } catch (ignored: SQLException) {
                // la connexion est perdue : la base défait la transaction
            }
            throw e
        } finally {
            sink?.close()
        }
    }

    /**
     * Dans chaque groupe de variantes (même catégorie, même clé), une seule entrée est affichée : la première de l'ordre du
     * fournisseur, sauf pour les films et les séries où une version en langue principale passe avant une autre (`TitleVersions.rankOf`,
     * `RoomCatalogStore.putItems` de la box) ; les autres restent en base. Toutes les lignes arrivent affichées : on retire seulement
     * celles qui ne sont pas la première de leur groupe. Un groupe sans catégorie (`NULL`) reste séparé des autres catégories.
     * Une seule requête, dans la transaction du remplacement.
     */
    private fun chooseDisplayedEntries(c: Connection, sourceId: String, section: CatalogSection) {
        c.prepareStatement(chooseDisplayedSql(section)).use { st ->
            var i = 1
            if (section != CatalogSection.LIVE) st.setArray(i++, c.createArrayOf("text", ContentLanguage.MAIN.toTypedArray()))
            st.setString(i++, sourceId)
            st.setString(i, sourceId)
            st.executeUpdate()
        }
    }

    /**
     * Un identifiant reçu d'un navigateur (chemin, référence d'image décodée) peut-il désigner un élément de la copie ? Jamais s'il
     * contient le caractère nul : PostgreSQL le refuse dans un texte (`PSQLException`, donc une erreur 500), et aucune source n'en
     * produit (`clean` le retire à la synchronisation). **Toute lecture par identifiant venu de l'extérieur passe par ici** (#218).
     */
    private fun String.storable(): Boolean = '\u0000' !in this

    internal companion object {
        /** Plafond des entrées d'un groupe rendues par [variants] (écart documenté avec la box, ADR-151-11). */
        const val MAX_VARIANTS = 100

        /** La requête de [chooseDisplayedEntries] (paramètres : langues principales sauf pour le Direct, puis deux fois la source). */
        fun chooseDisplayedSql(section: CatalogSection): String {
            val table = section.itemTable
            val id = section.idColumn
            if (section == CatalogSection.LIVE) {
                // Le Direct : première de la source ; le nombre du groupe (toutes les entrées) est écrit sur l'entrée affichée,
                // 1 sur les autres, et seuls les groupes de plus d'une entrée sont touchés (`RECOUNT_VARIANTS` de la box).
                return "UPDATE $table t SET is_primary = (r.rn = 1), variant_count = CASE WHEN r.rn = 1 THEN r.n ELSE 1 END FROM (" +
                    "SELECT $id AS rid, row_number() OVER (PARTITION BY category_id, variant_key ORDER BY position) AS rn, " +
                    "count(*) OVER (PARTITION BY category_id, variant_key) AS n " +
                    "FROM $table WHERE source_id = ? AND variant_key IS NOT NULL) r " +
                    "WHERE t.source_id = ? AND t.$id = r.rid AND r.n > 1"
            }
            return "UPDATE $table t SET is_primary = false FROM (" +
                "SELECT $id AS rid, row_number() OVER (PARTITION BY category_id, variant_key " +
                "ORDER BY CASE WHEN language = ANY(?) THEN 0 ELSE 1 END, position) AS rn " +
                "FROM $table WHERE source_id = ? AND variant_key IS NOT NULL) r " +
                "WHERE t.source_id = ? AND t.$id = r.rid AND r.rn > 1"
        }
    }

    private fun insertCategories(c: Connection, sourceId: String, section: CatalogSection, categories: List<Category>) {
        c.prepareStatement(
            "INSERT INTO ${section.categoryTable} (source_id, category_id, name, parent_id, position) VALUES (?, ?, ?, ?, ?) " +
                "ON CONFLICT (source_id, category_id) DO UPDATE SET name = EXCLUDED.name, parent_id = EXCLUDED.parent_id, position = EXCLUDED.position",
        ).use { st ->
            categories.forEachIndexed { index, category ->
                st.setString(1, sourceId)
                st.setString(2, category.id)
                st.setString(3, category.name)
                st.setString(4, category.parentId)
                st.setInt(5, index)
                st.addBatch()
            }
            st.executeBatch()
        }
    }

    /** Éléments réellement gardés (un élément répété dans la réponse n'est gardé qu'une fois). */
    private fun countRows(c: Connection, sourceId: String, section: CatalogSection): Int =
        c.prepareStatement("SELECT count(*) FROM ${section.itemTable} WHERE source_id = ?").use { st ->
            st.setString(1, sourceId)
            st.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
        }

    private fun writeCount(c: Connection, sourceId: String, section: CatalogSection, count: Int) {
        c.prepareStatement(
            "INSERT INTO catalog_state (source_id, ${section.countColumn}) VALUES (?, ?) " +
                "ON CONFLICT (source_id) DO UPDATE SET ${section.countColumn} = EXCLUDED.${section.countColumn}",
        ).use { st ->
            st.setString(1, sourceId)
            st.setInt(2, count)
            st.executeUpdate()
        }
    }
}
