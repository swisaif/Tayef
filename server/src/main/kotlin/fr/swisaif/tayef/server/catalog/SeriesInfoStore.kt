package fr.swisaif.tayef.server.catalog

import java.sql.Timestamp
import java.sql.Types
import javax.sql.DataSource

/**
 * Fiches de séries gardées en base (ticket #165), uniquement par requêtes paramétrées. Une fiche est liée à l'abonnement (pas à
 * la liste des séries) : actualiser la liste ne vide pas les fiches déjà lues ; supprimer l'abonnement les supprime.
 */
class SeriesInfoStore(private val dataSource: DataSource) {

    fun load(sourceId: String, seriesId: String): SeriesInfo? = dataSource.connection.use { c ->
        val head = c.prepareStatement(
            "SELECT fetched_at, expires_at, title, cover, backdrop, plot, genre, cast_names, year, rating, trailer, director, episode_minutes " +
                "FROM series_info WHERE source_id = ? AND series_id = ?",
        ).use { st ->
            st.setString(1, sourceId)
            st.setString(2, seriesId)
            st.executeQuery().use { rs ->
                if (!rs.next()) return@use null
                SeriesInfo(
                    title = rs.getString(3), cover = rs.getString(4), backdrop = rs.getString(5), plot = rs.getString(6),
                    genre = rs.getString(7), cast = rs.getString(8), year = rs.getString(9), rating = rs.getString(10),
                    trailer = rs.getString(11), director = rs.getString(12), episodeMinutes = rs.getInt(13).takeIf { !rs.wasNull() },
                    episodes = emptyList(), fetchedAtMs = rs.getTimestamp(1).time, expiresAtMs = rs.getTimestamp(2).time,
                )
            }
        } ?: return@use null
        val episodes = c.prepareStatement(
            "SELECT episode_id, season, number, title, plot, image, duration, extension FROM series_episode " +
                "WHERE source_id = ? AND series_id = ? ORDER BY position",
        ).use { st ->
            st.setString(1, sourceId)
            st.setString(2, seriesId)
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) {
                        add(
                            SeriesEpisode(
                                id = rs.getString(1), season = rs.getInt(2).takeIf { !rs.wasNull() }, number = rs.getInt(3).takeIf { !rs.wasNull() },
                                title = rs.getString(4), plot = rs.getString(5), image = rs.getString(6), duration = rs.getString(7),
                                extension = rs.getString(8),
                            ),
                        )
                    }
                }
            }
        }
        SeriesInfo(
            head.title, head.cover, head.backdrop, head.plot, head.genre, head.cast, head.year, head.rating, head.trailer, head.director,
            head.episodeMinutes, episodes, head.fetchedAtMs, head.expiresAtMs,
        )
    }

    /**
     * Remplace la fiche et ses épisodes (une seule transaction **courte** : la fiche est lue et analysée en entier avant). Une
     * [java.sql.SQLException] veut dire que l'abonnement a disparu ou changé entre-temps : l'appelant n'écrit rien de plus.
     */
    fun replace(sourceId: String, seriesId: String, info: SeriesInfo) {
        dataSource.connection.use { c ->
            c.autoCommit = false
            try {
                c.prepareStatement("DELETE FROM series_info WHERE source_id = ? AND series_id = ?").use { st ->
                    st.setString(1, sourceId)
                    st.setString(2, seriesId)
                    st.executeUpdate()
                }
                c.prepareStatement(
                    "INSERT INTO series_info (source_id, series_id, fetched_at, expires_at, title, cover, backdrop, plot, genre, cast_names, " +
                        "year, rating, trailer, director, episode_minutes) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                ).use { st ->
                    st.setString(1, sourceId)
                    st.setString(2, seriesId)
                    st.setTimestamp(3, Timestamp(info.fetchedAtMs))
                    st.setTimestamp(4, Timestamp(info.expiresAtMs))
                    st.setString(5, info.title)
                    st.setString(6, info.cover)
                    st.setString(7, info.backdrop)
                    st.setString(8, info.plot)
                    st.setString(9, info.genre)
                    st.setString(10, info.cast)
                    st.setString(11, info.year)
                    st.setString(12, info.rating)
                    st.setString(13, info.trailer)
                    st.setString(14, info.director)
                    if (info.episodeMinutes != null) st.setInt(15, info.episodeMinutes) else st.setNull(15, Types.INTEGER)
                    st.executeUpdate()
                }
                c.prepareStatement(
                    "INSERT INTO series_episode (source_id, series_id, episode_id, position, season, number, title, plot, image, duration, extension) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (source_id, series_id, episode_id) DO UPDATE SET " +
                        "position = EXCLUDED.position, season = EXCLUDED.season, number = EXCLUDED.number, title = EXCLUDED.title, " +
                        "plot = EXCLUDED.plot, image = EXCLUDED.image, duration = EXCLUDED.duration, extension = EXCLUDED.extension",
                ).use { st ->
                    info.episodes.forEachIndexed { index, e ->
                        st.setString(1, sourceId)
                        st.setString(2, seriesId)
                        st.setString(3, e.id)
                        st.setInt(4, index)
                        if (e.season != null) st.setInt(5, e.season) else st.setNull(5, Types.INTEGER)
                        if (e.number != null) st.setInt(6, e.number) else st.setNull(6, Types.INTEGER)
                        st.setString(7, e.title)
                        st.setString(8, e.plot)
                        st.setString(9, e.image)
                        st.setString(10, e.duration)
                        st.setString(11, e.extension)
                        st.addBatch()
                    }
                    st.executeBatch()
                }
                c.commit()
            } catch (e: Throwable) {
                try {
                    c.rollback()
                } catch (ignored: java.sql.SQLException) {
                    // la connexion est perdue : la base défait la transaction
                }
                throw e
            }
        }
    }
}
