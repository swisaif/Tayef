package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Routage des touches du lecteur : priorité modale → panneau → contrôles → image, un appui = une action, appuis
 * prolongés absorbés, relâchement de l'appui qui vient d'ouvrir quelque chose absorbé.
 */
class PlayerKeyRouterTest {

    private val router = PlayerKeyRouter()

    private fun ctx(
        live: Boolean,
        surface: PlayerSurface = PlayerSurface.PLAYER,
        bar: Boolean = false,
        rootFocused: Boolean = true,
        entry: Boolean = false,
    ) = RouterContext(live, surface, bar, rootFocused, entry)

    private fun down(key: RemoteKey, c: RouterContext, repeat: Int = 0) = router.route(key, KeyPhase.DOWN, repeat, c)

    private fun up(key: RemoteKey, c: RouterContext) = router.route(key, KeyPhase.UP, 0, c)

    // ---------------------------------------------------------------- Direct : OK ouvre toujours la liste

    @Test
    fun `live - OK opens the channel list when nothing is shown`() {
        val d = down(RemoteKey.CENTER, ctx(live = true))
        assertEquals(RemoteAction.OPEN_CHANNELS, d.action)
        assertTrue(d.consume)
    }

    @Test
    fun `live - OK still opens the channel list after the banner was shown`() {
        val d = down(RemoteKey.CENTER, ctx(live = true, bar = true))
        assertEquals(RemoteAction.OPEN_CHANNELS, d.action)
        assertTrue(d.consume)
    }

    @Test
    fun `live - OK opens the list whatever the last focused element was`() {
        // Le routeur ne dépend jamais de l'ancien focus : rootFocused n'a aucun effet sur la surface image.
        for (rootFocused in listOf(true, false)) {
            val r = PlayerKeyRouter()
            val d = r.route(RemoteKey.CENTER, KeyPhase.DOWN, 0, ctx(live = true, bar = true, rootFocused = rootFocused))
            assertEquals("rootFocused=$rootFocused", RemoteAction.OPEN_CHANNELS, d.action)
        }
    }

    @Test
    fun `live - the release of the press that opened the list is swallowed and never reaches the list`() {
        val opening = down(RemoteKey.CENTER, ctx(live = true))
        assertEquals(RemoteAction.OPEN_CHANNELS, opening.action)

        val release = up(RemoteKey.CENTER, ctx(live = true, surface = PlayerSurface.PANEL))
        assertTrue("le relâchement ne doit pas atteindre la chaîne qui vient de recevoir le focus", release.consume)
        assertEquals(RemoteAction.PASS_THROUGH, release.action)
    }

    @Test
    fun `live - a held OK opens the list once and its repeats are swallowed`() {
        assertEquals(RemoteAction.OPEN_CHANNELS, down(RemoteKey.CENTER, ctx(live = true)).action)
        repeat(5) { i ->
            val d = down(RemoteKey.CENTER, ctx(live = true, surface = PlayerSurface.PANEL), repeat = i + 1)
            assertTrue(d.consume)
            assertEquals(RemoteAction.PASS_THROUGH, d.action)
        }
        assertTrue(up(RemoteKey.CENTER, ctx(live = true, surface = PlayerSurface.PANEL)).consume)
    }

    @Test
    fun `live - OK pressed in the open list is left to the list and its repeats never reopen it after selection`() {
        val inList = ctx(live = true, surface = PlayerSurface.PANEL)
        val first = down(RemoteKey.CENTER, inList)
        assertEquals(RemoteAction.PASS_THROUGH, first.action)
        assertFalse("l'appui appartient à la liste", first.consume)

        // La liste s'est fermée sur ce même appui : l'image est de nouveau la surface active.
        val afterSelection = ctx(live = true, surface = PlayerSurface.PLAYER)
        val repeat = down(RemoteKey.CENTER, afterSelection, repeat = 1)
        assertEquals("la suite du même appui ne rouvre pas la liste", RemoteAction.PASS_THROUGH, repeat.action)
        assertFalse(repeat.consume)
        val release = up(RemoteKey.CENTER, afterSelection)
        assertEquals(RemoteAction.PASS_THROUGH, release.action)

        // Un nouvel appui, lui, ouvre la liste.
        assertEquals(RemoteAction.OPEN_CHANNELS, down(RemoteKey.CENTER, afterSelection).action)
    }

