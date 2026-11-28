package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.domain.Clock
import org.junit.Assert.assertEquals
import org.junit.Test

class TestClock(var now: Long = 1_794_826_800_000L) : Clock {
    override fun nowMs(): Long = now
}

/** Ticket #157 : limite d'essais par adresse, délai qui double, effacée par une connexion réussie. */
class LoginThrottleTest {

    private val minute = LoginThrottle.MINUTE_MS

    @Test
    fun `five failures block the address for one minute, then two, up to fifteen`() {
        val clock = TestClock()
        val throttle = LoginThrottle(clock)
        repeat(4) { throttle.failure("a@example.invalid") }
        assertEquals(0L, throttle.waitMs("a@example.invalid"))
        throttle.failure("a@example.invalid")
        assertEquals(minute, throttle.waitMs("a@example.invalid"))
        assertEquals("une autre adresse n'est pas touchée", 0L, throttle.waitMs("b@example.invalid"))

        clock.now += minute
        assertEquals(0L, throttle.waitMs("a@example.invalid"))
        repeat(5) { throttle.failure("a@example.invalid") }
        assertEquals(2 * minute, throttle.waitMs("a@example.invalid"))
        repeat(6) {
            clock.now += 15 * minute
            repeat(5) { throttle.failure("a@example.invalid") }
        }
        assertEquals("plafond", 15 * minute, throttle.waitMs("a@example.invalid"))
    }

    @Test
    fun `failures spread beyond the window do not add up, a success clears everything`() {
        val clock = TestClock()
        val throttle = LoginThrottle(clock)
        repeat(4) { throttle.failure("a@example.invalid") }
        clock.now += 16 * minute
        throttle.failure("a@example.invalid")
        assertEquals(0L, throttle.waitMs("a@example.invalid"))
        repeat(3) { throttle.failure("a@example.invalid") }
        throttle.success("a@example.invalid")
        throttle.failure("a@example.invalid")
        assertEquals(0L, throttle.waitMs("a@example.invalid"))
    }
}
