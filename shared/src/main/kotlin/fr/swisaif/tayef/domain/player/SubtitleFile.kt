package fr.swisaif.tayef.domain.player

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Formats de sous-titres externes acceptés (ticket #94). */
enum class SubtitleFormat(val mimeType: String, val extension: String) {
    SRT("application/x-subrip", "srt"),
    VTT("text/vtt", "vtt"),
}

/**
 * Fichier de sous-titres choisi par l'utilisateur (ticket #94) : SRT ou VTT seulement, au plus [MAX_BYTES]. Le texte est
 * décodé une fois (UTF-8, UTF-16 avec marque, sinon l'encodage Windows de l'arabe ou du français, choisi d'après le
 * contenu) puis enregistré en UTF-8, l'encodage que Media3 lit.
 */
object SubtitleFile {

    const val MAX_BYTES = 2 * 1024 * 1024

    private val SRT_TIMING = Regex("""\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}\s*-->""")

    /** Format d'après le nom du fichier, sinon d'après son contenu ; `null` si ce n'est ni du SRT ni du VTT. */
    fun formatOf(name: String?, text: String): SubtitleFormat? {
        val lower = name?.trim()?.lowercase().orEmpty()
        return when {
            lower.endsWith(".srt") -> SubtitleFormat.SRT
            lower.endsWith(".vtt") -> SubtitleFormat.VTT
            text.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("WEBVTT") -> SubtitleFormat.VTT
            SRT_TIMING.containsMatchIn(text.take(4_096)) -> SubtitleFormat.SRT
            else -> null
        }
    }

    /**
     * Texte du fichier : marque d'ordre des octets respectée, UTF-8 valide gardé ; sinon Windows-1256 si ses octets hauts
     * donnent surtout des lettres arabes (au moins la moitié), Windows-1252 sinon. Les deux encodages placent les lettres
     * accentuées minuscules du français aux mêmes octets : un texte français y donne peu de lettres arabes.
     */
    fun decode(bytes: ByteArray): String {
        if (bytes.startsWith(0xEF, 0xBB, 0xBF)) return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        if (bytes.startsWith(0xFF, 0xFE)) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.startsWith(0xFE, 0xFF)) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        strictUtf8(bytes)?.let { return it }
        val arabic = String(bytes, Charset.forName("windows-1256"))
        val high = bytes.count { (it.toInt() and 0xFF) >= 0x80 }
        val letters = arabic.count { it in '\u0621'..'\u064A' }
        return if (letters * 2 >= high) arabic else String(bytes, Charset.forName("windows-1252"))
    }

    private fun strictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    }

    private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
        size >= prefix.size && prefix.indices.all { (this[it].toInt() and 0xFF) == prefix[it] }
}
