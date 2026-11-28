package fr.swisaif.tayef.server.sync

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.keepingKnownMetadata
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types
import javax.sql.DataSource

/** Une page lue après un curseur. */
class Page<T>(val items: List<T>, val next: Long, val more: Boolean)

/**
 * Reprise et favoris en base (ticket #170), uniquement par requêtes paramétrées.
 *
 * - **Curseur** : chaque écriture acceptée reçoit un numéro de la séquence `sync_seq`. Les envois d'un même compte passent
 *   l'un après l'autre (verrou sur la ligne du compte jusqu'à la fin de la transaction) : un numéro est donc toujours
 *   attribué après la validation du précédent, et une lecture ne peut pas « sauter » une écriture encore en cours.
 * - **La plus récente gagne** : une écriture n'est acceptée que si son heure est **strictement** plus récente que celle
 *   gardée ; sinon elle est ignorée et le curseur n'avance pas. Une écriture acceptée sans métadonnée ne l'efface pas
 *   (`keepingKnownMetadata`, même règle que la box).
 * - Tout l'envoi est dans une transaction : tout ou rien.
 */
class SyncStore(private val dataSource: DataSource) {

    class Counts(val accepted: Int, val ignored: Int)

    fun putProgress(accountId: Long, sourceId: String, records: List<ProgressRecord>): Counts = transaction { c ->
        lockAccount(c, accountId)
        val current = HashMap<Pair<ProgressType, String>, ProgressRecord>()
        if (records.isNotEmpty()) {
            c.prepareStatement(
                "SELECT * FROM progress WHERE account_id = ? AND source_id = ? AND (type, content_id) IN " +
                    "(SELECT * FROM unnest(?::text[], ?::text[]))",
            ).use { st ->
                st.setLong(1, accountId)
                st.setString(2, sourceId)
                st.setArray(3, c.createArrayOf("text", records.map { it.type.name }.toTypedArray()))
                st.setArray(4, c.createArrayOf("text", records.map { it.contentId }.toTypedArray()))
                st.executeQuery().use { rs -> while (rs.next()) rs.progress(sourceId).let { current[it.type to it.contentId] = it } }
            }
        }
        val accepted = ArrayList<ProgressRecord>()
        for (record in records) {
            val key = record.type to record.contentId
            val previous = current[key]
            if (previous != null && record.updatedAt <= previous.updatedAt) continue
            val merged = record.keepingKnownMetadata(previous)
            current[key] = merged
            accepted += merged
        }
        if (accepted.isNotEmpty()) {
            c.prepareStatement(
                "INSERT INTO progress (account_id, source_id, type, content_id, series_id, season, episode, position_ms, duration_ms, " +
                    "completed, updated_at, title, image, extension, next_content_id, next_season, next_number, seq) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, nextval('sync_seq')) " +
                    "ON CONFLICT (account_id, source_id, type, content_id) DO UPDATE SET series_id = EXCLUDED.series_id, " +
                    "season = EXCLUDED.season, episode = EXCLUDED.episode, position_ms = EXCLUDED.position_ms, " +
                    "duration_ms = EXCLUDED.duration_ms, completed = EXCLUDED.completed, updated_at = EXCLUDED.updated_at, " +
                    "title = EXCLUDED.title, image = EXCLUDED.image, extension = EXCLUDED.extension, " +
                    "next_content_id = EXCLUDED.next_content_id, next_season = EXCLUDED.next_season, " +
                    "next_number = EXCLUDED.next_number, seq = EXCLUDED.seq",
            ).use { st ->
                for (r in accepted) {
                    st.setLong(1, accountId)
                    st.setString(2, sourceId)
                    st.setString(3, r.type.name)
                    st.setString(4, r.contentId)
                    st.setString(5, r.seriesId)
                    st.setNullableInt(6, r.season)
                    st.setNullableInt(7, r.episode)
                    st.setLong(8, r.positionMs)
                    st.setLong(9, r.durationMs)
                    st.setBoolean(10, r.completed)
                    st.setLong(11, r.updatedAt)
                    st.setString(12, r.title)
                    st.setString(13, r.image)
                    st.setString(14, r.extension)
                    st.setString(15, r.next?.contentId)
                    st.setNullableInt(16, r.next?.season)
                    st.setNullableInt(17, r.next?.number)
                    st.addBatch()
                }
                st.executeBatch()
            }
        }
        // Les doublons d'un même envoi sont comptés comme des écritures : seule la dernière compte.
        Counts(accepted.size, records.size - accepted.size)
    }

    fun progressAfter(accountId: Long, sourceId: String, after: Long, limit: Int): Page<ProgressRecord> = dataSource.connection.use { c ->
        c.prepareStatement("SELECT * FROM progress WHERE account_id = ? AND source_id = ? AND seq > ? ORDER BY seq LIMIT ?").use { st ->
            st.setLong(1, accountId)
            st.setString(2, sourceId)
            st.setLong(3, after)
            st.setInt(4, limit + 1)
            st.executeQuery().use { rs -> page(rs, after, limit) { it.progress(sourceId) } }
        }
    }

