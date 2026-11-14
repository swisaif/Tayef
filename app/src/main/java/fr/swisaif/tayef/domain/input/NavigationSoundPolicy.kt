package fr.swisaif.tayef.domain.input

/**
 * Quand jouer le « bip » de navigation (ticket #33) : seulement si le focus a **réellement bougé**, si le réglage est
 * activé, hors du lecteur, et au plus une fois toutes les [minIntervalMs] (appui maintenu ou défilement rapide : jamais
 * de rafale). Règle pure, horloge fournie par l'appelant.
 */
class NavigationSoundPolicy(private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS) {

    private var lastPlayedAt: Long? = null

    fun shouldPlay(moved: Boolean, enabled: Boolean, suppressed: Boolean, nowMs: Long): Boolean {
        if (!moved || !enabled || suppressed) return false
        val last = lastPlayedAt
        if (last != null && nowMs - last < minIntervalMs) return false
        lastPlayedAt = nowMs
        return true
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 60L
    }
}
