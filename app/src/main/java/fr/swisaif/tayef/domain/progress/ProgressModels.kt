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

/** Dernière position connue d'un film ou d'un épisode. Aucune URL, aucun identifiant de connexion. */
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
) {
    val key: ProgressKey get() = ProgressKey(sourceId, type, contentId)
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
) {
    val key: ProgressKey get() = ProgressKey(sourceId, type, contentId)
}
