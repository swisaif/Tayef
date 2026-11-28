package fr.swisaif.tayef.server.sync

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * Une reprise échangée avec un appareil (ticket #170) : les champs de [ProgressRecord] de la box, sans adresse ni
 * identifiant de connexion. [sourceId] est accepté pour que la box envoie ses enregistrements tels quels, mais **ignoré** :
 * le serveur range tout sous la source de l'abonnement du compte, et ne le renvoie jamais.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ProgressChange(
    val type: ProgressType,
    val contentId: String,
    val seriesId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val completed: Boolean = false,
    val updatedAt: Long = 0L,
    val title: String? = null,
    val image: String? = null,
    val extension: String? = null,
    val next: EpisodeRef? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val sourceId: String? = null,
) {
    fun toRecord(sourceId: String) = ProgressRecord(
        sourceId, type, contentId, seriesId, season, episode, positionMs, durationMs, completed, updatedAt, title, image, extension, next,
    )

    companion object {
        fun of(record: ProgressRecord) = ProgressChange(
            record.type, record.contentId, record.seriesId, record.season, record.episode, record.positionMs, record.durationMs,
            record.completed, record.updatedAt, record.title, record.image, record.extension, record.next,
        )
    }
}

/**
 * Un favori échangé avec un appareil : les champs de `FavoriteItem` de la box, plus [updatedAt] (heure de l'appareil, pour
 * « la plus récente gagne ») et [deleted] (une suppression se propage). [sourceId] : accepté et ignoré, comme pour la reprise.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FavoriteChange(
    val type: ContentType,
    val id: String,
    val title: String = "",
    val image: String? = null,
    val extension: String? = null,
    val updatedAt: Long = 0L,
    val deleted: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val sourceId: String? = null,
)

@Serializable
data class ProgressBatch(val items: List<ProgressChange>)

@Serializable
data class FavoriteBatch(val items: List<FavoriteChange>)

/** Une page de changements après un curseur : [next] est le curseur à renvoyer ensuite, [more] dit s'il en reste. */
@Serializable
data class ProgressPage(val items: List<ProgressChange>, val next: Long, val more: Boolean)

@Serializable
data class FavoritePage(val items: List<FavoriteChange>, val next: Long, val more: Boolean)

/** Résultat d'un envoi : écritures acceptées, et ignorées parce qu'une version plus récente existe déjà. */
@Serializable
data class WriteResult(val accepted: Int, val ignored: Int)
