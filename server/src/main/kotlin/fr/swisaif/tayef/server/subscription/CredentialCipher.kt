package fr.swisaif.tayef.server.subscription

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Clé de chiffrement des abonnements (ticket #160) : 32 octets lus dans `TAYEF_CREDENTIALS_KEY` (base64), jamais en base
 * ni dans Git. Affichage masqué. L'erreur de lecture ne recopie jamais la valeur : le décodeur de base64 cite le
 * caractère fautif.
 */
class CredentialKey private constructor(internal val bytes: ByteArray) {

    override fun toString(): String = "CredentialKey(<masqué>)"

    companion object {
        const val SIZE = 32

        fun parse(base64: String): CredentialKey {
            val decoded = try {
                java.util.Base64.getDecoder().decode(base64.trim())
            } catch (e: IllegalArgumentException) {
                throw IllegalStateException(INVALID)
            }
            if (decoded.size != SIZE) throw IllegalStateException(INVALID)
            return CredentialKey(decoded)
        }

        const val INVALID = "TAYEF_CREDENTIALS_KEY invalide : 32 octets en base64 (openssl rand -base64 32)"
    }
}

/** Échec de chiffrement ou de déchiffrement : **sans message ni cause** (ils pourraient contenir un fragment du secret). */
class CredentialException : Exception(null, null, false, false)

/** Abonnement chiffré tel qu'en base. */
class SealedCredentials(val keyVersion: Int, val nonce: ByteArray, val ciphertext: ByteArray)

/**
 * Chiffre et déchiffre les identifiants Xtream : AES-256-GCM du JDK, nonce aléatoire de 96 bits **neuf à chaque
 * écriture** (NIST SP 800-38D : au plus 2^32 chiffrements par clé avec un nonce aléatoire, très loin d'un serveur de
 * quelques comptes). Les données associées lient chaque ligne à sa version de clé et à son compte : copier une ligne sur
 * un autre compte la rend illisible.
 *
 * Seul endroit où les identifiants sont déchiffrés (règle du serveur) ; ne jamais journaliser ni renvoyer le résultat.
 */
class CredentialCipher(key: CredentialKey, private val random: SecureRandom = SecureRandom()) {

    private val secret = SecretKeySpec(key.bytes, "AES")

    fun seal(accountId: Long, credentials: XtreamCredentials): SealedCredentials {
        val plain = encode(credentials)
        try {
            val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
            // Un `Cipher` n'est pas utilisable par plusieurs fils : un neuf à chaque opération.
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secret, GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(aad(KEY_VERSION, accountId))
            return SealedCredentials(KEY_VERSION, nonce, cipher.doFinal(plain))
        } catch (e: Exception) {
            throw CredentialException()
        } finally {
            plain.fill(0)
        }
    }

    fun open(accountId: Long, sealed: SealedCredentials): XtreamCredentials {
        if (sealed.keyVersion != KEY_VERSION || sealed.nonce.size != NONCE_BYTES) throw CredentialException()
        var plain: ByteArray? = null
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(TAG_BITS, sealed.nonce))
            cipher.updateAAD(aad(sealed.keyVersion, accountId))
            plain = cipher.doFinal(sealed.ciphertext)
            return decode(plain)
        } catch (e: Exception) {
            throw CredentialException()
        } finally {
            plain?.fill(0)
        }
    }

    /** Format : 1 octet de version, puis trois champs précédés de leur longueur (pas de JSON : ses erreurs citent le texte). */
    private fun encode(credentials: XtreamCredentials): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.writeByte(FORMAT)
            listOf(credentials.serverUrl, credentials.username, credentials.password).forEach { field ->
                val bytes = field.toByteArray(Charsets.UTF_8)
                data.writeInt(bytes.size)
                data.write(bytes)
                bytes.fill(0)
            }
        }
        return out.toByteArray()
    }

    private fun decode(plain: ByteArray): XtreamCredentials {
        val data = DataInputStream(ByteArrayInputStream(plain))
        if (data.readUnsignedByte() != FORMAT) throw CredentialException()
        val fields = List(3) {
            val size = data.readInt()
            if (size !in 0..plain.size) throw CredentialException()
            ByteArray(size).also(data::readFully).let { bytes -> String(bytes, Charsets.UTF_8).also { bytes.fill(0) } }
        }
        if (data.available() != 0) throw CredentialException()
        return XtreamCredentials.restore(fields[0], fields[1], fields[2])
    }

    private fun aad(keyVersion: Int, accountId: Long): ByteArray = "tayef-xtream|v$keyVersion|$accountId".toByteArray(Charsets.UTF_8)

    companion object {
        /** Version de la clé actuelle ; une autre version en base est refusée (la rotation ajoutera un jeu de clés). */
        const val KEY_VERSION = 1
        private const val FORMAT = 1
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
