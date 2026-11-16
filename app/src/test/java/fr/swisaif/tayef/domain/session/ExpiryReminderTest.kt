package fr.swisaif.tayef.domain.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** Ticket #96 : rappel d'expiration à 7 jours ou moins, sur des jours locaux, jamais sans date fournie par le serveur. */
class ExpiryReminderTest {

    private val paris = TimeZone.getTimeZone("Europe/Paris")
    private val hour = 3_600_000L
    private val day = 24 * hour

    /** 16/11/2026 12:00 à Paris (11:00 UTC). */
    private val now = 1_794_826_800_000L

    private fun seconds(ms: Long) = (ms / 1000).toString()

    @Test
    fun `no readable date gives no reminder`() {
        for (raw in listOf(null, "", "  ", "null", "abc", "0", "-5", "1.5e9")) {
            assertNull(raw, ExpiryReminder.notice(raw, now, paris))
        }
    }

    @Test
    fun `a past or distant expiry gives no reminder`() {
        assertNull("déjà passée", ExpiryReminder.notice(seconds(now - hour), now, paris))
        assertNull("à l'instant", ExpiryReminder.notice(seconds(now), now, paris))
        assertNull("dans 8 jours", ExpiryReminder.notice(seconds(now + 8 * day), now, paris))
        assertNull("juste au-delà de 7 jours", ExpiryReminder.notice(seconds(now + 7 * day + 1_000), now, paris))
    }

    @Test
    fun `an expiry within seven days gives the calendar days left`() {
        assertEquals(ExpiryNotice(now + 7 * day, 7), ExpiryReminder.notice(seconds(now + 7 * day), now, paris))
        assertEquals(3, ExpiryReminder.notice(seconds(now + 3 * day), now, paris)?.daysLeft)
        assertEquals("aujourd'hui, ce soir", 0, ExpiryReminder.notice(seconds(now + 6 * hour), now, paris)?.daysLeft)
        assertEquals("demain à 0 h 30 : moins de 13 h, mais demain", 1, ExpiryReminder.notice(seconds(now + 12 * hour + 30 * 60_000), now, paris)?.daysLeft)
        assertEquals(" « 1797418800 » avec espaces", 3, ExpiryReminder.notice("  ${seconds(now + 3 * day)} ", now, paris)?.daysLeft)
    }

    @Test
    fun `the local day follows the device time zone`() {
        val utc = TimeZone.getTimeZone("UTC")
        val tokyo = TimeZone.getTimeZone("Asia/Tokyo")
        // 16/11 23:30 UTC = 17/11 08:30 à Tokyo.
        val late = 1_794_871_800_000L
        assertEquals(ExpiryReminder.dayNumber(late, utc) + 1, ExpiryReminder.dayNumber(late, tokyo))
        assertEquals("échéance 17/11 01:00 UTC : demain en UTC, aujourd'hui à Tokyo", 1, ExpiryReminder.notice(seconds(late + 90 * 60_000), late, utc)?.daysLeft)
        assertEquals(0, ExpiryReminder.notice(seconds(late + 90 * 60_000), late, tokyo)?.daysLeft)
    }

    @Test
    fun `a reminder is due once per local day`() {
        val today = ExpiryReminder.dayNumber(now, paris)
        assertTrue("jamais montré", ExpiryReminder.isDue(now, null, paris))
        assertFalse("déjà montré aujourd'hui", ExpiryReminder.isDue(now + 6 * hour, today, paris))
        assertTrue("le lendemain", ExpiryReminder.isDue(now + 13 * hour, today, paris))
    }
}
