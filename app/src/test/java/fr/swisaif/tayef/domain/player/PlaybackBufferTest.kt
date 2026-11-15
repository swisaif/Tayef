package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mémoire tampon du lecteur (ticket #81) : démarrage plus rapide des films et épisodes, direct inchangé. */
class PlaybackBufferTest {

    @Test
    fun `movies and episodes start after 1_5 s and resume after 3 s`() {
        val vod = PlaybackBuffer.forContent(isLive = false)
        assertEquals(1_500, vod.bufferForPlaybackMs)
        assertEquals(3_000, vod.bufferForPlaybackAfterRebufferMs)
        assertTrue("plus rapide que Media3 par défaut", vod.bufferForPlaybackMs < PlaybackBuffer.DEFAULT_START_MS)
    }

    @Test
    fun `live keeps the Media3 defaults until measured on the box`() {
        val live = PlaybackBuffer.forContent(isLive = true)
        assertEquals(PlaybackBuffer.DEFAULT_START_MS, live.bufferForPlaybackMs)
        assertEquals(PlaybackBuffer.DEFAULT_AFTER_REBUFFER_MS, live.bufferForPlaybackAfterRebufferMs)
    }

    @Test
    fun `durations respect the constraints of DefaultLoadControl`() {
        // DefaultLoadControl.Builder refuse : démarrage ou reprise > minimum, minimum > maximum, valeur négative.
        for (isLive in listOf(true, false)) {
            val d = PlaybackBuffer.forContent(isLive)
            assertTrue(d.bufferForPlaybackMs in 0..d.minBufferMs)
            assertTrue(d.bufferForPlaybackAfterRebufferMs in 0..d.minBufferMs)
            assertTrue(d.minBufferMs <= d.maxBufferMs)
        }
    }
}
