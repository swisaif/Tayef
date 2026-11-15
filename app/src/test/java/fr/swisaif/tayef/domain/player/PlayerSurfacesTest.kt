package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Surface qui possède les touches et cible du focus : le direct n'a jamais de contrôle, la barre rend le focus à son origine. */
class PlayerSurfacesTest {

    private fun surface(live: Boolean, modal: Boolean = false, panel: Boolean = false, bar: Boolean = false) =
        PlayerSurfaces.resolve(live, modal, panel, bar)

    // ---------------------------------------------------------------- Priorité

    @Test
    fun `priority is modal then panel then controls then player`() {
        assertEquals(PlayerSurface.MODAL, surface(live = false, modal = true, panel = true, bar = true))
        assertEquals(PlayerSurface.PANEL, surface(live = false, panel = true, bar = true))
        assertEquals(PlayerSurface.CONTROLS, surface(live = false, bar = true))
        assertEquals(PlayerSurface.PLAYER, surface(live = false))
    }

    @Test
    fun `the live banner never makes the controls the active surface`() {
        assertEquals(PlayerSurface.PLAYER, surface(live = true, bar = true))
        assertEquals(PlayerSurface.PLAYER, surface(live = true))
    }

    @Test
    fun `a panel or a modal still wins over the player in live`() {
        assertEquals(PlayerSurface.PANEL, surface(live = true, panel = true, bar = true))
        assertEquals(PlayerSurface.MODAL, surface(live = true, modal = true, panel = true))
    }

    // ---------------------------------------------------------------- Focus

    @Test
    fun `live focus always goes to the player image whatever the last control was`() {
        for (origin in listOf<BarControl?>(null) + BarControl.entries) {
            assertEquals(FocusTarget.Player, PlayerFocus.target(PlayerSurface.PLAYER, isLive = true, origin = origin))
            assertEquals(FocusTarget.Player, PlayerFocus.target(PlayerSurface.CONTROLS, isLive = true, origin = origin))
        }
    }

    @Test
    fun `visible controls take the focus on play and pause by default`() {
        assertEquals(
            FocusTarget.Control(BarControl.PLAY_PAUSE),
            PlayerFocus.target(PlayerSurface.CONTROLS, isLive = false, origin = null),
        )
    }

    @Test
    fun `focus goes back to the control that opened a panel`() {
        for (control in BarControl.entries) {
            assertEquals(
                FocusTarget.Control(control),
                PlayerFocus.target(PlayerSurface.CONTROLS, isLive = false, origin = control),
            )
        }
    }

    @Test
    fun `hidden controls give the focus back to the player image`() {
        assertEquals(FocusTarget.Player, PlayerFocus.target(PlayerSurface.PLAYER, isLive = false, origin = BarControl.AUDIO_SUBTITLES))
    }

    @Test
    fun `panels and modals place their own focus`() {
        for (live in listOf(true, false)) {
            assertEquals(FocusTarget.SelfManaged, PlayerFocus.target(PlayerSurface.PANEL, live, BarControl.AUDIO_SUBTITLES))
            assertEquals(FocusTarget.SelfManaged, PlayerFocus.target(PlayerSurface.MODAL, live, null))
        }
    }

    @Test
    fun `the four controls are exactly skip back, play pause, skip forward, audio and subtitles`() {
        // D13 : quatre boutons, inchangés ; la barre de progression (ticket #62) est l'élément focalisable au-dessus ;
        // épisode précédent / suivant (ticket #65) n'existent que pour une série.
        assertEquals(
            listOf(
                BarControl.SEEK_BAR, BarControl.PREVIOUS_EPISODE, BarControl.SKIP_BACK, BarControl.PLAY_PAUSE,
                BarControl.SKIP_FORWARD, BarControl.NEXT_EPISODE, BarControl.AUDIO_SUBTITLES,
            ),
            BarControl.entries.toList(),
        )
    }

    // ---------------------------------------------------------------- Barre et panneau

    @Test
    fun `closing the live channel list does not bring the banner back`() {
        val open = ControlsReducer.openPanel(ControlsState(), 1_000)
        val closed = ControlsReducer.closePanel(open, 2_000, keepBarVisible = false)
        assertFalse(closed.visible)
        assertFalse(closed.panelOpen)
    }

    @Test
    fun `closing a movie panel keeps the bar visible and restarts the delay`() {
        val open = ControlsReducer.openPanel(ControlsState(), 1_000)
        val closed = ControlsReducer.closePanel(open, 2_000)
        assertTrue(closed.visible)
        assertFalse(closed.panelOpen)
        assertEquals(2_000L + PlayerControlsPolicy.HIDE_DELAY_MS, ControlsReducer.hideDueAtMs(closed))
    }

    @Test
    fun `the bar is never hidden while a settings panel is open`() {
        val open = ControlsReducer.openPanel(ControlsReducer.interaction(ControlsState(), 0), 100)
        assertEquals(null, ControlsReducer.hideDueAtMs(open))
        assertTrue(ControlsReducer.tick(open, 10 * PlayerControlsPolicy.HIDE_DELAY_MS).visible)
    }
}

