package fr.swisaif.tayef.domain.parental

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Code PIN local (ticket #86) : exactement [LENGTH] chiffres. */
object PinRules {
    const val LENGTH = 4

    fun isValid(pin: String): Boolean = pin.length == LENGTH && pin.all { it in '0'..'9' }
}

/** Empreinte stockée d'un code : sel aléatoire, empreinte PBKDF2 et nombre d'itérations, en hexadécimal. Jamais le code. */
data class PinHash(val salt: String, val hash: String, val iterations: Int)

/**
 * Empreinte du code PIN (ticket #86) : PBKDF2 avec HMAC-SHA1 (disponible dès Android 7, minSdk 24 ; la variante SHA-256
 * n'existe qu'à partir d'Android 8), sel aléatoire de 16 octets ([SecureRandom]), comparaison à temps constant
 * ([MessageDigest.isEqual]). Le code lui-même n'est jamais stocké ni journalisé. Calcul de quelques dizaines de
 * millisecondes : à faire hors du fil principal.
 */
object PinHasher {

    const val ITERATIONS = 20_000
    private const val ALGORITHM = "PBKDF2WithHmacSHA1"
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256

    fun create(pin: String, random: SecureRandom = SecureRandom()): PinHash {
        require(PinRules.isValid(pin)) { "Code invalide" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        return PinHash(salt.toHex(), derive(pin, salt, ITERATIONS).toHex(), ITERATIONS)
    }

    fun matches(pin: String, stored: PinHash): Boolean {
        if (!PinRules.isValid(pin) || stored.iterations <= 0) return false
        val salt = stored.salt.fromHex() ?: return false
        val expected = stored.hash.fromHex() ?: return false
        return MessageDigest.isEqual(derive(pin, salt, stored.iterations), expected)
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.fromHex(): ByteArray? {
        if (length % 2 != 0) return null
        return ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: return null }
    }
}

/**
 * Essais du code (ticket #86) : [FREE_TRIES] erreurs sans attente, puis une attente qui double à chaque erreur
 * ([FIRST_DELAY_MS], plafonnée à [MAX_DELAY_MS]). Persisté : un redémarrage ne remet pas le compteur à zéro.
 */
data class PinAttempts(val failures: Int = 0, val blockedUntilMs: Long = 0L) {

    fun remainingMs(nowMs: Long): Long = (blockedUntilMs - nowMs).coerceAtLeast(0L)

    fun afterFailure(nowMs: Long): PinAttempts {
        val next = failures + 1
        val delay = delayFor(next)
        return PinAttempts(next, if (delay > 0) nowMs + delay else 0L)
    }

    companion object {
        const val FREE_TRIES = 3
        const val FIRST_DELAY_MS = 30_000L
        const val MAX_DELAY_MS = 15 * 60_000L

        /** Attente imposée après la [failures]-ième erreur consécutive. */
        fun delayFor(failures: Int): Long {
            if (failures < FREE_TRIES) return 0L
            val doublings = (failures - FREE_TRIES).coerceAtMost(10)
            return (FIRST_DELAY_MS shl doublings).coerceAtMost(MAX_DELAY_MS)
        }
    }
}

/** Fin de session du contrôle parental (ticket #86). */
object ParentalSession {

    /**
     * Au retour au premier plan, l'écran affiché peut être un contenu verrouillé ouvert pendant la session (lecteur, fiche,
     * liste de chaînes construite déverrouillée) : retour forcé à l'Accueil si la session **était** déverrouillée et que la
     * source a des catégories verrouillées. Sinon rien ne change (aucun retour imposé sans raison).
     */
    fun mustReturnHome(wasUnlocked: Boolean, sourceHasLocks: Boolean): Boolean = wasUnlocked && sourceHasLocks
}
