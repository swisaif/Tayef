package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.data.Category
import java.sql.Connection
import java.sql.SQLException
import java.sql.Timestamp
import javax.sql.DataSource

/** Une chaîne du Direct telle qu'elle est gardée (ticket #164) : ni l'adresse du serveur ni les identifiants. */
class LiveRow(
    val streamId: String,
    val name: String,
    val icon: String?,
    val categoryId: String?,
    val num: String?,
    val archiveDays: Int?,
    val epgChannelId: String?,
)

/** Ce que la base sait de la copie d'une source. */
class CatalogRecord(val lastSyncAtMs: Long?, val liveCount: Int, val lastFailureAtMs: Long?, val lastFailure: String?)

/**
 * Écriture des chaînes dans la transaction de remplacement : les lignes arrivent une à une (lecture en flux), elles sont
 * écrites par lots ([batchSize]) ; rien n'est gardé en mémoire au-delà d'un lot. Une chaîne déjà vue dans la même réponse
 * (même identifiant) remplace la précédente, comme sur la box.
 */
class LiveSink internal constructor(
    connection: Connection,
    private val sourceId: String,
    private val batchSize: Int,
    private val onBatchWritten: () -> Unit,
    /** Nombre de chaînes de la copie remplacée. */
    val previousCount: Int,
) {
    private val statement = connection.prepareStatement(
        "INSERT INTO live_stream (source_id, stream_id, position, name, icon, category_id, num, archive_days, epg_channel_id) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (source_id, stream_id) DO UPDATE SET position = EXCLUDED.position, " +
            "name = EXCLUDED.name, icon = EXCLUDED.icon, category_id = EXCLUDED.category_id, num = EXCLUDED.num, " +
            "archive_days = EXCLUDED.archive_days, epg_channel_id = EXCLUDED.epg_channel_id",
    )
    private var pending = 0

    /** Chaînes lues jusqu'ici (doublons compris). */
    var count = 0
        private set

    fun add(row: LiveRow) {
        statement.setString(1, sourceId)
        statement.setString(2, row.streamId)
        statement.setInt(3, count)
        statement.setString(4, row.name)
        statement.setString(5, row.icon)
        statement.setString(6, row.categoryId)
        statement.setString(7, row.num)
        if (row.archiveDays != null) statement.setInt(8, row.archiveDays) else statement.setNull(8, java.sql.Types.INTEGER)
        statement.setString(9, row.epgChannelId)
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
 * Copie du catalogue du Direct en base (ticket #164), uniquement par requêtes paramétrées. Le remplacement est **atomique** :
 * une seule transaction supprime l'ancienne copie, écrit la nouvelle et date la synchronisation ; une erreur ou un refus
 * (`rollback`) laisse l'ancienne copie intacte, et les lecteurs ne voient la nouvelle qu'une fois validée.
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
        c.prepareStatement("SELECT last_sync_at, live_count, last_failure_at, last_failure FROM catalog_state WHERE source_id = ?").use { st ->
            st.setString(1, sourceId)
            st.executeQuery().use { rs ->
                if (rs.next()) CatalogRecord(rs.getTimestamp(1)?.time, rs.getInt(2), rs.getTimestamp(3)?.time, rs.getString(4)) else null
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

    /** Note l'échec d'une synchronisation (code neutre) ; sans effet si l'abonnement a disparu entre-temps. */
    fun recordFailure(sourceId: String, code: String, nowMs: Long) {
        try {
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
        } catch (e: SQLException) {
            // L'abonnement a été supprimé ou remplacé : plus rien à noter. Le message de l'erreur n'est jamais gardé.
        }
    }

    /**
     * Remplace la copie de [sourceId] : [produce] reçoit le [LiveSink] et lit la réponse du fournisseur en flux ; il rend
     * `null` si tout va bien, ou un code d'échec. Dans ce cas, comme en cas d'exception, **rien n'est changé**. Une réponse
     * vide alors qu'une copie existe est un échec (`empty_answer`) : un fournisseur qui répond mal ne vide pas le catalogue.
     * Rend le code d'échec, ou `null` si la copie a été remplacée.
     */
    fun replaceLive(
        sourceId: String,
        categories: List<Category>,
        nowMs: Long,
        batchSize: Int,
        onBatchWritten: () -> Unit,
        produce: (LiveSink) -> String?,
    ): String? = dataSource.connection.use { c ->
        c.autoCommit = false
        var sink: LiveSink? = null
        try {
            val previous = record(c, sourceId)?.liveCount ?: 0
            if (categories.isEmpty() && previous > 0) return@use "empty_answer"
            for (table in listOf("live_stream", "live_category")) {
                c.prepareStatement("DELETE FROM $table WHERE source_id = ?").use { st ->
                    st.setString(1, sourceId)
                    st.executeUpdate()
                }
            }
            insertCategories(c, sourceId, categories)
            sink = LiveSink(c, sourceId, batchSize, onBatchWritten, previous)
            val failure = produce(sink) ?: run {
                sink.flush()
                if (sink.count == 0 && previous > 0) "empty_answer" else null
            }
            if (failure != null) {
                c.rollback()
                return@use failure
            }
            writeState(c, sourceId, countRows(c, sourceId), nowMs)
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

    private fun insertCategories(c: Connection, sourceId: String, categories: List<Category>) {
        c.prepareStatement(
            "INSERT INTO live_category (source_id, category_id, name, parent_id, position) VALUES (?, ?, ?, ?, ?) " +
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

    /** Chaînes réellement gardées (une chaîne répétée dans la réponse n'est gardée qu'une fois). */
    private fun countRows(c: Connection, sourceId: String): Int =
        c.prepareStatement("SELECT count(*) FROM live_stream WHERE source_id = ?").use { st ->
            st.setString(1, sourceId)
            st.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
        }

    private fun writeState(c: Connection, sourceId: String, liveCount: Int, nowMs: Long) {
        c.prepareStatement(
            "INSERT INTO catalog_state (source_id, last_sync_at, live_count, last_failure_at, last_failure) VALUES (?, ?, ?, NULL, NULL) " +
                "ON CONFLICT (source_id) DO UPDATE SET last_sync_at = EXCLUDED.last_sync_at, live_count = EXCLUDED.live_count, " +
                "last_failure_at = NULL, last_failure = NULL",
        ).use { st ->
            st.setString(1, sourceId)
            st.setTimestamp(2, Timestamp(nowMs))
            st.setInt(3, liveCount)
            st.executeUpdate()
        }
    }
}