    @Test
    fun `live - OK commits a channel number being typed instead of opening the list`() {
        val d = down(RemoteKey.CENTER, ctx(live = true, entry = true))
        assertEquals(RemoteAction.COMMIT_CHANNEL_ENTRY, d.action)
        assertTrue(d.consume)
    }

    @Test
    fun `live - back to back OK presses each open the list once`() {
        val c = ctx(live = true)
        assertEquals(RemoteAction.OPEN_CHANNELS, down(RemoteKey.CENTER, c).action)
        up(RemoteKey.CENTER, c)
        assertEquals(RemoteAction.OPEN_CHANNELS, down(RemoteKey.CENTER, c).action)
    }

    // ---------------------------------------------------------------- Priorité

    @Test
    fun `modal and panel surfaces own every key`() {
        for (surface in listOf(PlayerSurface.MODAL, PlayerSurface.PANEL)) for (live in listOf(true, false)) {
            for (key in RemoteKey.entries) {
                val r = PlayerKeyRouter()
                val d = r.route(key, KeyPhase.DOWN, 0, RouterContext(live, surface, barVisible = true, rootFocused = true))
                assertEquals("$surface $key live=$live", KeyDecision.Pass, d)
            }
        }
    }

    @Test
    fun `visible controls own their keys when one of them has the focus`() {
        for (key in RemoteKey.entries) {
            val r = PlayerKeyRouter()
            val d = r.route(key, KeyPhase.DOWN, 0, ctx(live = false, surface = PlayerSurface.CONTROLS, bar = true, rootFocused = false))
            assertEquals("$key", KeyDecision.Pass, d)
        }
    }

    @Test
    fun `visible controls with the focus left on the image bring it back on the bar`() {
        for (key in RemoteKey.entries) {
            val r = PlayerKeyRouter()
            val d = r.route(key, KeyPhase.DOWN, 0, ctx(live = false, surface = PlayerSurface.CONTROLS, bar = true, rootFocused = true))
            assertEquals("$key", RemoteAction.FOCUS_CONTROLS, d.action)
            assertTrue(d.consume)
        }
    }

    // ---------------------------------------------------------------- Film : OK affiche la barre

    @Test
    fun `movie - OK reveals the hidden bar and the release does not activate the control that takes the focus`() {
        val d = down(RemoteKey.CENTER, ctx(live = false))
        assertEquals(RemoteAction.SHOW_BAR, d.action)
        assertTrue(d.consume)

        // La barre est affichée et lecture/pause vient de recevoir le focus : le relâchement est absorbé.
        val release = up(RemoteKey.CENTER, ctx(live = false, surface = PlayerSurface.CONTROLS, bar = true, rootFocused = false))
        assertTrue(release.consume)
        assertEquals(RemoteAction.PASS_THROUGH, release.action)
    }

    @Test
    fun `movie - OK on visible controls is left to the focused button and its release is not swallowed`() {
        val c = ctx(live = false, surface = PlayerSurface.CONTROLS, bar = true, rootFocused = false)
        val d = down(RemoteKey.CENTER, c)
        assertEquals(KeyDecision.Pass, d)
        assertEquals(KeyDecision.Pass, up(RemoteKey.CENTER, c))
    }

    @Test
    fun `movie - a held arrow skips once when the bar is hidden`() {
        val c = ctx(live = false)
        assertEquals(RemoteAction.SKIP_FORWARD, down(RemoteKey.RIGHT, c).action)
        // La barre apparaît entre-temps : les répétitions restent absorbées.
        val shown = ctx(live = false, surface = PlayerSurface.CONTROLS, bar = true, rootFocused = false)
        repeat(4) { i ->
            val d = down(RemoteKey.RIGHT, shown, repeat = i + 1)
            assertTrue(d.consume)
            assertEquals(RemoteAction.PASS_THROUGH, d.action)
        }
    }

    @Test
    fun `movie - up and down reveal the bar once per press`() {
        val c = ctx(live = false)
        assertEquals(RemoteAction.SHOW_BAR_ON_PROGRESS, down(RemoteKey.UP, c).action)
        assertEquals(RemoteAction.PASS_THROUGH, down(RemoteKey.UP, c, repeat = 1).action)
    }

    // ---------------------------------------------------------------- Ticket #62 : ▲ affiche, ▲ masque

