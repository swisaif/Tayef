package fr.swisaif.tayef.server.subscription

import fr.swisaif.tayef.domain.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** État de l'abonnement d'un compte, **sans** aucun identifiant : seul « configuré ou non » quitte le serveur. */
class SubscriptionState(val configured: Boolean, val updatedAtMs: Long?)

/**
 * Abonnement Xtream d'un compte (ticket #160) : un seul par compte, fourni par la personne, jamais partagé. Chiffré avant
 * d'être écrit ; base hors des fils de requête ([io]).
 */
class SubscriptionService(
    private val store: SubscriptionStore,
    private val cipher: CredentialCipher,
    private val clock: Clock,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Enregistre ou remplace ; `false` si la saisie est invalide (rien n'est écrit). */
    suspend fun save(accountId: Long, serverUrl: String, username: String, password: String): Boolean {
        val credentials = XtreamCredentials.parse(serverUrl, username, password) ?: return false
        withContext(io) { store.put(accountId, cipher.seal(accountId, credentials), clock.nowMs()) }
        return true
    }

    suspend fun state(accountId: Long): SubscriptionState = withContext(io) {
        store.get(accountId)?.let { SubscriptionState(true, it.updatedAtMs) } ?: SubscriptionState(false, null)
    }

    suspend fun delete(accountId: Long): Boolean = withContext(io) { store.delete(accountId) }

    /**
     * Identifiants déchiffrés, **pour le serveur seulement** (synchronisation du catalogue et relais, tickets suivants) :
     * jamais renvoyés au navigateur ni journalisés. `null` s'il n'y a pas d'abonnement ; [CredentialException] si la ligne
     * ne se déchiffre pas (mauvaise clé, ligne copiée d'un autre compte, ligne modifiée).
     */
    suspend fun credentials(accountId: Long): XtreamCredentials? = withContext(io) {
        store.get(accountId)?.let { cipher.open(accountId, it.sealed) }
    }
}
