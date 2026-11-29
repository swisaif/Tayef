package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.domain.Clock
import io.ktor.server.application.ApplicationCall

/**
 * Nombre d'événements par clé dans une fenêtre fixe, en mémoire et de taille bornée (ticket #162). Au-delà de [max]
 * événements dans la fenêtre, [waitMs] rend le temps qui reste avant la fin de la fenêtre.
 */
class RateWindow(
    private val clock: Clock,
    private val max: Int,
    private val windowMs: Long,
    private val maxKeys: Int = 50_000,
) {
    private class Entry(var count: Int, var startMs: Long)

    // Ordre d'accès : quand la table est pleine, la clé la plus ancienne est oubliée (mémoire bornée).
    private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > maxKeys
    }

    @Synchronized
    fun waitMs(key: String): Long {
        val entry = entries[key] ?: return 0
        val now = clock.nowMs()
        if (now - entry.startMs >= windowMs || entry.count < max) return 0
        return entry.startMs + windowMs - now
    }

    @Synchronized
    fun hit(key: String) {
        val now = clock.nowMs()
        val entry = entries[key]
        if (entry == null || now - entry.startMs >= windowMs) entries[key] = Entry(1, now) else entry.count++
    }

    @Synchronized
    fun size(): Int = entries.size
}

/**
 * Limites par client réel, en plus des limites par adresse e-mail et du plafond global (ticket #162, ADR-151-02) :
 * - connexion : au plus [loginFailures] échecs par client en 15 minutes ;
 * - demandes de compte : au plus [accountRequests] par client et par heure.
 *
 * Le client est l'adresse IP réelle derrière les proxys de confiance ([clientAddress]) ; une IPv6 compte par préfixe /64.
 * L'adresse n'est **jamais** journalisée ni renvoyée : seule la décision (429) se voit.
 */
class ClientGuard(
    private val trusted: TrustedProxies,
    clock: Clock,
    loginFailures: Int = 20,
    accountRequests: Int = 5,
    /** Adresse du pair direct de la connexion (remplaçable dans les essais, où il n'y a pas de vraie connexion). */
    private val peerOf: (ApplicationCall) -> String = { it.request.local.remoteAddress },
) {
    val logins = RateWindow(clock, loginFailures, 15 * 60 * 1000L)
    val requests = RateWindow(clock, accountRequests, 60 * 60 * 1000L)

    /** Clé du client de [call] pour les limites. */
    fun clientKey(call: ApplicationCall): String {
        val address = clientAddress(peerOf(call), call.request.headers.getAll("X-Forwarded-For").orEmpty(), trusted)
        return IpAddress.parse(address)?.limitKey ?: address
    }
}
