package fr.swisaif.tayef.server.catalog

import java.sql.PreparedStatement
import java.sql.Timestamp
import java.sql.Types

/** Une ligne d'une section du catalogue (chaîne, film, série), prête à être écrite. */
interface CatalogRow {
    val id: String

    /** Remplit les paramètres de [CatalogSection.insertSql], dans l'ordre. */
    fun bind(st: PreparedStatement, sourceId: String, position: Int)
}

private fun PreparedStatement.setNullableInt(index: Int, value: Int?) {
    if (value != null) setInt(index, value) else setNull(index, Types.INTEGER)
}

private fun PreparedStatement.setNullableDouble(index: Int, value: Double?) {
    if (value != null) setDouble(index, value) else setNull(index, Types.DOUBLE)
}

private fun PreparedStatement.setNullableTime(index: Int, ms: Long?) {
    if (ms != null) setTimestamp(index, Timestamp(ms)) else setNull(index, Types.TIMESTAMP)
}

/** Une chaîne du Direct telle qu'elle est gardée (tickets #164) : ni l'adresse du serveur ni les identifiants. */
class LiveRow(
    override val id: String,
    val name: String,
    val icon: String?,
    val categoryId: String?,
    val num: String?,
    val archiveDays: Int?,
    val epgChannelId: String?,
    val searchKey: String,
    /** Clé des variantes de la chaîne (`ChannelVariants`), `null` si le regroupement n'est pas fiable. */
    val variantKey: String?,
) : CatalogRow {
    override fun bind(st: PreparedStatement, sourceId: String, position: Int) {
        st.setString(1, sourceId)
        st.setString(2, id)
        st.setInt(3, position)
        st.setString(4, name)
        st.setString(5, icon)
        st.setString(6, categoryId)
        st.setString(7, num)
        st.setNullableInt(8, archiveDays)
        st.setString(9, epgChannelId)
        st.setString(10, searchKey)
        st.setString(11, variantKey)
    }
}

/** Un film (ticket #165) : note et date d'ajout `null` quand la source n'en donne pas. */
class MovieRow(
    override val id: String,
    val name: String,
    val icon: String?,
    val rating: String?,
    val ratingScore: Double?,
    val extension: String?,
    val categoryId: String?,
    val addedAtMs: Long?,
    val searchKey: String,
    /** Langue reconnue dans le titre (`ContentLanguage`), `null` si inconnue. */
    val language: String?,
    /** Clé des versions du film (`TitleVersions`), `null` sans langue reconnue. */
    val variantKey: String?,
) : CatalogRow {
    override fun bind(st: PreparedStatement, sourceId: String, position: Int) {
        st.setString(1, sourceId)
        st.setString(2, id)
        st.setInt(3, position)
        st.setString(4, name)
        st.setString(5, icon)
        st.setString(6, rating)
        st.setNullableDouble(7, ratingScore)
        st.setString(8, extension)
        st.setString(9, categoryId)
        st.setNullableTime(10, addedAtMs)
        st.setString(11, searchKey)
        st.setString(12, language)
        st.setString(13, variantKey)
    }
}

/** Une série (ticket #165) ; ses épisodes sont lus à la demande (`SeriesInfoService`). */
class SeriesRow(
    override val id: String,
    val name: String,
    val cover: String?,
    val rating: String?,
    val ratingScore: Double?,
    val categoryId: String?,
    val addedAtMs: Long?,
    val searchKey: String,
    val language: String?,
    val variantKey: String?,
) : CatalogRow {
    override fun bind(st: PreparedStatement, sourceId: String, position: Int) {
        st.setString(1, sourceId)
        st.setString(2, id)
        st.setInt(3, position)
        st.setString(4, name)
        st.setString(5, cover)
        st.setString(6, rating)
        st.setNullableDouble(7, ratingScore)
        st.setString(8, categoryId)
        st.setNullableTime(9, addedAtMs)
        st.setString(10, searchKey)
        st.setString(11, language)
        st.setString(12, variantKey)
    }
}

