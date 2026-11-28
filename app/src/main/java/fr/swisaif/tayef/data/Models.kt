package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.catalog.ArchiveProgramme
import fr.swisaif.tayef.domain.catalog.GuideReport
import fr.swisaif.tayef.domain.progress.ProgressTarget
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------- Réponses Xtream ----------

@Serializable
data class Credentials(
    val server: String,
    val username: String,
    val password: String,
    val outputFormat: String = "m3u8",
    /** Identifiant interne stable de la source (UUID généré à sa création) : ni l'URL ni l'utilisateur. */
    val sourceId: String = "",
)

@Serializable
data class UserInfo(
    val username: String? = null,
    val auth: String? = null,
    val status: String? = null,
    @SerialName("exp_date") val expDate: String? = null,
    @SerialName("max_connections") val maxConnections: String? = null,
    @SerialName("active_cons") val activeConnections: String? = null,
    @SerialName("allowed_output_formats") val allowedOutputFormats: List<String> = emptyList(),
)

@Serializable
data class Category(
    @SerialName("category_id") val id: String = "",
    @SerialName("category_name") val name: String = "",
    @SerialName("parent_id") val parentId: String? = null,
)

/** Ligne de la liste des catégories : catégorie du serveur, ou regroupement local (repère « Local »). */
data class CategoryRow(
    val id: String,
    val name: String,
    /** Libellé localisé pour un regroupement local (le nom reste vide). */
    val labelRes: Int? = null,
    val isLocal: Boolean = false,
)

@Serializable
data class LiveStream(
    val num: String? = null,
    val name: String = "",
    @SerialName("stream_id") val streamId: String = "",
    @SerialName("stream_icon") val icon: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    /** Rattrapage annoncé par le serveur (ticket #87) : `1` si la chaîne a une archive. */
    @SerialName("tv_archive") val tvArchive: String? = null,
    /** Durée de l'archive annoncée, en jours. */
    @SerialName("tv_archive_duration") val tvArchiveDuration: String? = null,
    /** Identifiant de la chaîne dans le guide des programmes du serveur. */
    @SerialName("epg_channel_id") val epgChannelId: String? = null,
)

@Serializable
data class VodStream(
    @SerialName("stream_id") val streamId: String = "",
    val name: String = "",
    @SerialName("stream_icon") val icon: String? = null,
    val rating: String? = null,
    @SerialName("container_extension") val extension: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    val added: String? = null,
)

@Serializable
data class SeriesStream(
    @SerialName("series_id") val seriesId: String = "",
    val name: String = "",
    val cover: String? = null,
    val rating: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    val added: String? = null,
    @SerialName("last_modified") val lastModified: String? = null,
)

/**
 * Champs lus des grandes listes en flux (ticket #136), dans l'ordre de [ListFields.names] ; tout autre champ est sauté.
 * Mêmes valeurs par défaut que les classes ci-dessus (`null` d'un champ non nul → texte vide, comme `coerceInputValues`).
 */
internal object StreamFields {
    val LIVE = ListFields(
        listOf("num", "name", "stream_id", "stream_icon", "category_id", "tv_archive", "tv_archive_duration", "epg_channel_id"),
    ) { v ->
        LiveStream(
            num = v[0], name = v[1] ?: "", streamId = v[2] ?: "", icon = v[3], categoryId = v[4],
            tvArchive = v[5], tvArchiveDuration = v[6], epgChannelId = v[7],
        )
    }

    val VOD = ListFields(listOf("stream_id", "name", "stream_icon", "rating", "container_extension", "category_id", "added")) { v ->
        VodStream(streamId = v[0] ?: "", name = v[1] ?: "", icon = v[2], rating = v[3], extension = v[4], categoryId = v[5], added = v[6])
    }

    val SERIES = ListFields(listOf("series_id", "name", "cover", "rating", "category_id", "added", "last_modified")) { v ->
        SeriesStream(seriesId = v[0] ?: "", name = v[1] ?: "", cover = v[2], rating = v[3], categoryId = v[4], added = v[5], lastModified = v[6])
    }
}

// ---------- Modèles de l'app ----------

@Serializable
enum class ContentType { LIVE, MOVIE, SERIES }

data class CatalogItem(
    val id: String,
    val title: String,
    val image: String?,
    val type: ContentType,
    val rating: String? = null,
    val extension: String? = null,
    /** Date d'ajout fournie par la source (millisecondes Unix), `null` si absente ou invalide. */
    val addedAt: Long? = null,
    val categoryId: String? = null,
    /** Numéro de chaîne fourni par la source (LIVE seulement). */
    val num: String? = null,
    /** LIVE : nombre de variantes (« X », « X HD »…) regroupées sous cette entrée principale ; 1 = aucune. */
    val variantCount: Int = 1,
    /** LIVE : jours de rattrapage annoncés par le serveur ([fr.swisaif.tayef.domain.catalog.CatchUp]), `null` sans. */
    val archiveDays: Int? = null,
    /** LIVE : identifiant de la chaîne dans le guide des programmes du serveur, `null` s'il n'est pas fourni. */
    val epgChannelId: String? = null,
) {
    val favoriteKey: String get() = "${type.name}:$id"

    /** Favori correspondant à ce contenu pour la source [sourceId] (jamais le titre seul comme identité). */
    fun toFavorite(sourceId: String) = FavoriteItem(type, id, title, image, extension, sourceId)
}

