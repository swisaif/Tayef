package fr.swisaif.tayef.server.sync

import fr.swisaif.tayef.domain.sync.SyncLimits

/**
 * Règles de la synchronisation (ticket #170), sans base ni réseau : validation des valeurs reçues et heure d'un appareil.
 * Une valeur hors limites refuse **tout** l'envoi (rien n'est écrit) ; aucune valeur reçue n'est recopiée dans une réponse
 * d'erreur ni dans le journal. Les limites elles-mêmes sont dans `shared` ([SyncLimits]), communes avec la box (#230).
 */
object SyncRules {
    /** Écritures au plus par envoi, et changements au plus par page. */
    const val MAX_ITEMS = 200

    /** Une heure d'appareil plus de 5 minutes dans le futur est ramenée à l'heure du serveur. */
    const val FUTURE_TOLERANCE_MS = 5 * 60 * 1000L

    const val MAX_TITLE = SyncLimits.MAX_TITLE
    const val MAX_IMAGE = SyncLimits.MAX_IMAGE
    const val MAX_MEDIA_MS = SyncLimits.MAX_MEDIA_MS
    const val MAX_NUMBER = SyncLimits.MAX_NUMBER

    /** L'heure de l'appareil, ou celle du serveur si elle est trop loin dans le futur. */
    fun deviceTime(updatedAt: Long, serverNowMs: Long): Long =
        if (updatedAt > serverNowMs + FUTURE_TOLERANCE_MS) serverNowMs else updatedAt

    fun valid(change: ProgressChange): Boolean = SyncLimits.progress(
        change.contentId, change.seriesId, change.season, change.episode, change.positionMs, change.durationMs,
        change.updatedAt, change.title, change.image, change.extension, change.next,
    )

    fun valid(change: FavoriteChange): Boolean =
        SyncLimits.favorite(change.id, change.title, change.deleted, change.updatedAt, change.image, change.extension)
}
