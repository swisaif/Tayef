package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Compléments de fiche (ticket #89) : bande-annonce et badges seulement d'après les champs du serveur, jamais devinés. */
class DetailExtrasTest {

    @Test
    fun `the trailer id comes from a bare id or a YouTube link, nothing else`() {
        assertEquals("abcDEF12_-x", DetailExtras.trailerId("abcDEF12_-x"))
        assertEquals("abcDEF12_-x", DetailExtras.trailerId("https://www.youtube.com/watch?v=abcDEF12_-x"))
        assertEquals("abcDEF12_-x", DetailExtras.trailerId("https://www.youtube.com/watch?feature=x&v=abcDEF12_-x"))
        assertEquals("abcDEF12_-x", DetailExtras.trailerId("https://youtu.be/abcDEF12_-x"))
        assertEquals("abcDEF12_-x", DetailExtras.trailerId(" https://www.youtube.com/embed/abcDEF12_-x "))
        assertNull(DetailExtras.trailerId(""))
        assertNull(DetailExtras.trailerId(null))
        assertNull(DetailExtras.trailerId("trop court"))
        assertNull(DetailExtras.trailerId("https://example.invalid/video/abcDEF12_-x"))
    }

    @Test
    fun `badges come from the video and audio information only`() {
        assertEquals(listOf("4K", "HDR", "5.1"), DetailExtras.techBadges(
            mapOf("width" to "3840", "height" to "2160", "color_transfer" to "smpte2084"), mapOf("channels" to "6"),
        ))
        assertEquals(listOf("1080p", "7.1"), DetailExtras.techBadges(mapOf("width" to "1920", "height" to "800"), mapOf("channel_layout" to "7.1")))
        assertEquals(listOf("720p"), DetailExtras.techBadges(mapOf("width" to "1280", "height" to "720"), mapOf("channels" to "2")))
        assertEquals("HLG compte comme HDR", listOf("HDR"), DetailExtras.techBadges(mapOf("color_transfer" to "arib-std-b67"), emptyMap()))
        assertEquals("rien de lisible : aucun badge", emptyList<String>(), DetailExtras.techBadges(mapOf("width" to "abc"), emptyMap()))
    }

    @Test
    fun `the episode run time is a positive number of minutes`() {
        assertEquals(45, DetailExtras.episodeMinutes("45"))
        assertNull(DetailExtras.episodeMinutes("0"))
        assertNull(DetailExtras.episodeMinutes("environ 40"))
        assertNull(DetailExtras.episodeMinutes(null))
    }
}
