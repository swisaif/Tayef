package fr.swisaif.tayef.server.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ticket #157 : Argon2id exact (vecteur officiel) et format PHC. */
class PasswordHasherTest {

    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `argon2id matches the reference test vector`() {
        // Vecteur Argon2id du dépôt de référence P-H-C/phc-winner-argon2 (kats/argon2id), identique à RFC 9106 §5.3 :
        // mémoire 32 KiB, 3 passes, 4 voies, empreinte de 32 octets.
        val tag = PasswordHasher.argon2id(
            password = ByteArray(32) { 1 },
            salt = ByteArray(16) { 2 },
            params = Argon2Params(memoryKiB = 32, iterations = 3, parallelism = 4),
            length = 32,
            secret = ByteArray(8) { 3 },
            associatedData = ByteArray(12) { 4 },
        )
        assertEquals(hex("0d 64 0d f5 8d 78 76 6c 08 c0 37 a3 4a 8b 53 c9 d0 1e f0 45 2d 75 b6 5e b5 25 20 e9 6b 01 e6 59").toList(), tag.toList())
    }

    @Test
    fun `a stored hash verifies the right password only, and never contains it`() {
        val hasher = PasswordHasher(Argon2Params(64, 1, 1))
        val encoded = hasher.hash("fixture_password_not_real")
        assertTrue(encoded.startsWith("\$argon2id\$v=19\$m=64,t=1,p=1\$"))
        assertFalse(encoded.contains("fixture_password_not_real"))
        assertTrue(hasher.verify("fixture_password_not_real", encoded))
        assertFalse(hasher.verify("fixture_password_not_reaL", encoded))
        assertNotEquals("sel aléatoire : deux empreintes différentes", encoded, hasher.hash("fixture_password_not_real"))
        listOf("", "texte", "\$argon2i\$v=19\$m=64,t=1,p=1\$AAAA\$AAAA", "\$argon2id\$v=19\$m=x,t=1,p=1\$AAAA\$AAAA", "\$argon2id\$v=19\$m=64,t=1,p=1\$!!\$AAAA")
            .forEach { assertFalse(it, hasher.verify("fixture_password_not_real", it)) }
    }

    @Test
    fun `production settings are the OWASP minimum, and their cost is measured`() {
        val hasher = PasswordHasher()
        assertEquals(Argon2Params(19_456, 2, 1), hasher.params)
        val start = System.nanoTime()
        val encoded = hasher.hash("fixture_password_not_real")
        val hashMs = (System.nanoTime() - start) / 1_000_000
        assertTrue(encoded.startsWith("\$argon2id\$v=19\$m=19456,t=2,p=1\$"))
        assertTrue(hasher.verify("fixture_password_not_real", encoded))
        println("Argon2id (m=19456, t=2, p=1) : $hashMs ms pour un calcul")
    }
}
