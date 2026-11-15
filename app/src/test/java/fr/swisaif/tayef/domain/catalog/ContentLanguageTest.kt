package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Langue d'un contenu (ticket #108) : seulement d'après une étiquette explicite en tête du titre, jamais devinée. */
class ContentLanguageTest {

    @Test
    fun `main languages are recognised from the leading tag`() {
        assertEquals("fr", ContentLanguage.of("FR - Lupin"))
        assertEquals("fr", ContentLanguage.of("[VF] Astérix"))
        assertEquals("fr", ContentLanguage.of("VOSTFR | Shogun"))
        assertEquals("en", ContentLanguage.of("EN - Breaking Bad"))
        assertEquals("en", ContentLanguage.of("|UK| Peaky Blinders"))
        assertEquals("ar", ContentLanguage.of("AR | صقر وكناريا"))
    }

    @Test
    fun `other languages of the same title are recognised`() {
        assertEquals("de", ContentLanguage.of("DE - Avatar"))
        assertEquals("it", ContentLanguage.of("IT - Avatar"))
        assertEquals("es", ContentLanguage.of("ES | Avatar"))
        assertEquals("pt", ContentLanguage.of("[BR] Avatar"))
        assertEquals("tr", ContentLanguage.of("TR - Kuruluş Osman"))
        assertEquals("nl", ContentLanguage.of("NL: Avatar"))
    }

    @Test
    fun `quality and other tags are skipped before the language`() {
        assertEquals("de", ContentLanguage.of("4K | DE | Dune"))
        assertEquals("ar", ContentLanguage.of("AR - 4K - صقر وكناريا"))
        assertEquals("es", ContentLanguage.of("NF - ES - La casa de papel"))
    }

    @Test
    fun `arab country and region codes are never a language`() {
        assertNull(ContentLanguage.of("KH - سايكو"))
        assertNull(ContentLanguage.of("TN - غصرة"))
        assertNull(ContentLanguage.of("EG | الكيف"))
        assertNull(ContentLanguage.of("MA - Zanka Contact"))
    }

    @Test
    fun `titles without a reliable tag stay unknown`() {
        assertNull(ContentLanguage.of("Avatar"))
        assertNull(ContentLanguage.of("It: Chapter Two"))
        assertNull(ContentLanguage.of("IT: Chapter Two"))
        assertNull(ContentLanguage.of("De - Gaulle"))
        assertNull(ContentLanguage.of("ANM-S - Attack on Titan"))
        assertNull(ContentLanguage.of("WALL-E"))
        assertNull(ContentLanguage.of("DE - "))
        assertNull(ContentLanguage.of("No Time to Die"))
        assertNull(ContentLanguage.of(""))
    }

    @Test
    fun `only the first language tag counts`() {
        assertEquals("fr", ContentLanguage.of("FR | DE | Titre"))
    }

    @Test
    fun `main or unknown languages stay visible`() {
        assertTrue(ContentLanguage.isMainOrUnknown(null))
        assertTrue(ContentLanguage.isMainOrUnknown("fr"))
        assertTrue(ContentLanguage.isMainOrUnknown("en"))
        assertTrue(ContentLanguage.isMainOrUnknown("ar"))
        assertFalse(ContentLanguage.isMainOrUnknown("de"))
    }
}
