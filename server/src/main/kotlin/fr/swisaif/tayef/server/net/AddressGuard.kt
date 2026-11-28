package fr.swisaif.tayef.server.net

import java.net.InetAddress

/**
 * Garde d'adresse du serveur (ticket #163, ADR-151-04) : l'adresse du fournisseur IPTV est saisie par l'utilisateur et
 * appelée par le serveur ; sans garde, un utilisateur pourrait faire lire au serveur son réseau interne (SSRF : bouclage,
 * réseaux privés, adresse de métadonnées du fournisseur d'hébergement…).
 *
 * Le test se fait **sur les octets de l'adresse résolue**, jamais sur le texte saisi (`2130706433`, `0x7f.1`,
 * `::ffff:10.0.0.1` désignent des adresses internes sous d'autres écritures). Les méthodes de [InetAddress] ne suffisent
 * pas : `isSiteLocalAddress` ne couvre pas `fc00::/7` ni `100.64.0.0/10`.
 */
object AddressGuard {

    /** Vrai si le serveur ne doit pas se connecter à [address]. [allowLoopback] : **réglage de test seulement**. */
    fun isBlocked(address: InetAddress, allowLoopback: Boolean = false): Boolean {
        if (allowLoopback && address.isLoopbackAddress) return false
        val bytes = address.address
        return when (bytes.size) {
            IPV4 -> blockedV4(bytes)
            IPV6 -> blockedV6(bytes)
            else -> true
        }
    }

    private fun blockedV4(a: ByteArray): Boolean = V4_BLOCKS.any { (base, bits) -> matches(a, 0, base, bits) }

    private fun blockedV6(a: ByteArray): Boolean {
        // ::ffff:a.b.c.d (IPv4 dans IPv6) : on juge l'IPv4 contenue. Java la convertit déjà en `Inet4Address`, mais on ne
        // s'appuie pas sur cette conversion.
        if (matches(a, 0, V4_MAPPED, 96)) return blockedV4(a.copyOfRange(12, 16))
        // 6to4 (2002::/16) : l'IPv4 est dans les octets 2 à 5.
        if (matches(a, 0, SIX_TO_FOUR, 16)) return blockedV4(a.copyOfRange(2, 6))
        return V6_BLOCKS.any { (base, bits) -> matches(a, 0, base, bits) }
    }

    /** Les [bits] premiers bits de [a] (à partir de [offset]) égaux à ceux de [base]. */
    private fun matches(a: ByteArray, offset: Int, base: ByteArray, bits: Int): Boolean {
        var remaining = bits
        var i = 0
        while (remaining > 0) {
            val mask = if (remaining >= 8) 0xFF else (0xFF shl (8 - remaining)) and 0xFF
            if ((a[offset + i].toInt() and mask) != (base[i].toInt() and mask)) return false
            remaining -= 8
            i++
        }
        return true
    }

    private const val IPV4 = 4
    private const val IPV6 = 16

    private fun v4(vararg parts: Int) = ByteArray(IPV4) { parts[it].toByte() }

    private fun v6(vararg parts: Int) = ByteArray(IPV6) { parts.getOrElse(it) { 0 }.toByte() }

    private val V4_MAPPED = v6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF)
    private val SIX_TO_FOUR = v6(0x20, 0x02)

    /** IPv4 refusées : (réseau, longueur du préfixe). */
    private val V4_BLOCKS = listOf(
        v4(0, 0, 0, 0) to 8, // « ce réseau », dont 0.0.0.0
        v4(10, 0, 0, 0) to 8, // privé
        v4(100, 64, 0, 0) to 10, // partage d'adresses des opérateurs (CGNAT)
        v4(127, 0, 0, 0) to 8, // bouclage
        v4(169, 254, 0, 0) to 16, // lien local, dont les métadonnées des hébergeurs (169.254.169.254)
        v4(172, 16, 0, 0) to 12, // privé
        v4(192, 0, 0, 0) to 24, // protocoles IETF
        v4(192, 0, 2, 0) to 24, // documentation
        v4(192, 88, 99, 0) to 24, // relais 6to4 (obsolète)
        v4(192, 168, 0, 0) to 16, // privé
        v4(198, 18, 0, 0) to 15, // mesures de performance
        v4(198, 51, 100, 0) to 24, // documentation
        v4(203, 0, 113, 0) to 24, // documentation
        v4(224, 0, 0, 0) to 4, // multicast
        v4(240, 0, 0, 0) to 4, // réservé, dont 255.255.255.255
    )

    /** IPv6 refusées : (réseau, longueur du préfixe). */
    private val V6_BLOCKS = listOf(
        v6() to 96, // ::, ::1 et les adresses « IPv4-compatibles » (obsolètes) ; ::ffff:0:0/96 est jugée plus haut
        v6(0x00, 0x64, 0xFF, 0x9B) to 96, // NAT64
        v6(0x00, 0x64, 0xFF, 0x9B, 0, 1) to 48, // NAT64 local
        v6(0x01, 0x00) to 64, // discard-only
        v6(0x20, 0x01) to 23, // protocoles IETF, dont Teredo (2001::/32)
        v6(0x20, 0x01, 0x0D, 0xB8) to 32, // documentation
        v6(0xFC) to 7, // locales uniques (fc00::/7)
        v6(0xFE, 0x80) to 10, // lien local
        v6(0xFE, 0xC0) to 10, // site local (obsolète)
        v6(0xFF) to 8, // multicast
    )
}
