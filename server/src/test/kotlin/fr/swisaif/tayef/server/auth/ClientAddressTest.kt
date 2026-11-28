package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.server.ServerConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

/**
 * Ticket #162 : adresse réelle du client derrière les proxys de confiance. Adresses de documentation seulement
 * (192.0.2.0/24, 198.51.100.0/24, 203.0.113.0/24, 2001:db8::/32).
 */
class ClientAddressTest {

    private val caddy = TrustedProxies.parse("172.30.0.10")

    @Test
    fun `an untrusted peer is the client, whatever header it sends`() {
        assertEquals("198.51.100.7", clientAddress("198.51.100.7", listOf("192.0.2.1"), caddy))
        assertEquals("198.51.100.7", clientAddress("198.51.100.7", listOf("192.0.2.1"), TrustedProxies.NONE))
    }

    @Test
    fun `behind a trusted proxy, the rightmost untrusted address is the client, never the leftmost`() {
        // Le client a écrit « 192.0.2.1 » lui-même ; Caddy a ajouté son adresse réelle à droite.
        assertEquals("198.51.100.7", clientAddress("172.30.0.10", listOf("192.0.2.1, 198.51.100.7"), caddy))
        assertEquals("198.51.100.7", clientAddress("172.30.0.10", listOf("192.0.2.1", "198.51.100.7"), caddy))
    }

    @Test
    fun `a chain of trusted proxies is walked from the right`() {
        val trusted = TrustedProxies.parse("172.30.0.0/24, 10.0.0.5")
        assertEquals("198.51.100.7", clientAddress("172.30.0.10", listOf("192.0.2.1, 198.51.100.7, 10.0.0.5"), trusted))
        assertEquals("172.30.0.99 compte dans la plage", "198.51.100.7", clientAddress("172.30.0.99", listOf("198.51.100.7"), trusted))
    }

    @Test
    fun `no header, an empty header or an unreadable address gives the peer`() {
        assertEquals("172.30.0.10", clientAddress("172.30.0.10", emptyList(), caddy))
        assertEquals("172.30.0.10", clientAddress("172.30.0.10", listOf("  ,  "), caddy))
        assertEquals("172.30.0.10", clientAddress("172.30.0.10", listOf("192.0.2.1, pas-une-adresse"), caddy))
        assertEquals("172.30.0.10", clientAddress("172.30.0.10", listOf("198.51.100.7:5050"), caddy))
    }

    @Test
    fun `names are never resolved`() {
        assertEquals("localhost", clientAddress("localhost", listOf("198.51.100.7"), TrustedProxies.parse("127.0.0.1")))
        assertEquals("172.30.0.10", clientAddress("172.30.0.10", listOf("example.invalid"), caddy))
        assertNull(IpAddress.parse("example.invalid"))
        assertThrows(IllegalStateException::class.java) { TrustedProxies.parse("caddy") }
    }

    @Test
    fun `IPv6 works, an IPv4 inside IPv6 counts as IPv4, and IPv6 clients are limited per 64-bit prefix`() {
        val v6 = TrustedProxies.parse("::1, 2001:db8:ffff::/48")
        assertEquals("2001:db8:0:0:0:0:0:1", clientAddress("::1", listOf("2001:db8::1"), v6))
        assertEquals("2001:db8:1:2:0:0:0:3", clientAddress("2001:db8:ffff::9", listOf("[2001:db8:1:2::3]"), v6))
        assertEquals("203.0.113.7", clientAddress("::ffff:172.30.0.10", listOf("::ffff:203.0.113.7"), caddy))

        assertEquals(IpAddress.parse("2001:db8:1:2::1")!!.limitKey, IpAddress.parse("2001:db8:1:2:ffff:ffff:ffff:ffff")!!.limitKey)
        assertNotEquals(IpAddress.parse("2001:db8:1:2::1")!!.limitKey, IpAddress.parse("2001:db8:1:3::1")!!.limitKey)
        assertEquals("203.0.113.7", IpAddress.parse("203.0.113.7")!!.limitKey)
    }

    @Test
    fun `malformed addresses are refused`() {
        listOf("1.2.3", "1.2.3.4.5", "256.1.1.1", "1.2.3.-4", ":::1", "1::2::3", "12345::1", "1:2:3:4:5:6:7:8:9", "1:2:3:4:5:6:7",
            "fe80::1%eth0", "::1.2.3", "1.2.3.4::", "", " ").forEach { assertNull(it, IpAddress.parse(it)) }
        assertEquals("0:0:0:0:0:0:0:0", IpAddress.parse("::")!!.text)
        assertEquals("1:0:0:0:0:0:0:0", IpAddress.parse("1::")!!.text)
    }

    @Test
    fun `the trusted proxies come from the environment and a wrong value stops the start`() {
        val env = mapOf(
            "TAYEF_DB_URL" to "jdbc:postgresql://localhost/essai", "TAYEF_DB_USER" to "fixture_user", "TAYEF_DB_PASSWORD" to "fixture_password_not_real",
            "TAYEF_PUBLIC_ORIGIN" to "https://example.invalid", "TAYEF_CREDENTIALS_KEY" to Base64.getEncoder().encodeToString(ByteArray(32)),
        )
        val none = ServerConfig.fromEnvironment(env).trustedProxies
        assertEquals("172.30.0.10", clientAddress("172.30.0.10", listOf("198.51.100.7"), none))
        val caddyOnly = ServerConfig.fromEnvironment(env + ("TAYEF_TRUSTED_PROXIES" to "172.30.0.10")).trustedProxies
        assertEquals("198.51.100.7", clientAddress("172.30.0.10", listOf("198.51.100.7"), caddyOnly))
        listOf("abc", "10.0.0.0/33", "::1/129", "300.1.1.1", "10.0.0.1/x").forEach { bad ->
            assertThrows(bad, IllegalStateException::class.java) { ServerConfig.fromEnvironment(env + ("TAYEF_TRUSTED_PROXIES" to bad)) }
        }
    }
}
