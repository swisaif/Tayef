package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.domain.Clock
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
 * - Argon2id calculé hors des fils de requête ([hashing]) et au plus [maxConcurrentHashes] à la fois (au-delà : [LoginResult.Busy]).
 * - Session : jeton aléatoire de 32 octets, seule son empreinte SHA-256 est en base ; durée [sessionTtlMs].
 */
class AuthService(
    private val store: AccountStore,
    private val hasher: PasswordHasher,
    private val throttle: LoginThrottle,
    private val clock: Clock,
    private val sessionTtlMs: Long = 30L * 24 * 60 * 60 * 1000,
    maxConcurrentHashes: Int = 2,
    private val hashing: CoroutineDispatcher = Dispatchers.Default,
    private val random: SecureRandom = SecureRandom(),
) {
    private val hashSlots = Semaphore(maxConcurrentHashes)

    /** Empreinte d'un mot de passe aléatoire : vérifiée pour une adresse inconnue, pour que la réponse coûte autant. */
    private val decoy: String by lazy { hasher.hash(Base64.getEncoder().encodeToString(ByteArray(24).also(random::nextBytes))) }

    /** Demande de compte ; `false` si la saisie est invalide. Une adresse déjà connue ne change rien et répond pareil. */
    suspend fun request(email: String, password: String): RequestResult {
        val cleanEmail = email.trim()
        if (!validEmail(cleanEmail) || !validPassword(password)) return RequestResult.INVALID
        val hash = hashOrNull(password) ?: return RequestResult.BUSY
        store.request(cleanEmail, keyOf(cleanEmail), hash, clock.nowMs())
        return RequestResult.ACCEPTED
    }

    suspend fun login(email: String, password: String): LoginResult {
        val key = keyOf(email.trim())
        val wait = throttle.waitMs(key)
        if (wait > 0) return LoginResult.TooManyAttempts(wait)
        val account = store.byEmailKey(key)
        val matches = verifyOrNull(password, account?.passwordHash ?: decoy) ?: return LoginResult.Busy
        if (account == null || !matches) {
            throttle.failure(key)
            return LoginResult.Invalid
        }
        throttle.success(key)
        if (account.status != AccountStatus.ACTIVE) return LoginResult.NotActive(account.status)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(TOKEN_BYTES).also(random::nextBytes))
        val now = clock.nowMs()
        store.createSession(fingerprint(token), account.id, now, now + sessionTtlMs)
        return LoginResult.Success(account, token)
    }

    /** Compte actif de la session [token], ou `null` (inconnue, révoquée, expirée, ou compte plus actif). */
    fun current(token: String?): Account? =
        token?.takeIf { it.length in 1..MAX_TOKEN_LENGTH }?.let { store.sessionAccount(fingerprint(it), clock.nowMs()) }

    fun logout(token: String?) {
        token?.takeIf { it.length in 1..MAX_TOKEN_LENGTH }?.let { store.revokeSession(fingerprint(it), clock.nowMs()) }
    }

    fun accounts(status: AccountStatus?): List<Account> = store.list(status)

    fun account(id: Long): Account? = store.byId(id)

    fun decide(id: Long, status: AccountStatus): Decision = store.decide(id, status, clock.nowMs())

    fun revokeSessions(id: Long): Int? = store.byId(id)?.let { store.revokeAll(it.id, clock.nowMs()) }

    /** Premier administrateur (commande du serveur) ; `null` si l'adresse ou le mot de passe ne conviennent pas. */
    fun bootstrapAdmin(email: String, password: String): Long? {
        val cleanEmail = email.trim()
        if (!validEmail(cleanEmail) || !validPassword(password)) return null
        return store.upsertAdmin(cleanEmail, keyOf(cleanEmail), hasher.hash(password), clock.nowMs())
    }

    private suspend fun hashOrNull(password: String): String? = withHashSlot { hasher.hash(password) }

    private suspend fun verifyOrNull(password: String, encoded: String): Boolean? = withHashSlot { hasher.verify(password, encoded) }

    private suspend fun <T> withHashSlot(block: () -> T): T? {
        if (!hashSlots.tryAcquire()) return null
        try {
            return withContext(hashing) { block() }
        } finally {
            hashSlots.release()
        }
    }

    enum class RequestResult { ACCEPTED, INVALID, BUSY }

    companion object {
        const val MIN_PASSWORD = 10
        const val MAX_PASSWORD = 128
        const val MAX_EMAIL = 254
        private const val TOKEN_BYTES = 32
        private const val MAX_TOKEN_LENGTH = 128
        private val EMAIL = Regex("""^[^@\s]+@[^@\s]+\.[^@\s]+$""")

        fun keyOf(email: String): String = email.trim().lowercase(Locale.ROOT)

        fun validEmail(email: String) = email.length <= MAX_EMAIL && EMAIL.matches(email)

        fun validPassword(password: String) = password.length in MIN_PASSWORD..MAX_PASSWORD

        fun fingerprint(token: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
    }
}
