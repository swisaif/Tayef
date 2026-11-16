package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.session.ExpiryReminder
import fr.swisaif.tayef.testutil.FakeClock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.TimeZone

/**
 * Ticket #96 : un rappel au plus par jour local (horloge factice) ; après le rappel du jour, le compte n'est plus lu ;
 * sans date fournie, rien n'est montré ni noté.
 */
class ExpiryReminderSourceTest {

    private val paris = TimeZone.getTimeZone("Europe/Paris")
    private val hour = 3_600_000L

    /** 16/11/2026 12:00 à Paris. */
    private val clock = FakeClock(1_794_826_800_000L)
    private var expDate: String? = ((clock.now + 3 * 24 * hour) / 1000).toString()
    private var lastShown: Long? = null
    private var reads = 0

    private val source = ExpiryReminderSource(
        expDate = {
            reads++
            expDate
        },
        lastShownDay = { lastShown },
        markShown = { lastShown = it },
        clock = clock,
        zone = { paris },
    )

    @Test
    fun `the reminder shows once a day, again the next day`() = runBlocking<Unit> {
        assertEquals(3, source.take()?.daysLeft)
        assertEquals(ExpiryReminder.dayNumber(clock.now, paris), lastShown)

        clock.advance(6 * hour)
        assertNull("même jour", source.take())
        assertEquals("après le rappel du jour, le compte n'est plus lu", 1, reads)

        clock.advance(7 * hour) // 17/11 01:00
        assertEquals("le lendemain, un jour de moins", 2, source.take()?.daysLeft)
    }

    @Test
    fun `without a date nothing is shown nor marked, a date known later still gives the reminder`() = runBlocking<Unit> {
        expDate = null
        assertNull(source.take())
        assertNull(lastShown)

        expDate = ((clock.now + 24 * hour) / 1000).toString()
        assertNotNull(source.take())
    }

    @Test
    fun `a distant expiry is not marked as shown`() = runBlocking<Unit> {
        expDate = ((clock.now + 30 * 24 * hour) / 1000).toString()
        assertNull(source.take())
        assertNull(lastShown)
    }
}
