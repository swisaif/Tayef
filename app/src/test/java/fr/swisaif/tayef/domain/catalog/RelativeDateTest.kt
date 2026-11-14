package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone

/**
 * Date relative d'un ajout, sur des jours CALENDAIRES locaux : aujourd'hui, hier, « il y a N jours » jusqu'à 30,
 * au-delà la date absolue ; futur ⇒ aujourd'hui. Fuseau explicite (UTC, Europe/Paris, New York) : jamais celui de la
 * machine qui exécute les tests.
 */
class RelativeDateTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val paris = TimeZone.getTimeZone("Europe/Paris")
    private val newYork = TimeZone.getTimeZone("America/New_York")

    private fun ms(zone: String, year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0, second: Int = 0, nano: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, second, nano, ZoneId.of(zone)).toInstant().toEpochMilli()

    // ---------------------------------------------------------------- Aujourd'hui

    @Test
    fun `the same instant is today`() {
        val t = ms("UTC", 2026, 3, 15, 12)
        assertEquals(RelativeAdded.Today, RelativeDate.of(t, t, utc))
    }

    @Test
    fun `any time of the same calendar day is today`() {
        val now = ms("UTC", 2026, 3, 15, 23, 59, 59, 999_000_000)
        assertEquals(RelativeAdded.Today, RelativeDate.of(ms("UTC", 2026, 3, 15, 0, 0, 0), now, utc))
        assertEquals(RelativeAdded.Today, RelativeDate.of(ms("UTC", 2026, 3, 15, 12), now, utc))
    }

    // ---------------------------------------------------------------- Hier, y compris autour de minuit

    @Test
    fun `one millisecond before local midnight is yesterday`() {
        val added = ms("UTC", 2026, 3, 14, 23, 59, 59, 999_000_000)
        val now = ms("UTC", 2026, 3, 15, 0, 0, 0)
        assertEquals(1L, now - added)
        assertEquals(RelativeAdded.Yesterday, RelativeDate.of(added, now, utc))
    }

    @Test
    fun `the previous calendar day is yesterday whatever the time of day`() {
        val now = ms("UTC", 2026, 3, 15, 23, 59)
        assertEquals(RelativeAdded.Yesterday, RelativeDate.of(ms("UTC", 2026, 3, 14, 0, 0), now, utc))
        assertEquals(RelativeAdded.Yesterday, RelativeDate.of(ms("UTC", 2026, 3, 14, 23, 59), now, utc))
    }

    @Test
    fun `40 minutes around local midnight in Paris is yesterday while UTC says today`() {
        val added = ms("Europe/Paris", 2026, 3, 15, 23, 30) // 22:30 UTC
        val now = ms("Europe/Paris", 2026, 3, 16, 0, 10) //   23:10 UTC
        assertEquals(40L * 60_000, now - added)

        assertEquals("jour calendaire de Paris", RelativeAdded.Yesterday, RelativeDate.of(added, now, paris))
        assertEquals("jour calendaire UTC", RelativeAdded.Today, RelativeDate.of(added, now, utc))
    }

    @Test
    fun `an addition just after midnight in Paris is today while UTC says yesterday`() {
        val added = ms("Europe/Paris", 2026, 3, 15, 0, 30) // 14 mars 23:30 UTC
        val now = ms("Europe/Paris", 2026, 3, 15, 8, 0)
        assertEquals(RelativeAdded.Today, RelativeDate.of(added, now, paris))
        assertEquals(RelativeAdded.Yesterday, RelativeDate.of(added, now, utc))
    }

    @Test
    fun `a negative UTC offset zone uses its own calendar days`() {
        val added = ms("America/New_York", 2026, 3, 15, 22, 0) // 16 mars 02:00 UTC (EDT)
        val now = ms("America/New_York", 2026, 3, 16, 0, 30) //   16 mars 04:30 UTC
        assertEquals(RelativeAdded.Yesterday, RelativeDate.of(added, now, newYork))
        assertEquals(RelativeAdded.Today, RelativeDate.of(added, now, utc))
    }

    @Test
    fun `dates before 1970 use floor division`() {
        val added = -3_600_000L // 31 décembre 1969, 23:00 UTC
        val now = 3_600_000L //    1er janvier 1970, 01:00 UTC
        assertEquals(RelativeAdded.Yesterday, RelativeDate.of(added, now, utc))
    }

    // ---------------------------------------------------------------- Il y a N jours

    @Test
    fun `two to thirty days give a day count`() {
        val now = ms("UTC", 2026, 3, 31, 12)
        for (days in 2..30) {
            val added = now - days * 86_400_000L
            assertEquals("il y a $days jours", RelativeAdded.DaysAgo(days), RelativeDate.of(added, now, utc))
        }
    }

    @Test
    fun `thirty days is still relative and thirty one days is an absolute date`() {
        val now = ms("UTC", 2026, 3, 31, 12)
        assertEquals(RelativeAdded.DaysAgo(30), RelativeDate.of(now - 30 * 86_400_000L, now, utc))

        val added31 = now - 31 * 86_400_000L
        assertEquals(RelativeAdded.OnDate(added31), RelativeDate.of(added31, now, utc))
    }

    @Test
    fun `the maximum relative window is 30 days`() {
        assertEquals(30, RelativeDate.MAX_RELATIVE_DAYS)
    }

    @Test
    fun `an old addition keeps its exact timestamp in OnDate`() {
        val added = ms("Europe/Paris", 2020, 1, 2, 3, 4, 5)
        val now = ms("Europe/Paris", 2026, 3, 15, 12)
        assertEquals(RelativeAdded.OnDate(added), RelativeDate.of(added, now, paris))
    }

    // ---------------------------------------------------------------- Changements d'heure

    @Test
    fun `spring forward does not shorten the day count`() {
        // Europe/Paris passe à l'heure d'été le 29 mars 2026 : 47 h réelles séparent ces deux instants.
        val added = ms("Europe/Paris", 2026, 3, 28, 12)
        val now = ms("Europe/Paris", 2026, 3, 30, 12)
        assertEquals(47L * 3_600_000, now - added)
        assertEquals(RelativeAdded.DaysAgo(2), RelativeDate.of(added, now, paris))
    }

    @Test
    fun `fall back does not lengthen the day count`() {
        // Retour à l'heure d'hiver le 25 octobre 2026 : le 25 dure 25 h.
        val added = ms("Europe/Paris", 2026, 10, 24, 23, 30)
        val now = ms("Europe/Paris", 2026, 10, 26, 0, 10)
        assertEquals(RelativeAdded.DaysAgo(2), RelativeDate.of(added, now, paris))
    }

    @Test
    fun `exactly 24 hours apart on the long fall back day is still today`() {
        val added = ms("Europe/Paris", 2026, 10, 25, 0, 30) // 24 octobre 22:30 UTC
        val now = ms("Europe/Paris", 2026, 10, 25, 23, 30) //  25 octobre 22:30 UTC
        assertEquals(24L * 3_600_000, now - added)
        assertEquals(RelativeAdded.Today, RelativeDate.of(added, now, paris))
    }

    @Test
    fun `the thirty day window is counted in calendar days across a daylight saving change`() {
        val now = ms("Europe/Paris", 2026, 3, 30, 12)
        val thirty = ms("Europe/Paris", 2026, 2, 28, 12)
        val thirtyOne = ms("Europe/Paris", 2026, 2, 27, 12)
        assertEquals(RelativeAdded.DaysAgo(30), RelativeDate.of(thirty, now, paris))
        assertEquals(RelativeAdded.OnDate(thirtyOne), RelativeDate.of(thirtyOne, now, paris))
    }

    // ---------------------------------------------------------------- Futur

    @Test
    fun `a future addition is shown as today`() {
        val now = ms("UTC", 2026, 3, 15, 12)
        assertEquals(RelativeAdded.Today, RelativeDate.of(now + 3_600_000, now, utc))
        assertEquals(RelativeAdded.Today, RelativeDate.of(now + 86_400_000, now, utc))
        assertEquals(RelativeAdded.Today, RelativeDate.of(now + 5 * 86_400_000L, now, utc))
        assertEquals(RelativeAdded.Today, RelativeDate.of(now + 365 * 86_400_000L, now, utc))
    }

    @Test
    fun `a future addition is today in every zone`() {
        val now = ms("Europe/Paris", 2026, 3, 15, 12)
        assertEquals(RelativeAdded.Today, RelativeDate.of(now + 10_000, now, paris))
        assertEquals(RelativeAdded.Today, RelativeDate.of(now + 2 * 86_400_000L, now, newYork))
    }
}
