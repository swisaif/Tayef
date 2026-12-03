package fr.swisaif.tayef.server.device

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.LoginThrottle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.Base64

/** Un code de connexion créé pour une box. [deviceCode] et [userCode] sont des secrets de courte durée : jamais journalisés. */
class DeviceCode(val deviceCode: String, val userCode: String, val expiresInSeconds: Int, val intervalSeconds: Int) {
    override fun toString(): String = "DeviceCode(<masqué>)"
}

sealed interface CodeResult {
    class Created(val code: DeviceCode) : CodeResult
    /** Trop de codes demandés (tous clients confondus, en attendant la limite par client réel, #162) ou trop de codes en attente. */
    data object TooMany : CodeResult
}

sealed interface ApproveResult {
    class Approved(val deviceName: String) : ApproveResult
    /** Le code n'a pas la forme d'un code affiché (8 caractères de l'alphabet) : aucun essai compté. */
    data object Malformed : ApproveResult
    /** Code inconnu, expiré, déjà validé ou consommé (non distingués) : l'essai compte. */
    data object NotFound : ApproveResult
    data class TooManyAttempts(val retryAfterMs: Long) : ApproveResult
}

sealed interface TokenResult {
    /** Le jeton de la box, rendu **une seule fois** ; à placer dans `Authorization: Bearer`. */
    class Granted(val token: String) : TokenResult {
        override fun toString(): String = "Granted(<masqué>)"
    }
    data object Pending : TokenResult
    data object SlowDown : TokenResult
    data object Expired : TokenResult
    data object Denied : TokenResult
}

sealed interface DeviceAuth {
    class Valid(val session: DeviceSession) : DeviceAuth
    data object Invalid : DeviceAuth
    data object TooMany : DeviceAuth
}

sealed interface DeviceUnlinkResult {
    data object Revoked : DeviceUnlinkResult
    data object Invalid : DeviceUnlinkResult
    data object TooMany : DeviceUnlinkResult
}

/**
 * Connexion de la box par code affiché (ticket #171, ADR-171-01), sans dépendance au protocole HTTP.
 *
 * - **Code appareil** : 32 octets aléatoires (la box le garde, ne l'affiche jamais) ; **code affiché** : [USER_CODE_LENGTH]
 *   caractères faciles à lire (sans 0, O, 1, I). Valables [codeTtlMs] (10 min), une seule fois. Seules leurs empreintes
 *   SHA-256 sont en base.
 * - **Limites** (en attendant la limite par client réel, #162) : [maxCodesPerWindow] codes par [codeWindowMs] et [maxPending]
 *   codes en attente, tous clients confondus ; validation du code : essais comptés par compte ([approvals], blocage après
 *   quelques échecs) ; sondage : un par [intervalSeconds] et par code (`slow_down`) ; jeton : [maxBearerCallsPerMinute]
 *   appels par minute et par jeton.
 * - **Jeton de box** : 32 octets aléatoires, rendu une seule fois ; refusé dès que le compte n'est plus actif ou que la box
 *   est révoquée.
 * - Base de données : appels hors des fils de requête ([io]).
 */
