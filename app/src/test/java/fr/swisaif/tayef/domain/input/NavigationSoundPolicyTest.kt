package fr.swisaif.tayef.domain.input

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Règle du bip de navigation (ticket #33). */
class NavigationSoundPolicyTest {

    @Test
    fun `a real focus move plays the sound`() {
        assertTrue(NavigationSoundPolicy().shouldPlay(moved = true, enabled = true, suppressed = false, nowMs = 1_000))
    }

    @Test
    fun `no sound when the focus does not move, at the edge of a list`() {
        assertFalse(NavigationSoundPolicy().shouldPlay(moved = false, enabled = true, suppressed = false, nowMs = 1_000))
    }

    @Test
    fun `no sound when the setting is off`() {
        assertFalse(NavigationSoundPolicy().shouldPlay(moved = true, enabled = false, suppressed = false, nowMs = 1_000))
    }

    @Test
    fun `no sound while the player is shown`() {
        assertFalse(NavigationSoundPolicy().shouldPlay(moved = true, enabled = true, suppressed = true, nowMs = 1_000))
    }

    @Test
    fun `a held key never makes a burst of sounds`() {
        val policy = NavigationSoundPolicy(minIntervalMs = 60)
        assertTrue(policy.shouldPlay(true, true, false, 1_000))
        assertFalse("répétition 20 ms plus tard", policy.shouldPlay(true, true, false, 1_020))
        assertFalse(policy.shouldPlay(true, true, false, 1_059))
        assertTrue("60 ms après le précédent son", policy.shouldPlay(true, true, false, 1_060))
    }

    @Test
    fun `a skipped move does not delay the next sound`() {
        val policy = NavigationSoundPolicy(minIntervalMs = 60)
        assertTrue(policy.shouldPlay(true, true, false, 1_000))
        assertFalse(policy.shouldPlay(false, true, false, 1_100))
        assertTrue(policy.shouldPlay(true, true, false, 1_101))
    }
}
