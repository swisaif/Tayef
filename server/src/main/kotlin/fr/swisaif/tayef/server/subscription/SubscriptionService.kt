package fr.swisaif.tayef.server.subscription

import fr.swisaif.tayef.domain.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** État de l'abonnement d'un compte, **sans** aucun identifiant : seul « configuré ou non » et ce que le fournisseur a annoncé. */
class SubscriptionState(
    val configured: Boolean,
    val updatedAtMs: Long? = null,
    val checkedAtMs: Long? = null,
    val expiresAtMs: Long? = null,
    val maxConnections: Int? = null,
)

/** Pourquoi un abonnement n'a pas été enregistré (codes neutres, sans message du fournisseur). */
enum class Rejection(val code: String) {
    INVALID_CREDENTIALS("invalid_credentials"),
    ACCOUNT_INACTIVE("account_inactive"),
    UNREACHABLE("unreachable"),
    BLOCKED_ADDRESS("blocked_address"),
}

sealed interface SaveResult {
    class Saved(val state: SubscriptionState) : SaveResult

    /** Saisie invalide (adresse, utilisateur ou mot de passe) : le fournisseur n'a pas été appelé. */
    data object InvalidInput : SaveResult

    class Rejected(val reason: Rejection) : SaveResult

    /** Trop de vérifications pour ce compte : le serveur n'est pas un outil pour sonder des adresses. */
    data object TooMany : SaveResult

    data object Busy : SaveResult
}

/**
 * Abonnement Xtream d'un compte (tickets #160 et #163) : un seul par compte, fourni par la personne, jamais partagé.
 * Vérifié chez le fournisseur **avant** d'être enregistré (refus → rien n'est écrit, `source_id` inchangé), chiffré avant
 * d'être écrit ; base hors des fils de requête ([io]).
 *
 * `source_id` : équivalent du `sourceId` de la box, conservé si le serveur (casse ignorée) et l'utilisateur sont les mêmes
 * que dans l'abonnement précédent (le mot de passe peut changer), renouvelé sinon.
 */
class SubscriptionService(
    private val store: SubscriptionStore,
    private val cipher: CredentialCipher,
    private val xtream: XtreamClient,
    private val clock: Clock,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val maxChecksPerWindow: Int = 5,
    private val checkWindowMs: Long = 10 * 60 * 1000L,
) {
    private val recentChecks = HashMap<Long, ArrayDeque<Long>>()

    @Volatile
    private var listener: SubscriptionChangeListener? = null

    /** Branche la synchronisation du catalogue (#164) ; appelé une fois au démarrage. */
    fun attach(listener: SubscriptionChangeListener) {
        this.listener = listener
    }

    /** Vérifie chez le fournisseur, puis enregistre ou remplace. */
    suspend fun save(accountId: Long, serverUrl: String, username: String, password: String): SaveResult {
        val credentials = XtreamCredentials.parse(serverUrl, username, password) ?: return SaveResult.InvalidInput
        if (!checkAllowed(accountId)) return SaveResult.TooMany
        val info = when (val check = xtream.check(credentials)) {
            is ProviderCheck.Verified -> check.info
            ProviderCheck.InvalidCredentials -> return SaveResult.Rejected(Rejection.INVALID_CREDENTIALS)
            ProviderCheck.AccountInactive -> return SaveResult.Rejected(Rejection.ACCOUNT_INACTIVE)
            ProviderCheck.Unreachable -> return SaveResult.Rejected(Rejection.UNREACHABLE)
            ProviderCheck.BlockedAddress -> return SaveResult.Rejected(Rejection.BLOCKED_ADDRESS)
            ProviderCheck.Busy -> return SaveResult.Busy
        }
        // La synchronisation en cours du compte s'arrête d'abord : elle tient des verrous sur la ligne de l'abonnement.
        listener?.beforeChange(accountId)
        withContext(io) {
            val sourceId = keptSourceId(accountId, credentials) ?: UUID.randomUUID().toString()
            store.put(accountId, cipher.seal(accountId, credentials), sourceId, info, clock.nowMs())
        }
        listener?.afterSaved(accountId)
        return SaveResult.Saved(state(accountId))
    }

    suspend fun state(accountId: Long): SubscriptionState = withContext(io) {
        store.get(accountId)?.let { SubscriptionState(true, it.updatedAtMs, it.checkedAtMs, it.expiresAtMs, it.maxConnections) }
            ?: SubscriptionState(false)
    }

    suspend fun delete(accountId: Long): Boolean {
        listener?.beforeChange(accountId)
        return withContext(io) { store.delete(accountId) }
    }

    /**
     * Identifiants déchiffrés, **pour le serveur seulement** (synchronisation du catalogue et relais, tickets suivants) :
     * jamais renvoyés au navigateur ni journalisés. `null` s'il n'y a pas d'abonnement ; [CredentialException] si la ligne
     * ne se déchiffre pas (mauvaise clé, ligne copiée d'un autre compte, ligne modifiée).
     */
    suspend fun credentials(accountId: Long): XtreamCredentials? = withContext(io) {
        store.get(accountId)?.let { cipher.open(accountId, it.sealed) }
    }

    /** Identifiants et identifiant de source lus ensemble (une seule ligne) ; `null` sans abonnement. Pour la synchronisation seulement. */
    suspend fun source(accountId: Long): SubscriptionSource? = withContext(io) {
        store.get(accountId)?.let { SubscriptionSource(cipher.open(accountId, it.sealed), it.sourceId) }
    }

    /** Identifiant de la source du compte (UUID), pour ranger le catalogue, la reprise et les favoris ; `null` sans abonnement. */
    suspend fun sourceId(accountId: Long): String? = withContext(io) { store.get(accountId)?.sourceId }

    /** Identifiant de la source actuelle si [next] est le même serveur (casse ignorée) et le même utilisateur. */
    private fun keptSourceId(accountId: Long, next: XtreamCredentials): String? {
        val previous = store.get(accountId) ?: return null
        val old = try {
            cipher.open(accountId, previous.sealed)
        } catch (e: CredentialException) {
            return null // ligne illisible : c'est une nouvelle source
        }
        val same = old.serverUrl.equals(next.serverUrl, ignoreCase = true) && old.username == next.username
        return previous.sourceId.takeIf { same }
    }

    /** Au plus [maxChecksPerWindow] vérifications par compte et par fenêtre (en mémoire). */
    private fun checkAllowed(accountId: Long): Boolean = synchronized(recentChecks) {
        val now = clock.nowMs()
        val times = recentChecks.getOrPut(accountId) { ArrayDeque() }
        while (times.isNotEmpty() && now - times.first() >= checkWindowMs) times.removeFirst()
        if (times.size >= maxChecksPerWindow) return false
        times.addLast(now)
        true
    }
}
