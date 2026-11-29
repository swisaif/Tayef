package fr.swisaif.tayef.server.stream

import fr.swisaif.tayef.domain.Clock
import java.util.concurrent.atomic.AtomicBoolean

/** Une lecture en cours, rendue par [PlaybackLimiter.acquire] ; [release] une seule fois, à la fin de la requête. */
class PlaybackLease internal constructor(private val onRelease: () -> Unit) {
    private val released = AtomicBoolean(false)

    fun release() {
        if (released.compareAndSet(false, true)) onRelease()
    }
}

/**
 * Lectures simultanées par compte (ticket #169). Une « lecture » est un **contenu distinct** (type + identifiant), pas
 * une connexion : un film ouvre plusieurs requêtes `Range` (avancer, reculer), elles comptent pour une seule lecture.
 *
 * - Une lecture est comptée tant qu'une de ses requêtes est en cours, puis encore [idleMs] après la dernière (les pauses
 *   entre deux requêtes d'un même film ne perdent pas la place).
 * - Au-delà de [maxPerAccount] lectures, un nouveau contenu prend la place d'une lecture **sans requête en cours** (la
 *   plus ancienne), s'il y en a une : changer de chaîne vite ne bloque pas, car une chaîne quittée n'occupe plus aucune
 *   connexion chez le fournisseur. Sinon : refusé.
 *
 * En mémoire, bornée par le nombre de comptes × [maxPerAccount].
 */
class PlaybackLimiter(
    private val clock: Clock,
    private val maxPerAccount: Int = 2,
    private val idleMs: Long = 30_000,
) {
    private class Playback(var inFlight: Int, var lastMs: Long)

    private val accounts = HashMap<Long, LinkedHashMap<String, Playback>>()

    /** Une place pour [content] du compte, ou `null` si toutes sont prises par des lectures en cours. */
    @Synchronized
    fun acquire(accountId: Long, content: String): PlaybackLease? {
        val now = clock.nowMs()
        val playbacks = accounts.getOrPut(accountId) { LinkedHashMap() }
        playbacks.values.removeIf { it.inFlight == 0 && now - it.lastMs >= idleMs }
        val existing = playbacks[content]
        if (existing == null) {
            if (playbacks.size >= maxPerAccount) {
                val idle = playbacks.entries.filter { it.value.inFlight == 0 }.minByOrNull { it.value.lastMs } ?: return null
                playbacks.remove(idle.key)
            }
            playbacks[content] = Playback(1, now)
        } else {
            existing.inFlight++
            existing.lastMs = now
        }
        return PlaybackLease { release(accountId, content) }
    }

    @Synchronized
    private fun release(accountId: Long, content: String) {
        val playback = accounts[accountId]?.get(content) ?: return
        playback.inFlight = (playback.inFlight - 1).coerceAtLeast(0)
        playback.lastMs = clock.nowMs()
    }

    /** Lectures comptées pour le compte (essais). */
    @Synchronized
    fun count(accountId: Long): Int {
        val now = clock.nowMs()
        return accounts[accountId]?.values?.count { it.inFlight > 0 || now - it.lastMs < idleMs } ?: 0
    }
}
