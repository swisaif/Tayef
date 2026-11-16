package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.charset.Charset

/** Ticket #94 : formats acceptés (SRT, VTT) et décodage du texte (UTF-8, UTF-16, Windows arabe ou français). */
class SubtitleFileTest {

    private val srt = "1\n00:00:01,000 --> 00:00:02,500\nBonjour\n"
    private val vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:02.500\nBonjour\n"

    @Test
    fun `the format comes from the name, else from the content`() {
        assertEquals(SubtitleFormat.SRT, SubtitleFile.formatOf("Film.FR.SRT", "n'importe quoi"))
        assertEquals(SubtitleFormat.VTT, SubtitleFile.formatOf("film.vtt", ""))
        assertEquals(SubtitleFormat.VTT, SubtitleFile.formatOf(null, "\uFEFF$vtt"))
        assertEquals(SubtitleFormat.SRT, SubtitleFile.formatOf("document", srt))
        assertNull(SubtitleFile.formatOf("image.jpg", "texte quelconque"))
        assertNull(SubtitleFile.formatOf(null, ""))
    }

    @Test
    fun `byte order marks and valid utf-8 are respected`() {
        assertEquals("é", SubtitleFile.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "é".toByteArray(Charsets.UTF_8)))
        assertEquals("مرحبا", SubtitleFile.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "مرحبا".toByteArray(Charsets.UTF_16LE)))
        assertEquals("مرحبا", SubtitleFile.decode(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "مرحبا".toByteArray(Charsets.UTF_16BE)))
        assertEquals("Été, مرحبا", SubtitleFile.decode("Été, مرحبا".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun `windows files are read as arabic or french from their content`() {
        val arabic = "1\n00:00:01,000 --> 00:00:02,000\nمرحبا بكم في الرحلة الكبيرة\n"
        assertEquals(arabic, SubtitleFile.decode(arabic.toByteArray(Charset.forName("windows-1256"))))
        val french = "1\n00:00:01,000 --> 00:00:02,000\nÇa démarre à l'été, garçon ! Où êtes-vous ? ÉLÈVE\n"
        assertEquals(french, SubtitleFile.decode(french.toByteArray(Charset.forName("windows-1252"))))
    }
}
