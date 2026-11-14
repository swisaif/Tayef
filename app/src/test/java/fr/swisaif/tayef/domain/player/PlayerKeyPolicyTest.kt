package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** Table des touches du lecteur sans panneau ouvert (maître 3.8) : OK ouvre la liste des chaînes en direct. */
class PlayerKeyPolicyTest {

    private fun resolve(key: RemoteKey, live: Boolean, bar: Boolean) = PlayerKeyPolicy.resolve(key, live, bar)

    // ---------------------------------------------------------------- Direct

    @Test
    fun `OK opens the channel list in live whether the bar is hidden or shown`() {
        assertEquals(RemoteAction.OPEN_CHANNELS, resolve(RemoteKey.CENTER, live = true, bar = false))
        assertEquals(RemoteAction.OPEN_CHANNELS, resolve(RemoteKey.CENTER, live = true, bar = true))
    }

    @Test
    fun `up and down zap in live even when the bar is shown`() {
        assertEquals(RemoteAction.ZAP_NEXT, resolve(RemoteKey.UP, live = true, bar = false))
        assertEquals(RemoteAction.ZAP_NEXT, resolve(RemoteKey.UP, live = true, bar = true))
        assertEquals(RemoteAction.ZAP_PREVIOUS, resolve(RemoteKey.DOWN, live = true, bar = false))
        assertEquals(RemoteAction.ZAP_PREVIOUS, resolve(RemoteKey.DOWN, live = true, bar = true))
    }

    @Test
    fun `left opens the channel list in live and right shows the bar`() {
        assertEquals(RemoteAction.OPEN_CHANNELS, resolve(RemoteKey.LEFT, live = true, bar = false))
        assertEquals(RemoteAction.SHOW_BAR, resolve(RemoteKey.RIGHT, live = true, bar = false))
    }

    @Test
    fun `left and right belong to the bar focus when the bar is shown in live`() {
        assertEquals(RemoteAction.PASS_THROUGH, resolve(RemoteKey.LEFT, live = true, bar = true))
        assertEquals(RemoteAction.PASS_THROUGH, resolve(RemoteKey.RIGHT, live = true, bar = true))
    }

    // ---------------------------------------------------------------- Film et épisode

    @Test
    fun `OK toggles play and pause for a movie or an episode`() {
        assertEquals(RemoteAction.TOGGLE_PLAY, resolve(RemoteKey.CENTER, live = false, bar = false))
        assertEquals(RemoteAction.TOGGLE_PLAY, resolve(RemoteKey.CENTER, live = false, bar = true))
    }

    @Test
    fun `left and right skip when the bar is hidden`() {
        assertEquals(RemoteAction.SKIP_BACK, resolve(RemoteKey.LEFT, live = false, bar = false))
        assertEquals(RemoteAction.SKIP_FORWARD, resolve(RemoteKey.RIGHT, live = false, bar = false))
    }

    @Test
    fun `left and right belong to the bar focus when the bar is shown`() {
        assertEquals(RemoteAction.PASS_THROUGH, resolve(RemoteKey.LEFT, live = false, bar = true))
        assertEquals(RemoteAction.PASS_THROUGH, resolve(RemoteKey.RIGHT, live = false, bar = true))
    }

    @Test
    fun `up and down only reveal the bar for a movie or an episode`() {
        assertEquals(RemoteAction.SHOW_BAR, resolve(RemoteKey.UP, live = false, bar = false))
        assertEquals(RemoteAction.SHOW_BAR, resolve(RemoteKey.DOWN, live = false, bar = false))
        assertEquals(RemoteAction.PASS_THROUGH, resolve(RemoteKey.UP, live = false, bar = true))
        assertEquals(RemoteAction.PASS_THROUGH, resolve(RemoteKey.DOWN, live = false, bar = true))
    }

    // ---------------------------------------------------------------- Exhaustivité

    @Test
    fun `no key ever skips or toggles playback in live`() {
        val forbidden = setOf(RemoteAction.SKIP_BACK, RemoteAction.SKIP_FORWARD, RemoteAction.TOGGLE_PLAY)
        for (key in RemoteKey.entries) for (bar in listOf(false, true)) {
            assertEquals("$key bar=$bar", false, resolve(key, live = true, bar = bar) in forbidden)
        }
    }

    @Test
    fun `no key ever opens the channel list or zaps outside live`() {
        val forbidden = setOf(RemoteAction.OPEN_CHANNELS, RemoteAction.ZAP_NEXT, RemoteAction.ZAP_PREVIOUS)
        for (key in RemoteKey.entries) for (bar in listOf(false, true)) {
            assertEquals("$key bar=$bar", false, resolve(key, live = false, bar = bar) in forbidden)
        }
    }
}
