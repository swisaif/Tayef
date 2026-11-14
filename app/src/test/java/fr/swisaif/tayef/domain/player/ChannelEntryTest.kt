package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Saisie d'un numéro de chaîne au pavé 0–9 (zapping numérique) : 4 chiffres au plus (le cinquième recommence),
 * validation automatique après 2 000 ms sans nouveau chiffre, résolution dans la liste courante.
 */
class ChannelEntryTest {

    private fun enter(vararg digits: Int, startMs: Long = 1_000, stepMs: Long = 100): ChannelEntryState {
        var state = ChannelEntryState()
        var now = startMs
        for (digit in digits) {
            state = ChannelEntry.append(state, digit, now)
            now += stepMs
        }
        return state
    }

    // ---------------------------------------------------------------- Constantes et état initial

    @Test
    fun `commit delay is 2000 ms and the limit is 4 digits`() {
        assertEquals(2_000L, ChannelEntry.COMMIT_DELAY_MS)
        assertEquals(4, ChannelEntry.MAX_DIGITS)
    }

    @Test
    fun `initial state is inactive`() {
        val state = ChannelEntryState()
        assertFalse(state.isActive)
        assertEquals("", state.digits)
        assertNull(ChannelEntry.number(state))
    }

    // ---------------------------------------------------------------- append

    @Test
    fun `digits are appended in order and the state becomes active`() {
        val state = enter(1, 2, 3)
        assertEquals("123", state.digits)
        assertTrue(state.isActive)
        assertEquals(123, ChannelEntry.number(state))
    }

    @Test
    fun `append records the time of the last key`() {
        val state = ChannelEntry.append(ChannelEntryState(), 7, 5_000)
        assertEquals(5_000L, state.lastKeyAtMs)
        assertEquals(6_000L, ChannelEntry.append(state, 8, 6_000).lastKeyAtMs)
    }

    @Test
    fun `four digits are accepted`() {
        val state = enter(1, 2, 3, 4)
        assertEquals("1234", state.digits)
        assertEquals(1234, ChannelEntry.number(state))
    }

    @Test
    fun `the fifth digit starts a new entry`() {
        val state = enter(1, 2, 3, 4, 5)
        assertEquals("5", state.digits)
        assertEquals(5, ChannelEntry.number(state))
    }

    @Test
    fun `entry keeps restarting every fifth digit`() {
        assertEquals("56", enter(1, 2, 3, 4, 5, 6).digits)
        assertEquals("5678", enter(1, 2, 3, 4, 5, 6, 7, 8).digits)
        assertEquals("9", enter(1, 2, 3, 4, 5, 6, 7, 8, 9).digits)
    }

    @Test
    fun `a zero can restart an entry`() {
        val state = enter(1, 2, 3, 4, 0)
        assertEquals("0", state.digits)
        assertEquals(0, ChannelEntry.number(state))
        assertTrue(state.isActive)
    }

    @Test
    fun `leading zeros are kept in the digits but not in the number`() {
        val state = enter(0, 0, 7)
        assertEquals("007", state.digits)
        assertEquals(7, ChannelEntry.number(state))
    }

    @Test
    fun `out of range digits are rejected`() {
        for (invalid in listOf(-1, 10, 11, 100, Int.MIN_VALUE, Int.MAX_VALUE)) {
            var failure: IllegalArgumentException? = null
            try {
                ChannelEntry.append(ChannelEntryState(), invalid, 0)
            } catch (e: IllegalArgumentException) {
                failure = e
            }
            assertTrue("chiffre $invalid refusé", failure != null)
        }
    }

    @Test
    fun `every digit from 0 to 9 is accepted`() {
        for (digit in 0..9) {
            assertEquals(digit.toString(), ChannelEntry.append(ChannelEntryState(), digit, 0).digits)
        }
    }

    // ---------------------------------------------------------------- isDue

    @Test
    fun `entry is due only after 2000 ms without a new digit`() {
        val state = ChannelEntry.append(ChannelEntryState(), 4, 10_000)

        assertFalse(ChannelEntry.isDue(state, 10_000))
        assertFalse(ChannelEntry.isDue(state, 11_999))
        assertTrue(ChannelEntry.isDue(state, 12_000))
        assertTrue(ChannelEntry.isDue(state, 60_000))
    }

    @Test
    fun `a new digit restarts the commit delay`() {
        var state = ChannelEntry.append(ChannelEntryState(), 4, 10_000)
        state = ChannelEntry.append(state, 2, 11_500)

        assertFalse("1 500 ms après le dernier chiffre", ChannelEntry.isDue(state, 13_000))
        assertFalse(ChannelEntry.isDue(state, 13_499))
        assertTrue(ChannelEntry.isDue(state, 13_500))
    }

    @Test
    fun `an inactive entry is never due`() {
        assertFalse(ChannelEntry.isDue(ChannelEntryState(), 0))
        assertFalse(ChannelEntry.isDue(ChannelEntryState(), 1_000_000))
        assertFalse(ChannelEntry.isDue(ChannelEntryState(digits = "", lastKeyAtMs = 0), Long.MAX_VALUE))
    }

    @Test
    fun `entry is not due when the clock went backwards`() {
        val state = ChannelEntry.append(ChannelEntryState(), 4, 10_000)
        assertFalse(ChannelEntry.isDue(state, 5_000))
    }

    // ---------------------------------------------------------------- number

    @Test
    fun `number of an inactive entry is null`() {
        assertNull(ChannelEntry.number(ChannelEntryState(digits = "")))
    }

    // ---------------------------------------------------------------- resolve

    @Test
    fun `resolve finds the index of the channel carrying the number`() {
        val numbers = listOf(1, 2, 3, 10, 25)
        assertEquals(0, ChannelEntry.resolve(1, numbers))
        assertEquals(3, ChannelEntry.resolve(10, numbers))
        assertEquals(4, ChannelEntry.resolve(25, numbers))
    }

    @Test
    fun `resolve returns null when no channel carries the number`() {
        assertNull(ChannelEntry.resolve(99, listOf(1, 2, 3)))
        assertNull(ChannelEntry.resolve(1, emptyList()))
    }

    @Test
    fun `resolve ignores channels without a number`() {
        val numbers = listOf(null, 5, null, 7, null)
        assertEquals(1, ChannelEntry.resolve(5, numbers))
        assertEquals(3, ChannelEntry.resolve(7, numbers))
        assertNull(ChannelEntry.resolve(6, numbers))
        assertNull(ChannelEntry.resolve(0, numbers))
    }

    @Test
    fun `resolve returns the first channel when a number is duplicated`() {
        assertEquals(1, ChannelEntry.resolve(5, listOf(3, 5, 5, 7)))
    }

    @Test
    fun `resolve can find channel zero`() {
        assertEquals(2, ChannelEntry.resolve(0, listOf(null, 4, 0)))
    }

    @Test
    fun `a complete entry resolves to the right channel`() {
        val numbers = listOf(1, 2, 3, 12, 123)
        val number = ChannelEntry.number(enter(1, 2, 3))!!
        assertEquals(4, ChannelEntry.resolve(number, numbers))
    }
}
