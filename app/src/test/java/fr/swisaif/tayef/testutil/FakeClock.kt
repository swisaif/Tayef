package fr.swisaif.tayef.testutil

import fr.swisaif.tayef.domain.Clock

/**
 * Horloge murale factice et modifiable : les tests avancent le temps à la main (aucun `Thread.sleep`, aucune attente
 * réelle). Les règles de durée (2 h d'absence, anti-rebond de 60 s, masquage à 5 s…) se vérifient ainsi à la milliseconde.
 */
class FakeClock(var now: Long = DEFAULT_START_MS) : Clock {

    override fun nowMs(): Long = now

    /** Avance l'horloge de [ms] millisecondes et renvoie la nouvelle heure. */
    fun advance(ms: Long): Long {
        now += ms
        return now
    }

    companion object {
        /** 14 novembre 2023, 22:13:20 UTC : date quelconque, multiple de 1 000 ms, pour des calculs lisibles. */
        const val DEFAULT_START_MS = 1_700_000_000_000L
    }
}
