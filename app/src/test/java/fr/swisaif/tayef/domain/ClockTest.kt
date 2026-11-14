package fr.swisaif.tayef.domain

import fr.swisaif.tayef.testutil.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Horloge injectable : le temps écoulé monotone vaut l'heure murale par défaut, et reste monotone sur l'appareil. */
class ClockTest {

    @Test
    fun `elapsed time defaults to the wall clock for test clocks`() {
        val clock = FakeClock(5_000)
        assertEquals(5_000, clock.elapsedMs())
        clock.advance(250)
        assertEquals(clock.nowMs(), clock.elapsedMs())
    }

    @Test
    fun `the device clock elapsed time never goes backwards`() {
        var previous = SystemWallClock.elapsedMs()
        repeat(1_000) {
            val now = SystemWallClock.elapsedMs()
            assertTrue("monotone", now >= previous)
            previous = now
        }
    }

    @Test
    fun `the device wall clock is the unix time`() {
        val before = System.currentTimeMillis()
        val wall = SystemWallClock.nowMs()
        val after = System.currentTimeMillis()
        assertTrue(wall in before..after)
    }
}
