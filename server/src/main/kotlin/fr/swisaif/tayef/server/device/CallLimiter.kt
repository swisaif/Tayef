package fr.swisaif.tayef.server.device

import fr.swisaif.tayef.domain.Clock

/**
 * Limite d'appels par clé (fenêtre glissante, en mémoire) : au plus [max] appels par [windowMs] pour une même clé. La mémoire
 * est bornée : au-delà de [MAX_KEYS] clés, celles sans appel récent sont oubliées.
 */
class CallLimiter(private val clock: Clock, private val max: Int, private val windowMs: Long) {
    private val hits = HashMap<String, ArrayDeque<Long>>()

    /** Vrai si l'appel est permis (et le compte) ; faux si [key] a déjà atteint sa limite dans la fenêtre. */
    @Synchronized
    fun allow(key: String): Boolean {
        val now = clock.nowMs()
        val queue = hits.getOrPut(key) { ArrayDeque() }
        while (queue.isNotEmpty() && now - queue.first() >= windowMs) queue.removeFirst()
        if (queue.size >= max) return false
        queue.addLast(now)
        if (hits.size > MAX_KEYS) hits.entries.removeIf { (_, q) -> q.isEmpty() || now - q.last() >= windowMs }
        return true
    }

    private companion object {
        const val MAX_KEYS = 10_000
    }
}

