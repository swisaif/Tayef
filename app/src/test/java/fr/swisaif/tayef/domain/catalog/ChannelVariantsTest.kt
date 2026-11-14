package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Variantes d'une chaîne : regroupement uniquement fiable (noms fictifs). */
class ChannelVariantsTest {

    @Test
    fun `quality qualifiers are removed, other words are kept`() {
        assertEquals("bein sports 1", ChannelVariants.keyOf("beIN Sports 1 HD"))
        assertEquals("bein sports 1", ChannelVariants.keyOf("beIN SPORTS 1"))
        assertEquals("bein sports 1", ChannelVariants.keyOf("[FHD] beIN Sports 1 (50fps)"))
        assertEquals("tf1", ChannelVariants.keyOf("TF1 4K"))
        assertEquals("canal sport 360", ChannelVariants.keyOf("Canal+ Sport 360 UHD"))
    }

    @Test
    fun `different channels with close names never share a key`() {
        assertNotEquals(ChannelVariants.keyOf("beIN Sports 1"), ChannelVariants.keyOf("beIN Sports 2"))
        assertNotEquals(ChannelVariants.keyOf("TF1"), ChannelVariants.keyOf("TF1 Séries Films"))
        assertNotEquals(ChannelVariants.keyOf("Arryadia"), ChannelVariants.keyOf("Arryadia 2"))
        assertNotEquals(ChannelVariants.keyOf("Nessma"), ChannelVariants.keyOf("Nessma Plus"))
        assertNotEquals(ChannelVariants.keyOf("M6"), ChannelVariants.keyOf("W9"))
    }

    @Test
    fun `arabic names group the same way and diacritics are ignored`() {
        assertEquals(ChannelVariants.keyOf("قناة الوطنية HD"), ChannelVariants.keyOf("قناة الوطنيّة"))
        assertNotEquals(ChannelVariants.keyOf("الوطنية 1"), ChannelVariants.keyOf("الوطنية 2"))
    }

    @Test
    fun `a name reduced to qualifiers or nothing has no key`() {
        assertNull(ChannelVariants.keyOf("HD"))
        assertNull(ChannelVariants.keyOf("4K UHD"))
        assertNull(ChannelVariants.keyOf(""))
        assertNull(ChannelVariants.keyOf("***"))
    }

    @Test
    fun `a 4K label is only a label, the key is the same with or without it`() {
        assertEquals(ChannelVariants.keyOf("Sport TV 4K"), ChannelVariants.keyOf("Sport TV"))
        assertEquals(listOf("4K", "HD"), ChannelVariants.qualifiersOf("Sport TV 4K HD"))
        assertEquals(emptyList<String>(), ChannelVariants.qualifiersOf("Sport TV"))
    }
}

