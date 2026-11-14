package fr.swisaif.tayef.domain.progress

/**
 * Durée annoncée par la source (« 01:45:30 », « 45:12 »), utilisée seulement quand le lecteur ne connaît pas la durée
 * (maître 3.14). Toute valeur illisible donne 0 : aucune durée n'est inventée.
 */
object DurationHint {

    private const val MS_PER_SECOND = 1_000L
    private const val SECONDS_PER_MINUTE = 60L
    private const val SECONDS_PER_HOUR = 3_600L

    fun parseMs(text: String?): Long {
        val parts = text?.trim()?.split(':') ?: return 0L
        if (parts.size !in 2..3) return 0L
        val numbers = parts.map { it.trim().toLongOrNull()?.takeIf { n -> n >= 0 } ?: return 0L }
        val seconds = if (numbers.size == 3) {
            numbers[0] * SECONDS_PER_HOUR + numbers[1] * SECONDS_PER_MINUTE + numbers[2]
        } else {
            numbers[0] * SECONDS_PER_MINUTE + numbers[1]
        }
        return seconds * MS_PER_SECOND
    }
}
