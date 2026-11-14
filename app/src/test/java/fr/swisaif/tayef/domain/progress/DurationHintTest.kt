package fr.swisaif.tayef.domain.progress

import org.junit.Assert.assertEquals
import org.junit.Test

/** Durée annoncée par la source : lue sans rien inventer, 0 dès que le texte n'est pas une durée claire. */
class DurationHintTest {

    @Test
    fun `hours minutes seconds are converted to milliseconds`() {
        assertEquals(6_330_000L, DurationHint.parseMs("01:45:30"))
        assertEquals(3_600_000L, DurationHint.parseMs("1:00:00"))
        assertEquals(45_000L, DurationHint.parseMs("00:00:45"))
    }

    @Test
    fun `minutes and seconds are accepted`() {
        assertEquals(2_712_000L, DurationHint.parseMs("45:12"))
        assertEquals(60_000L, DurationHint.parseMs("01:00"))
    }

    @Test
    fun `surrounding spaces are ignored`() {
        assertEquals(6_330_000L, DurationHint.parseMs("  01:45:30 "))
        assertEquals(6_330_000L, DurationHint.parseMs("01 : 45 : 30"))
    }

    @Test
    fun `absent or blank text gives zero`() {
        assertEquals(0L, DurationHint.parseMs(null))
        assertEquals(0L, DurationHint.parseMs(""))
        assertEquals(0L, DurationHint.parseMs("   "))
    }

    @Test
    fun `text that is not a clock duration gives zero`() {
        assertEquals("nombre seul : ambigu, rien n'est deviné", 0L, DurationHint.parseMs("105"))
        assertEquals(0L, DurationHint.parseMs("1h45"))
        assertEquals(0L, DurationHint.parseMs("abc"))
        assertEquals(0L, DurationHint.parseMs("01:xx:30"))
        assertEquals(0L, DurationHint.parseMs("1:2:3:4"))
        assertEquals(0L, DurationHint.parseMs(":"))
    }

    @Test
    fun `negative parts give zero`() {
        assertEquals(0L, DurationHint.parseMs("-1:30"))
        assertEquals(0L, DurationHint.parseMs("01:-5:00"))
    }
}
