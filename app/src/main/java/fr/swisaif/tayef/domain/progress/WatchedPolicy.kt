package fr.swisaif.tayef.domain.progress

/** État de visionnage déduit de la dernière lecture (maître 3.14). */
enum class WatchStatus { NOT_STARTED, STARTED, WATCHED }

/**
 * Seuils « regardé » et « commencé » : unique source de vérité (valeurs documentées dans ARCHITECTURE_DECISIONS.md).
 *
 * - [thresholdPercent] : part de la durée à partir de laquelle un contenu est « regardé » (80 à 99 %, défaut 92 %) ;
 * - [STARTED_MIN_POSITION_MS] : en dessous, le contenu est considéré comme jamais commencé ;
 * - durée inconnue ou nulle : jamais « regardé » par le seuil, seule la fin de lecture compte.
 */
class WatchedPolicy(thresholdPercent: Int = DEFAULT_THRESHOLD_PERCENT) {

    val thresholdPercent: Int = clampPercent(thresholdPercent)

    /** Vrai si la position atteint le seuil de la durée connue. */
    fun isReachedByPosition(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0 && positionMs * 100 >= durationMs * thresholdPercent

    /** Vrai si la lecture doit être enregistrée comme terminée : fin de lecture ou seuil atteint. */
    fun completionOf(positionMs: Long, durationMs: Long, ended: Boolean): Boolean =
        ended || isReachedByPosition(positionMs, durationMs)

    fun status(record: ProgressRecord?): WatchStatus = when {
        record == null -> WatchStatus.NOT_STARTED
        record.completed || isReachedByPosition(record.positionMs, record.durationMs) -> WatchStatus.WATCHED
        record.positionMs >= STARTED_MIN_POSITION_MS -> WatchStatus.STARTED
        else -> WatchStatus.NOT_STARTED
    }

    /** Fraction lue (0 à 1) pour la fine barre des miniatures ; 0 si la durée est inconnue. */
    fun fraction(record: ProgressRecord?): Float {
        if (record == null || record.durationMs <= 0) return 0f
        return (record.positionMs.toFloat() / record.durationMs).coerceIn(0f, 1f)
    }

    companion object {
        const val MIN_THRESHOLD_PERCENT = 80
        const val MAX_THRESHOLD_PERCENT = 99
        const val DEFAULT_THRESHOLD_PERCENT = 92
        const val STARTED_MIN_POSITION_MS = 30_000L

        fun clampPercent(percent: Int): Int = percent.coerceIn(MIN_THRESHOLD_PERCENT, MAX_THRESHOLD_PERCENT)
    }
}
