package fr.swisaif.tayef.domain.progress

import kotlinx.serialization.Serializable

/**
 * Nature d'un enregistrement de progression.
 * [SERIES] n'est pas une lecture : c'est le statut global « série terminée », déduit d'une liste d'épisodes complète
 * et distinct de la progression de chaque épisode (maître 3.14).
 */
@Serializable
enum class ProgressType { MOVIE, EPISODE, SERIES }

/** Clé d'un enregistrement : deux sources ne se mélangent jamais, le titre ne sert jamais de clé. */
data class ProgressKey(val sourceId: String, val type: ProgressType, val contentId: String)

/**
 * Dernière position connue d'un film ou d'un épisode. Aucune URL, aucun identifiant de connexion.
 *
 * [title], [image] et [extension] sont des métadonnées d'affichage copiées de la source au moment de la lecture (le film,
 * ou la série pour un épisode) : la rangée « Continuer la lecture » s'affiche sans charger le catalogue. Absentes des
 * enregistrements anciens, elles sont alors résolues depuis l'index local.
 *
 * [next] : pour un épisode, l'épisode suivant **identifié par la liste d'épisodes de la source** au moment de la lecture
 * (jamais déduit) ; `null` pour le dernier épisode, un film ou un enregistrement ancien. Il sert à proposer l'épisode
 * suivant quand celui-ci est terminé, sans rien marquer comme regardé.
 */
@Serializable
data class ProgressRecord(
    val sourceId: String,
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
) {
    val key: ProgressKey get() = ProgressKey(sourceId, type, contentId)
}

/**
 * Une écriture qui ne connaît pas (ou plus) une métadonnée n'efface pas celle déjà enregistrée : une affiche, un titre,
 * une durée ou un épisode suivant temporairement absents (fiche partielle, réponse réseau incomplète) ne font jamais
 * disparaître ni dégrader une progression valide. La position, l'état « regardé » et la date viennent toujours de
 * l'écriture la plus récente.
 */
fun ProgressRecord.keepingKnownMetadata(previous: ProgressRecord?): ProgressRecord {
    if (previous == null || previous.key != key) return this
    return copy(
        seriesId = seriesId ?: previous.seriesId,
        season = season ?: previous.season,
        episode = episode ?: previous.episode,
        durationMs = if (durationMs > 0L) durationMs else previous.durationMs,
        title = title ?: previous.title,
        image = image ?: previous.image,
        extension = extension ?: previous.extension,
        next = next ?: previous.next,
    )
}

/** Identité d'un contenu en cours de lecture, fournie au lecteur par l'écran appelant (jamais pour le LIVE). */
data class ProgressTarget(
    val sourceId: String,
    val type: ProgressType,
    val contentId: String,
    val seriesId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val durationHintMs: Long = 0L,
    val title: String? = null,
    val image: String? = null,
    val extension: String? = null,
    /** Épisode suivant identifié dans la liste de la source (voir [ProgressRecord.next]). */
    val next: EpisodeRef? = null,
) {
    val key: ProgressKey get() = ProgressKey(sourceId, type, contentId)
}