/**
 * Une section du catalogue (ticket #165) : ses deux actions `player_api.php`, ses tables, la colonne de son compteur et ses
 * limites. Les noms de tables et de colonnes sont des constantes d'ici, jamais une saisie.
 *
 * Limites par section : le Direct tient en quelques Mio ; les films et les séries d'un fournisseur sont bien plus grands
 * (des dizaines de Mio, plus de 100 000 éléments). Voir ADR-151-06.
 */
enum class CatalogSection(
    val categoriesAction: String,
    val streamsAction: String,
    val categoryTable: String,
    val itemTable: String,
    val countColumn: String,
    val maxBytes: Long,
    val maxItems: Int,
    val insertSql: String,
) {
    LIVE(
        "get_live_categories", "get_live_streams", "live_category", "live_stream", "live_count", 64L * 1024 * 1024, 250_000,
        "INSERT INTO live_stream (source_id, stream_id, position, name, icon, category_id, num, archive_days, epg_channel_id, search_key, variant_key) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (source_id, stream_id) DO UPDATE SET position = EXCLUDED.position, " +
            "name = EXCLUDED.name, icon = EXCLUDED.icon, category_id = EXCLUDED.category_id, num = EXCLUDED.num, " +
            "archive_days = EXCLUDED.archive_days, epg_channel_id = EXCLUDED.epg_channel_id, search_key = EXCLUDED.search_key, " +
            "variant_key = EXCLUDED.variant_key",
    ),
    MOVIE(
        "get_vod_categories", "get_vod_streams", "vod_category", "vod_stream", "movie_count", 256L * 1024 * 1024, 500_000,
        "INSERT INTO vod_stream (source_id, stream_id, position, name, icon, rating, rating_score, extension, category_id, added_at, search_key, language, variant_key) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (source_id, stream_id) DO UPDATE SET position = EXCLUDED.position, " +
            "name = EXCLUDED.name, icon = EXCLUDED.icon, rating = EXCLUDED.rating, rating_score = EXCLUDED.rating_score, " +
            "extension = EXCLUDED.extension, category_id = EXCLUDED.category_id, added_at = EXCLUDED.added_at, search_key = EXCLUDED.search_key, " +
            "language = EXCLUDED.language, variant_key = EXCLUDED.variant_key",
    ),
    SERIES(
        "get_series_categories", "get_series", "series_category", "series", "series_count", 128L * 1024 * 1024, 200_000,
        "INSERT INTO series (source_id, series_id, position, name, cover, rating, rating_score, category_id, added_at, search_key, language, variant_key) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (source_id, series_id) DO UPDATE SET position = EXCLUDED.position, " +
            "name = EXCLUDED.name, cover = EXCLUDED.cover, rating = EXCLUDED.rating, rating_score = EXCLUDED.rating_score, " +
            "category_id = EXCLUDED.category_id, added_at = EXCLUDED.added_at, search_key = EXCLUDED.search_key, " +
            "language = EXCLUDED.language, variant_key = EXCLUDED.variant_key",
    ),
    ;

    /** Colonne de l'identifiant de la source de la section dans sa table (`stream_id` ou `series_id`). */
    val idColumn: String get() = if (this == SERIES) "series_id" else "stream_id"

    /** Colonne de l'adresse de l'image (logo, affiche, jaquette) ; adresse du fournisseur : jamais envoyée au navigateur (#168). */
    val imageColumn: String get() = if (this == SERIES) "cover" else "icon"
}

/** Toutes les tables de la copie d'une source, les enfants d'abord : supprimées ensemble quand la source change (#164, #165). */
val CATALOG_TABLES: List<String> = listOf(
    "series_episode", "series_info", "series", "series_category", "vod_stream", "vod_category", "live_stream", "live_category",
    "catalog_state",
)
