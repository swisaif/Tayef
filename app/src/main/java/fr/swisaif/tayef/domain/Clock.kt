package fr.swisaif.tayef.domain

/**
 * Horloge injectable.
 * Les règles de durée longue (absence de 2 h, anti-rebond de 60 s) lisent l'heure murale ; les gardes courtes
 * (400 ms de la fenêtre de sortie, écriture de progression toutes les 10 s) lisent le temps écoulé monotone, que les
 * changements d'heure de l'appareil (synchronisation réseau, horloge reculée) ne perturbent pas.
 */
fun interface Clock {
    /** Heure murale de l'appareil, millisecondes Unix. */
    fun nowMs(): Long

    /** Temps écoulé monotone en millisecondes ; par défaut l'heure murale (horloges de test). */
    fun elapsedMs(): Long = nowMs()
}

/** Horloge réelle de l'appareil. */
object SystemWallClock : Clock {
    override fun nowMs(): Long = System.currentTimeMillis()

    override fun elapsedMs(): Long = System.nanoTime() / NANOS_PER_MS

    private const val NANOS_PER_MS = 1_000_000L
}
