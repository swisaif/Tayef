package fr.swisaif.tayef.testutil

import fr.swisaif.tayef.domain.Clock

/**
 * Horloge à deux compteurs indépendants : l'heure murale (que l'utilisateur ou le réseau peut changer, y compris vers le
 * passé) et le temps écoulé monotone. Sert à prouver que les gardes courtes ne dépendent que du second.
 */
class SplitClock(
    var wall: Long = FakeClock.DEFAULT_START_MS,
    var elapsed: Long = 0L,
) : Clock {

    override fun nowMs(): Long = wall

    override fun elapsedMs(): Long = elapsed

    /** Le temps passe normalement : les deux compteurs avancent de [ms]. */
    fun tick(ms: Long) {
        wall += ms
        elapsed += ms
    }
}
