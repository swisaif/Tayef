package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.domain.Clock

/**
 * Limite d'essais de connexion (ticket #157), **par adresse e-mail** (en minuscules), en mémoire, consultée **avant** tout
 * calcul d'Argon2id.
 *
 * - Après [maxFailures] échecs en moins de [windowMs], l'adresse est bloquée pendant un délai qui double à chaque nouveau
 *   blocage ([firstCooldownMs], puis ×2, au plus [maxCooldownMs]). Une connexion réussie efface tout.
 * - Pourquoi pas par adresse IP : derrière le proxy HTTPS, toutes les requêtes arrivent de la même adresse ; un en-tête
 *   transmis par le client se falsifie. La limite par IP réelle viendra avec le déploiement (en-tête du proxy de confiance).
 * - Limite assumée : quelqu'un qui connaît une adresse peut la bloquer, au plus [maxCooldownMs] à la fois (ADR-151-02).
 */
class LoginThrottle(
    private val clock: Clock,
    private val maxFailures: Int = 5,
    private val windowMs: Long = 15 * MINUTE_MS,
    private val firstCooldownMs: Long = MINUTE_MS,
    private val maxCooldownMs: Long = 15 * MINUTE_MS,
) {
    private class Entry(var failures: Int, var firstFailureMs: Long, var lockedUntilMs: Long, var cooldownMs: Long)

    private val entries = HashMap<String, Entry>()

    /** Millisecondes à attendre avant un nouvel essai pour [key], ou 0 si l'essai est permis. */
    @Synchronized
    fun waitMs(key: String): Long {
        val entry = entries[key] ?: return 0
        return (entry.lockedUntilMs - clock.nowMs()).coerceAtLeast(0)
    }

    @Synchronized
    fun failure(key: String) {
        val now = clock.nowMs()
        val entry = entries.getOrPut(key) { Entry(0, now, 0, 0) }
        if (now - entry.firstFailureMs > windowMs) {
            entry.failures = 0
            entry.firstFailureMs = now
        }
        entry.failures++
        if (entry.failures >= maxFailures) {
            entry.cooldownMs = if (entry.cooldownMs == 0L) firstCooldownMs else (entry.cooldownMs * 2).coerceAtMost(maxCooldownMs)
            entry.lockedUntilMs = now + entry.cooldownMs
            entry.failures = 0
            entry.firstFailureMs = now
        }
        if (entries.size > MAX_ENTRIES) prune(now)
    }

    @Synchronized
    fun success(key: String) {
        entries.remove(key)
    }

    /** Oublie les adresses sans blocage en cours ni échec récent (borne la mémoire). */
    private fun prune(now: Long) {
        entries.entries.removeIf { (_, e) -> e.lockedUntilMs <= now && now - e.firstFailureMs > windowMs }
    }

    companion object {
        const val MINUTE_MS = 60_000L
        private const val MAX_ENTRIES = 10_000
    }
}
