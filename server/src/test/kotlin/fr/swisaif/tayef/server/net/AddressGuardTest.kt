package fr.swisaif.tayef.server.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** Ticket #163 : la garde juge les octets de l'adresse résolue. */
class AddressGuardTest {

    private fun blocked(text: String, allowLoopback: Boolean = false) = AddressGuard.isBlocked(InetAddress.getByName(text), allowLoopback)

    @Test
    fun `internal IPv4 ranges are blocked`() {
        listOf(
            "0.0.0.0", "0.1.2.3", "10.0.0.1", "10.255.255.255", "100.64.0.1", "100.127.255.255", "127.0.0.1", "127.255.0.1",
            "169.254.169.254", "172.16.0.1", "172.31.255.255", "192.0.0.1", "192.0.2.1", "192.168.0.1", "198.18.0.1", "198.19.255.255",
            "198.51.100.1", "203.0.113.1", "224.0.0.1", "239.255.255.255", "240.0.0.1", "255.255.255.255",
        ).forEach { assertTrue("$it devrait être refusée", blocked(it)) }
    }

    @Test
    fun `public IPv4 next to the blocked ranges is allowed`() {
        listOf(
            "1.1.1.1", "8.8.8.8", "9.255.255.255", "11.0.0.1", "100.63.255.255", "100.128.0.1", "126.255.255.255", "128.0.0.1",
            "169.253.0.1", "169.255.0.1", "172.15.255.255", "172.32.0.1", "192.167.255.255", "192.169.0.1", "198.17.255.255", "198.20.0.1",
            "223.255.255.255", "93.184.216.34",
        ).forEach { assertFalse("$it devrait être permise", blocked(it)) }
    }

    @Test
    fun `internal IPv6 ranges, and IPv4 hidden in IPv6, are blocked`() {
        listOf(
            "::", "::1", "::ffff:10.0.0.1", "::ffff:127.0.0.1", "::ffff:169.254.169.254", "::10.0.0.1", "fc00::1", "fd12:3456::1",
            "fe80::1", "febf::1", "fec0::1", "ff02::1", "64:ff9b::7f00:1", "64:ff9b:1::1", "100::1", "2001::1", "2001:1ff::1",
            "2001:db8::1", "2002:7f00:1::1", "2002:0a00:0001::1", "2002:a9fe:a9fe::1",
        ).forEach { assertTrue("$it devrait être refusée", blocked(it)) }
    }

    @Test
    fun `IPv4 hidden in a raw IPv6 address is judged as IPv4, whatever Java does with its own conversion`() {
        // `InetAddress.getByName("::ffff:10.0.0.1")` rend déjà une IPv4 ; ici l'adresse brute de 16 octets, sans conversion.
        fun mapped(a: Int, b: Int, c: Int, d: Int) =
            java.net.Inet6Address.getByAddress(null, ByteArray(16).also { it[10] = -1; it[11] = -1; it[12] = a.toByte(); it[13] = b.toByte(); it[14] = c.toByte(); it[15] = d.toByte() }, -1)
        assertTrue(mapped(10, 0, 0, 1) is java.net.Inet6Address)
        assertTrue(AddressGuard.isBlocked(mapped(10, 0, 0, 1)))
        assertTrue(AddressGuard.isBlocked(mapped(169, 254, 169, 254)))
        assertTrue(AddressGuard.isBlocked(mapped(127, 0, 0, 1)))
        assertFalse(AddressGuard.isBlocked(mapped(8, 8, 8, 8)))
    }

    @Test
    fun `public IPv6 is allowed`() {
        listOf("2606:4700:4700::1111", "2a00:1450:4007:80f::200e", "2002:0808:0808::1", "::ffff:8.8.8.8", "2001:200::1").forEach {
            assertFalse("$it devrait être permise", blocked(it))
        }
    }

    @Test
    fun `loopback is allowed only by the explicit test switch, and nothing else is`() {
        assertTrue(blocked("127.0.0.1"))
        assertFalse(blocked("127.0.0.1", allowLoopback = true))
        assertFalse(blocked("::1", allowLoopback = true))
        assertTrue(blocked("10.0.0.1", allowLoopback = true))
        assertTrue(blocked("169.254.169.254", allowLoopback = true))
        assertTrue(blocked("::ffff:10.0.0.1", allowLoopback = true))
    }

    @Test
    fun `the defaults refuse loopback`() {
        assertTrue(AddressGuard.isBlocked(InetAddress.getLoopbackAddress()))
    }
}
