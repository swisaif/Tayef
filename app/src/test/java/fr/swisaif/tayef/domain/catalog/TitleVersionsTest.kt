package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Versions d'une même œuvre (ticket #109) : regroupées seulement avec une étiquette de langue explicite, jamais devinées. */
class TitleVersionsTest {

    @Test
    fun `language versions of the same title share a key`() {
        val key = TitleVersions.keyOf("FR - Avatar")
        assertEquals("avatar", key)
        assertEquals(key, TitleVersions.keyOf("EN | Avatar"))
        assertEquals(key, TitleVersions.keyOf("[DE] Avatar"))
        assertEquals("qualité retirée", key, TitleVersions.keyOf("AR - 4K - Avatar"))
        assertEquals(key, TitleVersions.keyOf("IT - Avatar HD"))
    }

    @Test
    fun `titles without a language tag are never grouped`() {
        assertNull(TitleVersions.keyOf("Avatar"))
        assertNull(TitleVersions.keyOf("4K - Avatar"))
        assertNull("code de pays : pas une langue", TitleVersions.keyOf("KH - Saiko"))
        assertNull(TitleVersions.keyOf("FR - HD"))
    }

    @Test
    fun `different years or titles stay apart`() {
        assertNotEquals(TitleVersions.keyOf("FR - Dune (1984)"), TitleVersions.keyOf("EN - Dune (2021)"))
        assertNotEquals(TitleVersions.keyOf("FR - Avatar"), TitleVersions.keyOf("FR - Avatar 2"))
    }

    @Test
    fun `main languages rank first and labels show language then quality`() {
        assertEquals(0, TitleVersions.rank("AR - Avatar"))
        assertEquals(0, TitleVersions.rank("EN - Avatar"))
        assertEquals(1, TitleVersions.rank("DE - Avatar"))
        assertEquals("FR", TitleVersions.label("FR - Avatar"))
        assertEquals("AR · 4K", TitleVersions.label("AR - 4K - Avatar"))
        assertNull(TitleVersions.label("Avatar"))
    }

    @Test
    fun `leading tags are removed only when reliable`() {
        assertEquals("Avatar", ContentLanguage.withoutLeadingTags("FR - 4K - Avatar"))
        assertEquals("It: Chapter Two", ContentLanguage.withoutLeadingTags("It: Chapter Two"))
        assertEquals("FR -", ContentLanguage.withoutLeadingTags("FR -"))
    }
}
