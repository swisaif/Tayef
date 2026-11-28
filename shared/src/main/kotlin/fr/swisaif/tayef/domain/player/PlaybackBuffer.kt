package fr.swisaif.tayef.domain.player

/**
 * Mémoire tampon du lecteur (ticket #81) : combien de vidéo attendre avant de démarrer. Plus court = lancement plus rapide,
 * mais plus de risque de coupure sur un réseau irrégulier.
 *
 * - **Films et épisodes** : démarrage après 1,5 s de vidéo (au lieu de 2,5 s, valeur par défaut de Media3), reprise après
 *   3 s (au lieu de 5 s) en cas de coupure. Un fichier se télécharge plus vite qu'il ne se lit : le risque est faible.
 * - **Direct** : valeurs par défaut de Media3, inchangées tant que l'effet d'une réduction n'a pas été **mesuré sur la
 *   box** (coupures sur une même chaîne pendant 10 minutes, avant / après).
 *
 * Toutes les durées sont en millisecondes ; les deux premières bornent la mémoire tampon pendant la lecture.
 */
object PlaybackBuffer {

    data class Durations(
        val minBufferMs: Int,
        val maxBufferMs: Int,
        val bufferForPlaybackMs: Int,
        val bufferForPlaybackAfterRebufferMs: Int,
    )

    /** Valeurs par défaut de Media3 (`DefaultLoadControl`), reprises ici pour être testées et comparées. */
    const val DEFAULT_MIN_BUFFER_MS = 50_000
    const val DEFAULT_MAX_BUFFER_MS = 50_000
    const val DEFAULT_START_MS = 2_500
    const val DEFAULT_AFTER_REBUFFER_MS = 5_000

    /** Films et épisodes : démarrage plus rapide. */
    const val VOD_START_MS = 1_500
    const val VOD_AFTER_REBUFFER_MS = 3_000

    fun forContent(isLive: Boolean): Durations =
        if (isLive) {
            Durations(DEFAULT_MIN_BUFFER_MS, DEFAULT_MAX_BUFFER_MS, DEFAULT_START_MS, DEFAULT_AFTER_REBUFFER_MS)
        } else {
            Durations(DEFAULT_MIN_BUFFER_MS, DEFAULT_MAX_BUFFER_MS, VOD_START_MS, VOD_AFTER_REBUFFER_MS)
        }
}
