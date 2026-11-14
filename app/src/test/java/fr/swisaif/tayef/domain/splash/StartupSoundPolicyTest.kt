package fr.swisaif.tayef.domain.splash

import org.junit.Assert.assertEquals
import org.junit.Test

class StartupSoundPolicyTest {

    @Test
    fun `plays only when the file is ready, nothing else is playing and the focus is granted`() {
        assertEquals(SoundOutcome.PLAYED, StartupSoundPolicy.evaluate(prepared = true, otherAudioActive = false, focusGranted = true))
    }

    @Test
    fun `a missing or unreadable file means no sound`() {
        assertEquals(SoundOutcome.UNAVAILABLE, StartupSoundPolicy.evaluate(prepared = false, otherAudioActive = false, focusGranted = true))
        assertEquals(SoundOutcome.UNAVAILABLE, StartupSoundPolicy.evaluate(prepared = false, otherAudioActive = true, focusGranted = false))
    }

    @Test
    fun `another audio playback is never interrupted`() {
        assertEquals(SoundOutcome.OTHER_AUDIO_ACTIVE, StartupSoundPolicy.evaluate(prepared = true, otherAudioActive = true, focusGranted = true))
    }

    @Test
    fun `a refused audio focus means no sound`() {
        assertEquals(SoundOutcome.FOCUS_DENIED, StartupSoundPolicy.evaluate(prepared = true, otherAudioActive = false, focusGranted = false))
    }
}
