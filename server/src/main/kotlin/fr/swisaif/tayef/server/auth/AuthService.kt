package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.server.subscription.SubscriptionChangeListener
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale

/** Réponse d'une connexion. [token] : à placer dans le cookie, jamais ailleurs. */
sealed interface LoginResult {
    data class Success(val account: Account, val token: String) : LoginResult
    /** Adresse inconnue ou mot de passe faux : même réponse, même travail (pas d'indice sur l'existence du compte). */
    data object Invalid : LoginResult
    /** Mot de passe juste, mais compte pas (ou plus) actif : seulement après un mot de passe juste. */
    data class NotActive(val status: AccountStatus) : LoginResult
    data class TooManyAttempts(val retryAfterMs: Long) : LoginResult
    /** Trop de calculs de mot de passe en cours : réessayer plus tard. */
    data object Busy : LoginResult
}

/**
 * Comptes et sessions de Tayef web (ticket #157), sans dépendance au protocole HTTP.
 *
 * - Mot de passe : 10 à 128 caractères ; e-mail : 254 caractères au plus, forme `x@y.z`, unique sans tenir compte de la
 *   casse.
 * - Argon2id calculé hors des fils de requête ([hashing]), dans deux réserves séparées : connexions
 *   ([maxConcurrentLogins]) et demandes de compte ([maxConcurrentRequests]) ; réserve pleine → « occupé ». Des demandes de
 *   compte en masse ne bloquent donc pas les connexions. Demandes de compte limitées en plus à [maxRequestsPerWindow] par
 *   [requestWindowMs], tous clients confondus.
 * - Base de données : appels hors des fils de requête ([io]).
 * - Session : jeton aléatoire de 32 octets, seule son empreinte SHA-256 est en base ; durée [sessionTtlMs].
 * - Risque accepté (ADR-151-02) : des connexions en masse sur des adresses inconnues peuvent occuper la réserve des
 *   connexions ; la limite par client réel (adresse IP derrière le proxy) est un préalable à l'ouverture au public.
 */
