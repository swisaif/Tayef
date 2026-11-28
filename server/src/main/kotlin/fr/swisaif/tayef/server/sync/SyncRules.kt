package fr.swisaif.tayef.server.sync

import fr.swisaif.tayef.domain.progress.EpisodeRef

/**
 * Règles de la synchronisation (ticket #170), sans base ni réseau : validation des valeurs reçues et heure d'un appareil.
 * Une valeur hors limites refuse **tout** l'envoi (rien n'est écrit) ; aucune valeur reçue n'est recopiée dans une réponse
 * d'erreur ni dans le journal.
 */
object SyncRules {
    /** Écritures au plus par envoi, et changements au plus par page. */
    const val MAX_ITEMS = 200

    /** Une heure d'appareil plus de 5 minutes dans le futur est ramenée à l'heure du serveur. */
    const val FUTURE_TOLERANCE_MS = 5 * 60 * 1000L

    const val MAX_TITLE = 300
    const val MAX_IMAGE = 2048

    /** Position et durée bornées (7 jours) : au-delà, la valeur est fausse. */
    const val MAX_MEDIA_MS = 7 * 24 * 60 * 60 * 1000L
    const val MAX_NUMBER = 100_000

    private val ID = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val EXTENSION = Regex("^[A-Za-z0-9]{1,10}$")

    /** L'heure de l'appareil, ou celle du serveur si elle est trop loin dans le futur. */
    fun deviceTime(updatedAt: Long, serverNowMs: Long): Long =
        if (updatedAt > serverNowMs + FUTURE_TOLERANCE_MS) serverNowMs else updatedAt

    fun valid(change: ProgressChange): Boolean =
        id(change.contentId) &&
            (change.seriesId == null || id(change.seriesId)) &&
            number(change.season) && number(change.episode) &&
            change.positionMs in 0..MAX_MEDIA_MS && change.durationMs in 0..MAX_MEDIA_MS &&
            change.updatedAt >= 0 &&
            text(change.title) && image(change.image) && extension(change.extension) &&
            (change.next == null || next(change.next))

    fun valid(change: FavoriteChange): Boolean =
        id(change.id) && change.title.length <= MAX_TITLE && (change.deleted || change.title.isNotBlank()) &&
            change.updatedAt >= 0 && image(change.image) && extension(change.extension)

    private fun next(ref: EpisodeRef) = id(ref.contentId) && ref.season in 0..MAX_NUMBER && ref.number in 0..MAX_NUMBER

    private fun id(value: String) = ID.matches(value)

    private fun number(value: Int?) = value == null || value in 0..MAX_NUMBER

    private fun text(value: String?) = value == null || value.length <= MAX_TITLE

    private fun extension(value: String?) = value == null || EXTENSION.matches(value)

    /** Affiche : adresse http ou https sans espace, bornée ; jamais une autre forme. */
    private fun image(value: String?) = value == null ||
        (value.length <= MAX_IMAGE && (value.startsWith("http://") || value.startsWith("https://")) && value.none { it.isWhitespace() })
}