class DeviceService(
    private val store: DeviceStore,
    private val clock: Clock,
    private val approvals: LoginThrottle,
    private val codeTtlMs: Long = 10 * 60_000L,
    val intervalSeconds: Int = 5,
    maxCodesPerWindow: Int = 60,
    codeWindowMs: Long = 10 * 60_000L,
    private val maxPending: Int = 1_000,
    maxBearerCallsPerMinute: Int = 120,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val random: SecureRandom = SecureRandom(),
) {
    private val codeLimiter = CallLimiter(clock, maxCodesPerWindow, codeWindowMs)
    private val bearerLimiter = CallLimiter(clock, maxBearerCallsPerMinute, 60_000L)

    val expiresInSeconds: Int get() = (codeTtlMs / 1000).toInt()

    suspend fun createCode(name: String?): CodeResult {
        if (!codeLimiter.allow(GLOBAL_KEY)) return CodeResult.TooMany
        val now = clock.nowMs()
        val clean = cleanName(name)
        return withContext(io) {
            store.purgeExpired(now - PURGE_AFTER_MS)
            if (store.pendingCount(now) >= maxPending) return@withContext CodeResult.TooMany
            repeat(COLLISION_RETRIES) {
                val deviceCode = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(CODE_BYTES).also(random::nextBytes))
                val userCode = newUserCode()
                if (store.createCode(fingerprint(deviceCode), fingerprint(userCode), clean, now, now + codeTtlMs)) {
                    return@withContext CodeResult.Created(DeviceCode(deviceCode, userCode, expiresInSeconds, intervalSeconds))
                }
            }
            CodeResult.TooMany
        }
    }

    /** Validation du code affiché par le compte [accountId] (session web). Essais limités par compte. */
    suspend fun approve(accountId: Long, rawUserCode: String): ApproveResult {
        val userCode = normalizeUserCode(rawUserCode) ?: return ApproveResult.Malformed
        val key = "approve:$accountId"
        val wait = approvals.waitMs(key)
        if (wait > 0) return ApproveResult.TooManyAttempts(wait)
        val name = withContext(io) { store.approve(fingerprint(userCode), accountId, clock.nowMs()) }
        if (name == null) {
            approvals.failure(key)
            return ApproveResult.NotFound
        }
        approvals.success(key)
        return ApproveResult.Approved(name)
    }

    /** Sondage de la box avec son code appareil. */
    suspend fun poll(rawDeviceCode: String): TokenResult {
        val deviceCode = rawDeviceCode.takeIf { it.length in 1..MAX_CODE_LENGTH } ?: return TokenResult.Expired
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(TOKEN_BYTES).also(random::nextBytes))
        val outcome = withContext(io) {
            store.poll(fingerprint(deviceCode), fingerprint(token), clock.nowMs(), intervalSeconds * 1000L)
        }
        return when (outcome) {
            PollOutcome.Granted -> TokenResult.Granted(token)
            PollOutcome.Pending -> TokenResult.Pending
            PollOutcome.SlowDown -> TokenResult.SlowDown
            PollOutcome.Expired -> TokenResult.Expired
            PollOutcome.Denied -> TokenResult.Denied
        }
    }

    /** Box d'un jeton `Bearer` : valide (non révoquée, compte actif), inconnue, ou trop d'appels. */
    suspend fun authenticate(token: String?): DeviceAuth {
        val clean = token?.takeIf { it.length in 1..MAX_CODE_LENGTH } ?: return DeviceAuth.Invalid
        val hash = fingerprint(clean)
        if (!bearerLimiter.allow(hash.toHex())) return DeviceAuth.TooMany
        val session = withContext(io) { store.session(hash, clock.nowMs()) } ?: return DeviceAuth.Invalid
        return DeviceAuth.Valid(session)
    }

    /** Révoque le jeton appelant lui-même : une box peut ainsi délier son propre appareil sans session navigateur. */
    suspend fun unlink(token: String?): DeviceUnlinkResult = when (val auth = authenticate(token)) {
        is DeviceAuth.Valid -> {
            val revoked = withContext(io) { store.revoke(auth.session.accountId, auth.session.deviceId, clock.nowMs()) }
            if (revoked) DeviceUnlinkResult.Revoked else DeviceUnlinkResult.Invalid
        }
        DeviceAuth.Invalid -> DeviceUnlinkResult.Invalid
        DeviceAuth.TooMany -> DeviceUnlinkResult.TooMany
    }

    suspend fun devices(accountId: Long): List<DeviceRow> = withContext(io) { store.devices(accountId) }

    suspend fun revoke(accountId: Long, deviceId: Long): Boolean = withContext(io) { store.revoke(accountId, deviceId, clock.nowMs()) }

    private fun newUserCode(): String = buildString(USER_CODE_LENGTH) { repeat(USER_CODE_LENGTH) { append(USER_CODE_ALPHABET[random.nextInt(USER_CODE_ALPHABET.length)]) } }

    companion object {
        /** Sans 0, O, 1 et I (confondus à l'écran) : 24 lettres et 8 chiffres, soit 32 symboles. */
        const val USER_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        const val USER_CODE_LENGTH = 8
        const val MAX_NAME_LENGTH = 60
        private const val DEFAULT_NAME = "Appareil"
        private const val CODE_BYTES = 32
        private const val TOKEN_BYTES = 32
        private const val MAX_CODE_LENGTH = 128
        private const val COLLISION_RETRIES = 5
        private const val PURGE_AFTER_MS = 60 * 60_000L
        private const val GLOBAL_KEY = "codes"

        fun fingerprint(secret: String): ByteArray = AuthService.fingerprint(secret)

        /** Forme canonique d'un code saisi (majuscules, sans espaces ni tirets), ou `null` s'il n'a pas la forme d'un code affiché. */
        fun normalizeUserCode(raw: String): String? {
            if (raw.length > 32) return null
            val code = raw.filterNot { it == '-' || it.isWhitespace() }.uppercase()
            return code.takeIf { it.length == USER_CODE_LENGTH && it.all { c -> c in USER_CODE_ALPHABET } }
        }

        /** Nom d'appareil affichable : sans caractères de contrôle, [MAX_NAME_LENGTH] au plus, « Appareil » s'il est vide. */
        fun cleanName(raw: String?): String =
            raw.orEmpty().filterNot { it.isISOControl() }.trim().take(MAX_NAME_LENGTH).trim().ifEmpty { DEFAULT_NAME }

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
