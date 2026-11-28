package fr.swisaif.tayef.server.auth

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Coûts d'Argon2id : mémoire en KiB, passes, voies. */
data class Argon2Params(val memoryKiB: Int, val iterations: Int, val parallelism: Int) {
    companion object {
        /**
         * Configuration minimale recommandée par l'OWASP (Password Storage Cheat Sheet, consultée le 28/11/2026) :
         * m=19456 (19 MiB), t=2, p=1.
         */
        val OWASP = Argon2Params(memoryKiB = 19_456, iterations = 2, parallelism = 1)
    }
}

/**
 * Mots de passe des comptes Tayef (ticket #157) : Argon2id (Bouncy Castle), sel aléatoire de 16 octets, empreinte de
 * 32 octets, au format PHC `$argon2id$v=19$m=…,t=…,p=…$sel$empreinte` (base 64 sans remplissage). Le mot de passe n'est
 * jamais gardé ni journalisé ; la comparaison est à temps constant.
 */
open class PasswordHasher(
    val params: Argon2Params = Argon2Params.OWASP,
    private val random: SecureRandom = SecureRandom(),
) {

    open fun hash(password: String): String {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val digest = argon2id(password.toByteArray(Charsets.UTF_8), salt, params, HASH_BYTES)
        return "\$argon2id\$v=19\$m=${params.memoryKiB},t=${params.iterations},p=${params.parallelism}" +
            "\$${B64.encodeToString(salt)}\$${B64.encodeToString(digest)}"
    }

    /** Vrai si [password] correspond à [encoded] ; faux pour toute empreinte illisible. */
    open fun verify(password: String, encoded: String): Boolean {
        val parts = encoded.split('$')
        if (parts.size != 6 || parts[1] != "argon2id" || parts[2] != "v=19") return false
        val costs = parts[3].split(',').mapNotNull { kv -> kv.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1].toIntOrNull() } }.toMap()
        val stored = Argon2Params(costs["m"] ?: return false, costs["t"] ?: return false, costs["p"] ?: return false)
        val salt = runCatching { B64D.decode(parts[4]) }.getOrNull() ?: return false
        val expected = runCatching { B64D.decode(parts[5]) }.getOrNull() ?: return false
        if (expected.isEmpty()) return false
        val actual = argon2id(password.toByteArray(Charsets.UTF_8), salt, stored, expected.size)
        return MessageDigest.isEqual(actual, expected)
    }

    companion object {
        const val SALT_BYTES = 16
        const val HASH_BYTES = 32
        private val B64 = Base64.getEncoder().withoutPadding()
        private val B64D = Base64.getDecoder()

        /** Argon2id version 1.3 (RFC 9106), avec clé secrète et données associées facultatives (vecteurs de test). */
        fun argon2id(
            password: ByteArray,
            salt: ByteArray,
            params: Argon2Params,
            length: Int,
            secret: ByteArray? = null,
            associatedData: ByteArray? = null,
        ): ByteArray {
            val builder = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(params.memoryKiB)
                .withIterations(params.iterations)
                .withParallelism(params.parallelism)
                .withSalt(salt)
            secret?.let { builder.withSecret(it) }
            associatedData?.let { builder.withAdditional(it) }
            val generator = Argon2BytesGenerator().apply { init(builder.build()) }
            return ByteArray(length).also { generator.generateBytes(password, it) }
        }
    }
}