    fun putFavorites(accountId: Long, sourceId: String, changes: List<FavoriteChange>): Counts = transaction { c ->
        lockAccount(c, accountId)
        val current = HashMap<Pair<ContentType, String>, FavoriteChange>()
        if (changes.isNotEmpty()) {
            c.prepareStatement(
                "SELECT * FROM favorite WHERE account_id = ? AND source_id = ? AND (type, item_id) IN " +
                    "(SELECT * FROM unnest(?::text[], ?::text[]))",
            ).use { st ->
                st.setLong(1, accountId)
                st.setString(2, sourceId)
                st.setArray(3, c.createArrayOf("text", changes.map { it.type.name }.toTypedArray()))
                st.setArray(4, c.createArrayOf("text", changes.map { it.id }.toTypedArray()))
                st.executeQuery().use { rs -> while (rs.next()) rs.favorite().let { current[it.type to it.id] = it } }
            }
        }
        val accepted = ArrayList<FavoriteChange>()
        for (change in changes) {
            val key = change.type to change.id
            val previous = current[key]
            if (previous != null && change.updatedAt <= previous.updatedAt) continue
            // Comme pour la reprise : une écriture sans titre, affiche ou extension ne les efface pas.
            val merged = change.copy(
                title = change.title.ifBlank { previous?.title.orEmpty() },
                image = change.image ?: previous?.image,
                extension = change.extension ?: previous?.extension,
                sourceId = null,
            )
            current[key] = merged
            accepted += merged
        }
        if (accepted.isNotEmpty()) {
            c.prepareStatement(
                "INSERT INTO favorite (account_id, source_id, type, item_id, title, image, extension, deleted, updated_at, seq) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, nextval('sync_seq')) " +
                    "ON CONFLICT (account_id, source_id, type, item_id) DO UPDATE SET title = EXCLUDED.title, image = EXCLUDED.image, " +
                    "extension = EXCLUDED.extension, deleted = EXCLUDED.deleted, updated_at = EXCLUDED.updated_at, seq = EXCLUDED.seq",
            ).use { st ->
                for (f in accepted) {
                    st.setLong(1, accountId)
                    st.setString(2, sourceId)
                    st.setString(3, f.type.name)
                    st.setString(4, f.id)
                    st.setString(5, f.title)
                    st.setString(6, f.image)
                    st.setString(7, f.extension)
                    st.setBoolean(8, f.deleted)
                    st.setLong(9, f.updatedAt)
                    st.addBatch()
                }
                st.executeBatch()
            }
        }
        Counts(accepted.size, changes.size - accepted.size)
    }

    fun favoritesAfter(accountId: Long, sourceId: String, after: Long, limit: Int): Page<FavoriteChange> = dataSource.connection.use { c ->
        c.prepareStatement("SELECT * FROM favorite WHERE account_id = ? AND source_id = ? AND seq > ? ORDER BY seq LIMIT ?").use { st ->
            st.setLong(1, accountId)
            st.setString(2, sourceId)
            st.setLong(3, after)
            st.setInt(4, limit + 1)
            st.executeQuery().use { rs -> page(rs, after, limit) { it.favorite() } }
        }
    }

    /** Les envois d'un même compte passent l'un après l'autre (voir le curseur, plus haut). */
    private fun lockAccount(c: Connection, accountId: Long) {
        c.prepareStatement("SELECT id FROM account WHERE id = ? FOR NO KEY UPDATE").use { st ->
            st.setLong(1, accountId)
            st.executeQuery().use { }
        }
    }

    private fun <T> page(rs: ResultSet, after: Long, limit: Int, read: (ResultSet) -> T): Page<T> {
        val items = ArrayList<T>()
        var next = after
        var more = false
        while (rs.next()) {
            if (items.size == limit) {
                more = true
                break
            }
            items += read(rs)
            next = rs.getLong("seq")
        }
        return Page(items, next, more)
    }

    private fun ResultSet.progress(sourceId: String) = ProgressRecord(
        sourceId = sourceId,
        type = ProgressType.valueOf(getString("type")),
        contentId = getString("content_id"),
        seriesId = getString("series_id"),
        season = nullableInt("season"),
        episode = nullableInt("episode"),
        positionMs = getLong("position_ms"),
        durationMs = getLong("duration_ms"),
        completed = getBoolean("completed"),
        updatedAt = getLong("updated_at"),
        title = getString("title"),
        image = getString("image"),
        extension = getString("extension"),
        next = getString("next_content_id")?.let { EpisodeRef(it, getInt("next_season"), getInt("next_number")) },
    )

    private fun ResultSet.favorite() = FavoriteChange(
        type = ContentType.valueOf(getString("type")),
        id = getString("item_id"),
        title = getString("title"),
        image = getString("image"),
        extension = getString("extension"),
        updatedAt = getLong("updated_at"),
        deleted = getBoolean("deleted"),
    )

    private fun ResultSet.nullableInt(column: String): Int? = getInt(column).takeIf { !wasNull() }

    private fun PreparedStatement.setNullableInt(index: Int, value: Int?) {
        if (value == null) setNull(index, Types.INTEGER) else setInt(index, value)
    }

    private fun <T> transaction(block: (Connection) -> T): T = dataSource.connection.use { c ->
        val previous = c.autoCommit
        c.autoCommit = false
        try {
            block(c).also { c.commit() }
        } catch (e: Throwable) {
            c.rollback()
            throw e
        } finally {
            c.autoCommit = previous
        }
    }
}
