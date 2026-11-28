package fr.swisaif.tayef.server.subscription

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Ticket #160 : chiffrement des identifiants Xtream (fixtures seulement) et lecture de la clé. */
class CredentialCipherTest {

    private val url = "https://example.invalid:8443/panel"
    private val user = "fixture_user"
    private val pass = "fixture_password_not_real"
    private val keyText = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
    private val otherKeyText = Base64.getEncoder().encodeToString(ByteArray(32) { (it + 100).toByte() })
    private val cipher = CredentialCipher(CredentialKey.parse(keyText))

    private fun credentials() = XtreamCredentials.parse(url, user, pass)!!

    private fun contains(haystack: ByteArray, needle: String): Boolean =
        String(haystack, Charsets.ISO_8859_1).contains(String(needle.toByteArray(), Charsets.ISO_8859_1))

    @Test
    fun `sealing then opening gives the same credentials`() {
        val opened = cipher.open(7, cipher.seal(7, credentials()))
        assertEquals(url, opened.serverUrl)
        assertEquals(user, opened.username)
        assertEquals(pass, opened.password)
    }

    @Test
    fun `non-ASCII credentials survive`() {
        val c = XtreamCredentials.parse("http://example.invalid", "util_é", "mot_de_passe_très_é_ß_日本")!!
        val opened = cipher.open(1, cipher.seal(1, c))
        assertEquals("util_é", opened.username)
        assertEquals("mot_de_passe_très_é_ß_日本", opened.password)
    }

    @Test
    fun `nothing readable is stored and each write has a new nonce`() {
        val first = cipher.seal(7, credentials())
        val second = cipher.seal(7, credentials())
        listOf(url, "example.invalid", user, pass).forEach { clear ->
            assertFalse("$clear en clair", contains(first.ciphertext, clear) || contains(first.nonce, clear))
        }
        assertEquals(12, first.nonce.size)
        assertFalse("nonce réutilisé", first.nonce.contentEquals(second.nonce))
        assertFalse("même texte chiffré deux fois", first.ciphertext.contentEquals(second.ciphertext))
    }

    @Test
    fun `a wrong key, another account, a tampered row or an unknown key version all fail without a message`() {
        val sealed = cipher.seal(7, credentials())
        fun fails(block: () -> Unit) {
            val e = assertThrows(CredentialException::class.java) { block() }
            assertNull(e.message)
            assertNull(e.cause)
        }
        fails { CredentialCipher(CredentialKey.parse(otherKeyText)).open(7, sealed) }
        fails { cipher.open(8, sealed) }
        fails { cipher.open(7, SealedCredentials(sealed.keyVersion, sealed.nonce, sealed.ciphertext.also { it[0] = (it[0] + 1).toByte() }.copyOf())) }
        val good = cipher.seal(7, credentials())
        fails { cipher.open(7, SealedCredentials(good.keyVersion, good.nonce.copyOf().also { it[0] = (it[0] + 1).toByte() }, good.ciphertext)) }
        fails { cipher.open(7, SealedCredentials(good.keyVersion, good.nonce, good.ciphertext.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })) }
        fails { cipher.open(7, SealedCredentials(2, good.nonce, good.ciphertext)) }
        fails { cipher.open(7, SealedCredentials(good.keyVersion, ByteArray(5), good.ciphertext)) }
        fails { cipher.open(7, SealedCredentials(good.keyVersion, good.nonce, ByteArray(3))) }
    }

    @Test
    fun `eight threads can seal and open at the same time`() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val results = (1..800).map { n ->
                pool.submit<Boolean> {
                    val c = XtreamCredentials.parse("http://example.invalid", "fixture_user_$n", pass)!!
                    cipher.open(n.toLong(), cipher.seal(n.toLong(), c)).username == "fixture_user_$n"
                }
            }
            assertTrue(results.all { it.get(30, TimeUnit.SECONDS) })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `secrets are never printed`() {
        assertEquals("XtreamCredentials(<masqué>)", credentials().toString())
        assertEquals("CredentialKey(<masqué>)", CredentialKey.parse(keyText).toString())
        assertFalse(SubscriptionRequest(url, user, pass).toString().let { it.contains(pass) || it.contains(user) || it.contains("example.invalid") })
    }

    @Test
    fun `the key must be 32 bytes of base64, and the error never repeats it`() {
        val tooShort = Base64.getEncoder().encodeToString(ByteArray(16))
        val tooLong = Base64.getEncoder().encodeToString(ByteArray(33))
        val notBase64 = "fixture_key_not_real!!"
        listOf(tooShort, tooLong, notBase64, "", "   ").forEach { bad ->
            val e = assertThrows(bad, IllegalStateException::class.java) { CredentialKey.parse(bad) }
            assertEquals(CredentialKey.INVALID, e.message)
            assertNull(e.cause)
            assertFalse(bad.isNotBlank() && e.message!!.contains(bad))
        }
        assertNotNull(CredentialKey.parse(" $keyText\n"))
    }

    @Test
    fun `server addresses are checked and normalised, and a refused address says nothing`() {
        assertEquals("http://example.invalid:8080", XtreamCredentials.parse("  HTTP://example.invalid:8080/ ", user, pass)!!.serverUrl)
        assertEquals("https://example.invalid/panel", XtreamCredentials.parse("https://example.invalid/panel/", user, pass)!!.serverUrl)
        listOf(
            "", "example.invalid", "ftp://example.invalid", "http://", "http:///x", "file:///etc/passwd",
            "http://fixture_user:fixture_password_not_real@example.invalid", "http://example.invalid?username=fixture_user",
            "http://example.invalid/#x", "http://exa mple.invalid", "http://example.invalid:99999999", "javascript:alert(1)",
            "http://example.invalid/\u0000", "http://example.invalid/" + "a".repeat(XtreamCredentials.MAX_URL),
        ).forEach { bad -> assertNull(bad, XtreamCredentials.parse(bad, user, pass)) }
        assertNull(XtreamCredentials.parse(url, "", pass))
        assertNull(XtreamCredentials.parse(url, user, ""))
        assertNull(XtreamCredentials.parse(url, "a\nb", pass))
        assertNull(XtreamCredentials.parse(url, user, "x".repeat(XtreamCredentials.MAX_FIELD + 1)))
        assertNotEquals(null, XtreamCredentials.parse(url, user, "x".repeat(XtreamCredentials.MAX_FIELD)))
    }
}
