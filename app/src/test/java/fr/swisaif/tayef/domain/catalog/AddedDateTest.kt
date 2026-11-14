package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Date d'ajout fournie par la source (`added`, `last_modified`) : secondes ET millisecondes Unix, valeurs invalides ou
 * postérieures à `now + 1 jour` ⇒ absente, séries : `added` d'abord puis `last_modified`.
 */
class AddedDateTest {

    /** 14 novembre 2023, 22:13:20 UTC (multiple de 1 000 ms). */
    private val now = 1_700_000_000_000L
    private val day = 86_400_000L

    // ---------------------------------------------------------------- Secondes et millisecondes

    @Test
    fun `unix seconds are converted to milliseconds`() {
        assertEquals(1_600_000_000_000L, AddedDate.parse("1600000000", now))
        assertEquals(946_684_800_000L, AddedDate.parse("946684800", now)) // 2000-01-01
    }

    @Test
    fun `unix milliseconds are kept as is`() {
        assertEquals(1_600_000_000_000L, AddedDate.parse("1600000000000", now))
        assertEquals(946_684_800_000L, AddedDate.parse("946684800000", now))
    }

    @Test
    fun `seconds and milliseconds of the same instant give the same result`() {
        assertEquals(AddedDate.parse("1650000000", now), AddedDate.parse("1650000000000", now))
    }

    @Test
    fun `the seconds to milliseconds switch is at 1e11`() {
        // 100 000 000 000 ms = 1973-03-03 : déjà des millisecondes, jamais multiplié par 1 000.
        assertEquals(100_000_000_000L, AddedDate.parse("100000000000", now))
        // 99 999 999 999 « secondes » seraient l'an 5138 : futur, donc absent.
        assertNull(AddedDate.parse("99999999999", now))
    }

    @Test
    fun `very small positive values are accepted as seconds`() {
        assertEquals(1_000L, AddedDate.parse("1", now))
    }

    @Test
    fun `surrounding whitespace is ignored`() {
        assertEquals(1_600_000_000_000L, AddedDate.parse("  1600000000 ", now))
        assertEquals(1_600_000_000_000L, AddedDate.parse("\t1600000000\n", now))
    }

    @Test
    fun `a decimal timestamp is accepted`() {
        assertEquals(1_700_000_000_000L, AddedDate.parse("1700000000.0", now))
        assertEquals(1_600_000_000_000L, AddedDate.parse("1600000000.75", now))
    }

    @Test
    fun `a scientific notation timestamp is accepted`() {
        assertEquals(1_700_000_000_000L, AddedDate.parse("1.7E9", now))
    }

    // ---------------------------------------------------------------- Valeurs absentes ou invalides

    @Test
    fun `null, empty and blank values are absent`() {
        assertNull(AddedDate.parse(null, now))
        assertNull(AddedDate.parse("", now))
        assertNull(AddedDate.parse("   ", now))
    }

    @Test
    fun `zero and negative values are absent`() {
        assertNull(AddedDate.parse("0", now))
        assertNull(AddedDate.parse("0.0", now))
        assertNull(AddedDate.parse("0.5", now))
        assertNull(AddedDate.parse("-1", now))
        assertNull(AddedDate.parse("-1700000000", now))
        assertNull(AddedDate.parse("-1700000000000", now))
        assertNull(AddedDate.parse("-0.5", now))
    }

    @Test
    fun `non numeric values are absent`() {
        for (text in listOf("abc", "12abc", "1700000000x", "2023-11-14", "now", "null", "NaN", "Infinity", "-Infinity", "--5", "1,5")) {
            assertNull("valeur <$text>", AddedDate.parse(text, now))
        }
    }

    @Test
    fun `overflowing values are absent`() {
        assertNull(AddedDate.parse("9223372036854775807", now))
        assertNull(AddedDate.parse("99999999999999999999", now))
    }

    // ---------------------------------------------------------------- Futur

    @Test
    fun `now plus one day exactly is accepted, in seconds and in milliseconds`() {
        val limit = now + day
        assertEquals(limit, AddedDate.parse((limit / 1000).toString(), now))
        assertEquals(limit, AddedDate.parse(limit.toString(), now))
    }

    @Test
    fun `anything after now plus one day is absent`() {
        val limit = now + day
        assertNull(AddedDate.parse((limit / 1000 + 1).toString(), now))
        assertNull(AddedDate.parse((limit + 1).toString(), now))
        assertNull(AddedDate.parse(((now + 2 * day) / 1000).toString(), now))
        assertNull(AddedDate.parse(((now + 365 * day) / 1000).toString(), now))
    }

    @Test
    fun `a date a little in the future is tolerated`() {
        // Décalage d'horloge de quelques heures entre le serveur et la TV.
        assertEquals(now + 3_600_000, AddedDate.parse(((now + 3_600_000) / 1000).toString(), now))
    }

    @Test
    fun `the future limit follows the reference time`() {
        val raw = ((now + 2 * day) / 1000).toString()
        assertNull(AddedDate.parse(raw, now))
        assertEquals(now + 2 * day, AddedDate.parse(raw, now + 2 * day))
    }

    // ---------------------------------------------------------------- Séries

    @Test
    fun `a series date is added first`() {
        assertEquals(1_600_000_000_000L, AddedDate.forSeries("1600000000", "1650000000", now))
    }

    @Test
    fun `a series falls back to last modified when added is missing`() {
        assertEquals(1_650_000_000_000L, AddedDate.forSeries(null, "1650000000", now))
        assertEquals(1_650_000_000_000L, AddedDate.forSeries("", "1650000000", now))
        assertEquals(1_650_000_000_000L, AddedDate.forSeries("   ", "1650000000", now))
    }

    @Test
    fun `a series falls back to last modified when added is invalid`() {
        assertEquals(1_650_000_000_000L, AddedDate.forSeries("0", "1650000000", now))
        assertEquals(1_650_000_000_000L, AddedDate.forSeries("abc", "1650000000", now))
        assertEquals(1_650_000_000_000L, AddedDate.forSeries("-5", "1650000000", now))
    }

    @Test
    fun `a series falls back to last modified when added is in the future`() {
        val future = ((now + 3 * day) / 1000).toString()
        assertEquals(1_650_000_000_000L, AddedDate.forSeries(future, "1650000000", now))
    }

    @Test
    fun `a series has no date when both are missing or invalid`() {
        assertNull(AddedDate.forSeries(null, null, now))
        assertNull(AddedDate.forSeries("", "", now))
        assertNull(AddedDate.forSeries("abc", "0", now))
        assertNull(AddedDate.forSeries("0", "-1", now))
    }

    @Test
    fun `a valid added date is not replaced by a more recent last modified`() {
        assertEquals(1_500_000_000_000L, AddedDate.forSeries("1500000000", "1690000000", now))
    }

    @Test
    fun `a series with a valid added date and no last modified keeps added`() {
        assertEquals(1_500_000_000_000L, AddedDate.forSeries("1500000000", null, now))
    }
}