    private fun controls(focused: BarControl?) =
        RouterContext(isLive = false, surface = PlayerSurface.CONTROLS, barVisible = true, rootFocused = false, focusedControl = focused)

    @Test
    fun `movie - up on the progress bar hides the bar, once per press`() {
        val c = controls(BarControl.SEEK_BAR)
        val d = down(RemoteKey.UP, c)
        assertEquals(RemoteAction.HIDE_BAR, d.action)
        assertTrue(d.consume)
        assertTrue("répétition absorbée", down(RemoteKey.UP, c, repeat = 1).consume)
        assertTrue("relâchement absorbé", router.route(RemoteKey.UP, KeyPhase.UP, 0, c).consume)
    }

    @Test
    fun `movie - up on a button of the bar still moves the focus up to the progress bar`() {
        for (control in BarControl.entries - BarControl.SEEK_BAR) {
            assertEquals("$control", RemoteAction.PASS_THROUGH, down(RemoteKey.UP, controls(control)).action)
        }
    }

    @Test
    fun `movie - the other keys on the progress bar keep their role`() {
        for (key in listOf(RemoteKey.DOWN, RemoteKey.LEFT, RemoteKey.RIGHT, RemoteKey.CENTER)) {
            assertEquals("$key", RemoteAction.PASS_THROUGH, down(key, controls(BarControl.SEEK_BAR)).action)
        }
    }

    @Test
    fun `an open panel never hides the bar on up`() {
        val c = RouterContext(isLive = false, surface = PlayerSurface.PANEL, barVisible = true, rootFocused = false, focusedControl = BarControl.SEEK_BAR)
        assertEquals(RemoteAction.PASS_THROUGH, down(RemoteKey.UP, c).action)
    }

    // ---------------------------------------------------------------- Direct : zapping, bannière

    @Test
    fun `live - a held up arrow zaps once`() {
        val c = ctx(live = true)
        assertEquals(RemoteAction.ZAP_NEXT, down(RemoteKey.UP, c).action)
        repeat(6) { i -> assertTrue(down(RemoteKey.UP, c, repeat = i + 1).consume) }
        up(RemoteKey.UP, c)
        assertEquals(RemoteAction.ZAP_NEXT, down(RemoteKey.UP, c).action)
    }

    @Test
    fun `live - right shows the banner then opens audio and subtitles`() {
        assertEquals(RemoteAction.SHOW_BAR, down(RemoteKey.RIGHT, ctx(live = true)).action)
        up(RemoteKey.RIGHT, ctx(live = true, bar = true))
        assertEquals(RemoteAction.OPEN_AUDIO_SUBTITLES, down(RemoteKey.RIGHT, ctx(live = true, bar = true)).action)
    }

    // ---------------------------------------------------------------- Robustesse

    @Test
    fun `a lost release never blocks the key afterwards`() {
        val c = ctx(live = true)
        assertEquals(RemoteAction.OPEN_CHANNELS, down(RemoteKey.CENTER, c).action)
        // Pas de relâchement (application passée en arrière-plan) : un nouvel appui repart d'un état propre.
        assertEquals(RemoteAction.OPEN_CHANNELS, down(RemoteKey.CENTER, c).action)
    }

    @Test
    fun `reset forgets every press in progress`() {
        val c = ctx(live = true)
        down(RemoteKey.CENTER, c)
        router.reset()
        assertEquals(KeyDecision.Pass, up(RemoteKey.CENTER, c))
        assertEquals(KeyDecision.Pass, down(RemoteKey.CENTER, c, repeat = 3))
    }

    @Test
    fun `a repeat whose press was never seen does nothing`() {
        val d = down(RemoteKey.CENTER, ctx(live = true), repeat = 2)
        assertEquals(KeyDecision.Pass, d)
    }

    @Test
    fun `keys are tracked independently`() {
        val c = ctx(live = true)
        assertEquals(RemoteAction.OPEN_CHANNELS, down(RemoteKey.CENTER, c).action)
        // Une autre touche n'est pas absorbée par l'appui de OK.
        val other = down(RemoteKey.UP, c)
        assertEquals(RemoteAction.ZAP_NEXT, other.action)
        assertFalse(up(RemoteKey.LEFT, c).consume)
    }

    @Test
    fun `only the five directional keys are routed`() {
        assertEquals(5, RemoteKey.entries.size)
    }
}