class AuthService(
    private val store: AccountStore,
    private val hasher: PasswordHasher,
    private val throttle: LoginThrottle,
    private val clock: Clock,
    val sessionTtlMs: Long = 30L * 24 * 60 * 60 * 1000,
    maxConcurrentLogins: Int = 2,
    maxConcurrentRequests: Int = 1,
    private val maxRequestsPerWindow: Int = 30,
    private val requestWindowMs: Long = 10 * 60 * 1000L,
    private val hashing: CoroutineDispatcher = Dispatchers.Default,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val random: SecureRandom = SecureRandom(),
) {
    private val loginSlots = Semaphore(maxConcurrentLogins)
    private val requestSlots = Semaphore(maxConcurrentRequests)
    private val recentRequests = ArrayDeque<Long>()

    /** Empreinte d'un mot de passe aléatoire, calculée une fois au démarrage : vérifiée pour une adresse inconnue. */
    private val decoy: String = hasher.hash(Base64.getEncoder().encodeToString(ByteArray(24).also(random::nextBytes)))

    /** Demande de compte ; `false` si la saisie est invalide. Une adresse déjà connue ne change rien et répond pareil. */
    suspend fun request(email: String, password: String): RequestResult {
        val cleanEmail = email.trim()
        if (!validEmail(cleanEmail) || !validPassword(password)) return RequestResult.INVALID
        if (!requestAllowed()) return RequestResult.TOO_MANY
        val hash = withSlot(requestSlots) { hasher.hash(password) } ?: return RequestResult.BUSY
        withContext(io) { store.request(cleanEmail, keyOf(cleanEmail), hash, clock.nowMs()) }
        return RequestResult.ACCEPTED
    }

    suspend fun login(email: String, password: String): LoginResult {
        val key = keyOf(email.trim())
        val wait = throttle.waitMs(key)
        if (wait > 0) return LoginResult.TooManyAttempts(wait)
        // Une adresse qui ne peut pas être gardée (caractère nul : PostgreSQL le refuse, #221) n'est celle d'aucun compte : même chemin
        // qu'une adresse inconnue (empreinte factice, même réponse, même limite), jamais une erreur 500.
        val account = if (storable(key)) withContext(io) { store.byEmailKey(key) } else null
        val matches = withSlot(loginSlots) { hasher.verify(password, account?.passwordHash ?: decoy) } ?: return LoginResult.Busy
        if (account == null || !matches) {
            throttle.failure(key)
            return LoginResult.Invalid
        }
        throttle.success(key)
        if (account.status != AccountStatus.ACTIVE) return LoginResult.NotActive(account.status)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(TOKEN_BYTES).also(random::nextBytes))
        val now = clock.nowMs()
        withContext(io) { store.createSession(fingerprint(token), account.id, now, now + sessionTtlMs) }
        return LoginResult.Success(account, token)
    }

    /** Compte actif de la session [token], ou `null` (inconnue, révoquée, expirée, ou compte plus actif). */
    suspend fun current(token: String?): Account? =
        token?.takeIf { it.length in 1..MAX_TOKEN_LENGTH }?.let { withContext(io) { store.sessionAccount(fingerprint(it), clock.nowMs()) } }

    suspend fun logout(token: String?) {
        token?.takeIf { it.length in 1..MAX_TOKEN_LENGTH }?.let { withContext(io) { store.revokeSession(fingerprint(it), clock.nowMs()) } }
    }

    suspend fun accounts(status: AccountStatus?, after: Long = 0, limit: Int = DEFAULT_PAGE_SIZE): AccountPage =
        withContext(io) { store.list(status, after, limit) }

    suspend fun account(id: Long): Account? = withContext(io) { store.byId(id) }

    suspend fun decide(id: Long, status: AccountStatus): Decision = withContext(io) { store.decide(id, status, clock.nowMs()) }

    /**
     * Supprime le compte [id] et tout ce qui lui est lié (#216). La synchronisation du catalogue en cours du compte ([sync])
     * s'arrête d'abord : elle tient des verrous sur la ligne de l'abonnement, que la suppression attendrait sinon (en gardant
     * verrouillés les administrateurs actifs). Un refus (dernier administrateur) peut donc avoir arrêté une synchronisation :
     * la planification la relance plus tard.
     */
    suspend fun deleteAccount(id: Long, sync: SubscriptionChangeListener?): Decision {
        sync?.beforeChange(id)
        return withContext(io) { store.delete(id) }
    }

    suspend fun revokeSessions(id: Long): Int? = withContext(io) { store.byId(id)?.let { store.revokeAll(it.id, clock.nowMs()) } }

    /** Premier administrateur (commande du serveur) ; `null` si l'adresse ou le mot de passe ne conviennent pas. */
    fun bootstrapAdmin(email: String, password: String): Long? {
        val cleanEmail = email.trim()
        if (!validEmail(cleanEmail) || !validPassword(password)) return null
        return store.upsertAdmin(cleanEmail, keyOf(cleanEmail), hasher.hash(password), clock.nowMs())
    }

    private suspend fun <T> withSlot(slots: Semaphore, block: () -> T): T? {
        if (!slots.tryAcquire()) return null
        try {
            return withContext(hashing) { block() }
        } finally {
            slots.release()
        }
    }

    /** Au plus [maxRequestsPerWindow] demandes de compte par [requestWindowMs], tous clients confondus. */
    @Synchronized
    private fun requestAllowed(): Boolean {
        val now = clock.nowMs()
        while (recentRequests.isNotEmpty() && now - recentRequests.first() >= requestWindowMs) recentRequests.removeFirst()
        if (recentRequests.size >= maxRequestsPerWindow) return false
        recentRequests.addLast(now)
        return true
    }

    enum class RequestResult { ACCEPTED, INVALID, TOO_MANY, BUSY }

    companion object {
        const val MIN_PASSWORD = 10
        const val MAX_PASSWORD = 128
        const val MAX_EMAIL = 254
        private const val TOKEN_BYTES = 32
        private const val MAX_TOKEN_LENGTH = 128
        /** Ni espace, ni caractère de contrôle (le caractère nul compris : PostgreSQL le refuse, #221) dans une adresse. */
        private val EMAIL = Regex("""^[^@\s\p{Cc}]+@[^@\s\p{Cc}]+\.[^@\s\p{Cc}]+$""")

        fun keyOf(email: String): String = email.trim().lowercase(Locale.ROOT)

        fun validEmail(email: String) = email.length <= MAX_EMAIL && EMAIL.matches(email)

        /** Un texte reçu peut-il être écrit en base ? Pas s'il contient le caractère nul. */
        private fun storable(text: String) = '\u0000' !in text

        fun validPassword(password: String) = password.length in MIN_PASSWORD..MAX_PASSWORD

        fun fingerprint(token: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
    }
}
