package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.player.SubtitleFile
import fr.swisaif.tayef.domain.player.SubtitleFormat
import fr.swisaif.tayef.domain.progress.ProgressTarget
import fr.swisaif.tayef.domain.progress.ProgressType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.Charset

/** Ticket #94 : sous-titres ajoutés copiés dans Tayef, un par contenu, en UTF-8 ; fichier refusé si ni SRT ni VTT ou trop gros. */
class ExternalSubtitlesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val store by lazy { ExternalSubtitles(folder.newFolder("subtitles")) }
    private val movie = ProgressTarget("fixture-source", ProgressType.MOVIE, "42", title = "Titre fictif")
    private val other = ProgressTarget("fixture-source", ProgressType.EPISODE, "42")
    private val srt = "1\n00:00:01,000 --> 00:00:02,000\nمرحبا\n"

    @Test
    fun `an imported file is kept per content, in utf-8, under a name without title or identifier`() {
        val saved = store.import(movie, "film.srt", srt.toByteArray(Charset.forName("windows-1256")).inputStream())!!
        assertEquals(SubtitleFormat.SRT, saved.format)
        assertEquals(srt, saved.file.readText(Charsets.UTF_8))
        assertFalse("ni titre ni identifiant dans le nom", saved.file.name.contains("Titre") || saved.file.name.contains("42"))
        assertEquals(saved, store.find(movie))
        assertNull("autre contenu (épisode au même identifiant)", store.find(other))
    }

    @Test
    fun `a new file replaces the previous one, remove and clear delete them`() {
        store.import(movie, "film.srt", srt.byteInputStream())
        val vtt = store.import(movie, "film.vtt", "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nSalut\n".byteInputStream())!!
        assertEquals(SubtitleFormat.VTT, store.find(movie)?.format)
        assertEquals(1, vtt.file.parentFile!!.listFiles()!!.size)

        store.remove(movie)
        assertNull(store.find(movie))

        store.import(movie, "film.srt", srt.byteInputStream())
        store.clear()
        assertNull(store.find(movie))
    }

    @Test
    fun `unknown or oversized files are refused and nothing is kept`() {
        assertNull(store.import(movie, "photo.jpg", "pas des sous-titres".byteInputStream()))
        assertNull(store.import(movie, "vide.srt", ByteArray(0).inputStream()))
        assertNull(store.import(movie, "gros.srt", ByteArray(SubtitleFile.MAX_BYTES + 1) { 'a'.code.toByte() }.inputStream()))
        assertNull(store.find(movie))
        assertTrue(store.import(movie, "film.srt", srt.byteInputStream()) != null)
    }
}
