package fr.swisaif.tayef.server.auth

import java.net.InetAddress

/**
 * Adresse IP réelle du client derrière le proxy HTTPS (ticket #162, ADR-151-02).
 *
 * L'en-tête `X-Forwarded-For` s'écrit de gauche à droite, chaque proxy **ajoutant** à droite l'adresse qui lui a parlé :
 * la partie gauche vient du client et se falsifie. On ne le lit donc que si le pair direct est un proxy de confiance, en
 * partant de la **droite**, et l'on rend la première adresse qui n'est pas un proxy de confiance. Pair non fiable, en-tête
 * vide ou adresse illisible → le pair lui-même. Jamais de résolution de nom (DNS) : seules des adresses écrites en chiffres
 * sont acceptées.
 */
fun clientAddress(peer: String, forwardedFor: List<String>, trusted: TrustedProxies): String {
    val peerIp = IpAddress.parse(peer) ?: return peer
    if (!trusted.trusts(peerIp)) return peerIp.text
    val hops = forwardedFor.flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
    for (hop in hops.asReversed()) {
        val ip = IpAddress.parse(hop) ?: return peerIp.text
        if (!trusted.trusts(ip)) return ip.text
    }
    return peerIp.text
}

/**
 * Proxys de confiance : `TAYEF_TRUSTED_PROXIES`, adresses ou plages CIDR séparées par des virgules (ex.
 * `127.0.0.1,::1,172.30.0.0/24`), vide par défaut (aucun). Une valeur illisible empêche le serveur de démarrer.
 */
class TrustedProxies private constructor(private val ranges: List<Pair<ByteArray, Int>>) {

    fun trusts(ip: IpAddress): Boolean = ranges.any { (network, bits) -> network.size == ip.bytes.size && sameBits(network, ip.bytes, bits) }

    override fun toString(): String = "TrustedProxies(${ranges.size})"

    companion object {
        val NONE = TrustedProxies(emptyList())

        fun parse(raw: String?): TrustedProxies {
            if (raw.isNullOrBlank()) return NONE
            val ranges = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { entry ->
                val address = entry.substringBefore('/')
                val ip = IpAddress.parse(address) ?: throw invalid()
                val max = ip.bytes.size * 8
                val bits = if ('/' in entry) entry.substringAfter('/').toIntOrNull()?.takeIf { it in 0..max } ?: throw invalid() else max
                ip.bytes to bits
            }
            return TrustedProxies(ranges)
        }

        private fun invalid() = IllegalStateException("TAYEF_TRUSTED_PROXIES invalide (adresses ou plages CIDR séparées par des virgules)")

        private fun sameBits(a: ByteArray, b: ByteArray, bits: Int): Boolean {
            for (i in 0 until bits) {
                val mask = 0x80 ushr (i % 8)
                if ((a[i / 8].toInt() and mask) != (b[i / 8].toInt() and mask)) return false
            }
            return true
        }
    }
}

/** Adresse IP écrite en chiffres (IPv4, ou IPv6 ; une IPv4 dans une IPv6 `::ffff:a.b.c.d` compte comme IPv4). */
class IpAddress private constructor(val bytes: ByteArray) {

    /** Forme écrite unique : deux écritures de la même adresse donnent le même texte. */
    val text: String = InetAddress.getByAddress(bytes).hostAddress

    /**
     * Clé d'une limite par client : l'adresse IPv4 entière, ou le préfixe /64 d'une IPv6 (une seule connexion en dispose
     * souvent de milliards d'adresses : la limite par adresse IPv6 entière se contournerait).
     */
    val limitKey: String = if (bytes.size == 4) text else bytes.copyOf(8).joinToString(":", postfix = "::/64") { "%02x".format(it) }

    companion object {
        private val V4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

        fun parse(raw: String): IpAddress? {
            val s = raw.trim().removePrefix("[").removeSuffix("]")
            if (s.isEmpty() || s.length > 45) return null
            v4(s)?.let { return IpAddress(it) }
            val v6 = v6(s) ?: return null
            val mapped = v6.copyOfRange(0, 10).all { it == 0.toByte() } && v6[10] == 0xff.toByte() && v6[11] == 0xff.toByte()
            return IpAddress(if (mapped) v6.copyOfRange(12, 16) else v6)
        }

        private fun v4(s: String): ByteArray? {
            val m = V4.matchEntire(s) ?: return null
            return ByteArray(4) { i -> m.groupValues[i + 1].toInt().takeIf { it <= 255 }?.toByte() ?: return null }
        }

        /** IPv6 écrite en chiffres, avec `::` et une IPv4 finale permis ; jamais de nom ni de zone (`%eth0`). */
        private fun v6(s: String): ByteArray? {
            if (':' !in s || s.any { !(it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.') }) return null
            if (s.split("::").size > 2) return null
            val (head, tail) = if ("::" in s) s.substringBefore("::") to s.substringAfter("::") else s to null
            fun groups(part: String): List<String>? = if (part.isEmpty()) emptyList() else part.split(':').takeIf { g -> g.none { it.isEmpty() } }
            val left = groups(head) ?: return null
            val right = tail?.let { groups(it) ?: return null } ?: emptyList()
            val words = ArrayList<Int>()
            val all = left + right
            all.forEachIndexed { index, group ->
                if ('.' in group) {
                    // Une IPv4 finale seulement : jamais avant « :: » (« 1.2.3.4:: » est illisible).
                    if (index != all.lastIndex || (tail != null && right.isEmpty())) return null
                    val v4 = v4(group) ?: return null
                    words += ((v4[0].toInt() and 0xff) shl 8) or (v4[1].toInt() and 0xff)
                    words += ((v4[2].toInt() and 0xff) shl 8) or (v4[3].toInt() and 0xff)
                } else {
                    if (group.length > 4) return null
                    words += group.toInt(16)
                }
            }
            val leftWords = words.size - right.sumOf { if ('.' in it) 2 else 1 }
            val missing = 8 - words.size
            if (tail == null && missing != 0) return null
            if (tail != null && missing < 1) return null
            val full = ArrayList<Int>(8)
            full += words.subList(0, leftWords)
            repeat(missing) { full += 0 }
            full += words.subList(leftWords, words.size)
            return ByteArray(16) { i -> (if (i % 2 == 0) full[i / 2] shr 8 else full[i / 2]).toByte() }
        }
    }
}
