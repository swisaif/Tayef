package fr.swisaif.tayef.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/** Ticket #95 : texte reconnu retenu et langue demandée au service vocal. */
class VoiceQueryTest {

    @Test
    fun `the first recognised text is kept, cleaned`() {
        assertEquals("le grand voyage", VoiceQuery.best(listOf("  le   grand\tvoyage ", "autre")))
        assertEquals("الرحلة", VoiceQuery.best(listOf(null, "  ", "الرحلة")))
        assertNull(VoiceQuery.best(emptyList()))
        assertNull(VoiceQuery.best(null))
        assertNull(VoiceQuery.best(listOf(" ", null)))
    }

    @Test
    fun `the service listens in the interface language`() {
        assertEquals("ar", VoiceQuery.languageTag(Locale("ar")))
        assertEquals("fr-FR", VoiceQuery.languageTag(Locale.FRANCE))
        assertEquals("fr-FR", VoiceQuery.languageTag(Locale.ENGLISH))
    }
}