data class MovieDetail(
    val id: String,
    val title: String,
    val poster: String?,
    val backdrop: String?,
    val plot: String?,
    val genre: String?,
    val cast: String?,
    val director: String?,
    val year: String?,
    val duration: String?,
    val rating: String?,
    val extension: String?,
    /** Bande-annonce YouTube fournie par le serveur (identifiant), ticket #89. */
    val trailer: String? = null,
    /** Badges techniques d'après les informations vidéo et audio du serveur (« 4K », « HDR », « 5.1 »), ticket #89. */
    val badges: List<String> = emptyList(),
)

data class Episode(
    val id: String,
    val season: Int,
    val number: Int,
    val title: String,
    val plot: String?,
    val image: String?,
    val duration: String?,
    val extension: String?,
)

data class SeriesDetail(
    val id: String,
    val title: String,
    val cover: String?,
    val backdrop: String?,
    val plot: String?,
    val genre: String?,
    val cast: String?,
    val year: String?,
    val rating: String?,
    val seasons: Map<Int, List<Episode>>,
    /** Ticket #89 : bande-annonce YouTube (identifiant), réalisation, durée moyenne d'un épisode en minutes. */
    val trailer: String? = null,
    val director: String? = null,
    val episodeMinutes: Int? = null,
)

data class EpgEntry(
    val title: String,
    val description: String,
    val start: Long,
    val end: Long,
) {
    fun isNow(now: Long = System.currentTimeMillis()) = now in start until end
    fun progress(now: Long = System.currentTimeMillis()): Float =
        if (end <= start) 0f else ((now - start).toFloat() / (end - start)).coerceIn(0f, 1f)
}

/**
 * Identité d'un favori : source + type + identifiant stable fourni par la source, jamais le titre. Une série est un
 * favori à part entière ([ContentType.SERIES], identifiant de la série) : ses épisodes ne le deviennent pas.
 */
data class FavoriteKey(val sourceId: String, val type: ContentType, val id: String)

@Serializable
data class FavoriteItem(
    val type: ContentType,
    val id: String,
    val title: String,
    val image: String? = null,
    val extension: String? = null,
    /**
     * Source propriétaire du favori. Vide pour un favori enregistré avant l'identification par source : il est alors
     * adopté par la source courante (voir `FavoritesRepository.adoptLegacy`).
     */
    val sourceId: String = "",
) {
    val favoriteKey: FavoriteKey get() = FavoriteKey(sourceId, type, id)

    fun toCatalogItem() = CatalogItem(id, title, image, type, extension = extension)
}

data class SearchResults(
    val live: List<LiveStream> = emptyList(),
    val movies: List<CatalogItem> = emptyList(),
    val series: List<CatalogItem> = emptyList(),
) {
    val isEmpty: Boolean get() = live.isEmpty() && movies.isEmpty() && series.isEmpty()
}

// ---------- Lecture ----------

/** Informations de la fiche affichées dans le panneau « Infos » du lecteur : uniquement des données reçues de la source. */
data class PlayInfo(
    val plot: String? = null,
    val cast: String? = null,
    val genre: String? = null,
    val duration: String? = null,
    val rating: String? = null,
    val year: String? = null,
)

data class PlayItem(
    val title: String,
    val url: String,
    val fallbackUrl: String? = null,
    val subtitle: String? = null,
    val image: String? = null,
    val liveStreamId: String? = null,
    /** Numéro de chaîne (LIVE) pour le zapping numérique. */
    val number: Int? = null,
    /** Identité de progression ; `null` en LIVE (aucune progression ni coche). */
    val progress: ProgressTarget? = null,
    /** Favori basculé depuis le lecteur : la chaîne, le film, ou la série d'un épisode. */
    val favorite: FavoriteItem? = null,
    val info: PlayInfo? = null,
    /** Programme revu (rattrapage, ticket #87) : de quoi recomposer l'adresse à une autre minute. Aucune adresse ni identifiant. */
    val replay: ReplaySource? = null,
)

/** Chaîne et programme d'un rattrapage : le lecteur demande au dépôt l'adresse à la minute voulue ([ReplaySource.programme]). */
data class ReplaySource(val streamId: String, val programme: ArchiveProgramme) {
    /** Durée du programme selon le guide du serveur. */
    val lengthMs: Long get() = (programme.endMs - programme.startMs).coerceAtLeast(0)
}

/** Résultat du test du guide (ticket #88) : chaînes du Direct, celles qui donnent un identifiant de guide, échantillon mesuré. */
data class GuideCheck(val channels: Int, val withGuideId: Int, val report: GuideReport)

/** File de lecture partagée entre l'écran appelant et le lecteur (zapping, épisode suivant). */
class PlaybackQueue {
    var items: List<PlayItem> = emptyList()
        private set
    var startIndex: Int = 0
        private set
    var isLive: Boolean = false
        private set

    /** Position de départ du premier contenu : « Reprendre à … » (0 = depuis le début). */
    var startPositionMs: Long = 0L
        private set

    fun set(items: List<PlayItem>, startIndex: Int, isLive: Boolean, startPositionMs: Long = 0L) {
        this.items = items
        this.startIndex = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        this.isLive = isLive
        this.startPositionMs = startPositionMs.coerceAtLeast(0L)
    }
}
