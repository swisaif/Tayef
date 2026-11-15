package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Table des touches de l'image du lecteur, sans panneau ouvert (maître 3.8) : en direct OK ouvre toujours la liste des
 * chaînes ; pour un film ou un épisode OK affiche la barre.
 */
class PlayerKeyPolicyTest {

    private fun resolve(key: RemoteKey, live: Boolean, bar: Boolean) = PlayerKeyPolicy.resolve(key, live, bar)

    // ---------------------------------------------------------------- Direct

    @Test
    fun `OK opens the channel list in live whether the banner is hidden or shown`() {
        assertEquals(RemoteAction.OPEN_CHANNELS, resolve(RemoteKey.CENTER, live = true, bar = false))
        assertEquals(RemoteAction.OPEN_CHANNELS, resolve(RemoteKey.CENTER, live = true, bar = true))
    }

    @Test
    fun `up and down zap in live even when the banner is shown`() {
        assertEquals(RemoteAction.ZAP_NEXT, resolve(RemoteKey.UP, live = true, bar = false))
        assertEquals(RemoteAction.ZAP_NEXT, resolve(RemoteKey.UP, live = true, bar = true))
        assertEquals(RemoteAction.ZAP_PREVIOUS, resolve(RemoteKey.DOWN, live = true, bar = false))
        assertEquals(RemoteAction.ZAP_PREVIOUS, resolve(RemoteKey.DOWN, live = true, bar = true))
    }

    @Test
    fun `left opens the channel list in live with or without the banner`() {
        assertEquals(RemoteAction.OPEN_CHANNELS, resolve(RemoteKey.LEFT, live = true, bar = false))
        assertEquals(RemoteAction.OPEN_CHANNELS, resolve(RemoteKey.LEFT, live = true, bar = true))
    }

    @Test
    fun `right shows the live banner then opens audio and subtitles`() {
        assertEquals(RemoteAction.SHOW_BAR, resolve(RemoteKey.RIGHT, live = true, bar = false))
        assertEquals(RemoteAction.OPEN_AUDIO_SUBTITLES, resolve(RemoteKey.RIGHT, live = true, bar = true))
    }

    @Test
    fun `no key is ever passed through in live because the banner has no focusable control`() {
        for (key in RemoteKey.entries) for (bar in listOf(false, true)) {
            assertEquals("$key bar=$bar", false, resolve(key, live = true, bar = bar) == RemoteAction.PASS_THROUGH)
        }
    }

    // ---------------------------------------------------------------- Film et épisode

    @Test
    fun `OK reveals the bar for a movie or an episode when it is hidden`() {
        assertEquals(RemoteAction.SHOW_BAR, resolve(RemoteKey.CENTER, live = false, bar = false))
    }

    @Test
    fun `OK belongs to the focused control when the bar is shown`() {
        assertEquals(RemoteAction.PASS_THROUGH, resolve(RemoteKey.CENTER, live = false, bar = true))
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
        // Ticket #62 : ▲ l'affiche avec le focus sur la barre de progression, d'où un second ▲ la masque.
        assertEquals(RemoteAction.SHOW_BAR_ON_PROGRESS, resolve(RemoteKey.UP, live = false, bar = false))
        assertEquals(RemoteAction.SHOW_BAR, resolve(RemoteKey.DOWN, live = false, bar = false))
        assertEquals(RemoteAction.PASS_THROUGH, resolve(RemoteKey.UP, live = false, bar = true))
        assertEquals(RemoteAction.PASS_THROUGH, resolve(RemoteKey.DOWN, live = false, bar = true))
    }

    // ---------------------------------------------------------------- Exhaustivité

    @Test
    fun `no key ever skips in live`() {
        val forbidden = setOf(RemoteAction.SKIP_BACK, RemoteAction.SKIP_FORWARD)
        for (key in RemoteKey.entries) for (bar in listOf(false, true)) {
            assertEquals("$key bar=$bar", false, resolve(key, live = true, bar = bar) in forbidden)
        }
    }

    @Test
    fun `no key ever opens the channel list or zaps outside live`() {
        val forbidden = setOf(RemoteAction.OPEN_CHANNELS, RemoteAction.ZAP_NEXT, RemoteAction.ZAP_PREVIOUS, RemoteAction.OPEN_AUDIO_SUBTITLES)
        for (key in RemoteKey.entries) for (bar in listOf(false, true)) {
            assertEquals("$key bar=$bar", false, resolve(key, live = false, bar = bar) in forbidden)
        }
    }

    @Test
    fun `the table never returns the router-only actions`() {
        val routerOnly = setOf(RemoteAction.COMMIT_CHANNEL_ENTRY, RemoteAction.FOCUS_CONTROLS)
        for (key in RemoteKey.entries) for (live in listOf(false, true)) for (bar in listOf(false, true)) {
            assertEquals("$key live=$live bar=$bar", false, resolve(key, live, bar) in routerOnly)
        }
    }
}

