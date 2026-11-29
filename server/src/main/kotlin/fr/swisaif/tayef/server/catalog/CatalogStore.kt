package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.data.Category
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
    fun hasItem(sourceId: String, section: CatalogSection, itemId: String): Boolean = dataSource.connection.use { c ->
        c.prepareStatement("SELECT 1 FROM ${section.itemTable} WHERE source_id = ? AND ${section.idColumn} = ?").use { st ->
            st.setString(1, sourceId)
            st.setString(2, itemId)
            st.executeQuery().use { it.next() }
        }
    }

    /** Adresse de l'image d'un élément de la copie de [sourceId] (logo, affiche ou jaquette), ou `null` s'il n'en a pas (#168). */
    fun imageUrl(sourceId: String, section: CatalogSection, itemId: String): String? = dataSource.connection.use { c ->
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
