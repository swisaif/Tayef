package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Barre de contrôles du lecteur minimaliste (D13) : masquée par défaut, réaffichée par toute interaction, masquée
 * seulement après 5 s d'inactivité, jamais avec un panneau ouvert ni pendant un déplacement ; Retour : panneau, barre,
 * puis sortie.
 */
class PlayerControlsPolicyTest {

    private val delay = PlayerControlsPolicy.HIDE_DELAY_MS

    private fun shownAt(nowMs: Long) = ControlsReducer.interaction(ControlsState(), nowMs)

    // ---------------------------------------------------------------- Constante et état initial

    @Test
    fun `hide delay is exactly 5 seconds`() {
        assertEquals(5_000L, PlayerControlsPolicy.HIDE_DELAY_MS)
    }

    @Test
    fun `bar is hidden by default`() {
        val state = ControlsState()
        assertFalse(state.visible)
        assertFalse(state.panelOpen)
        assertFalse(state.scrubbing)
    }

    // ---------------------------------------------------------------- Interaction

    @Test
    fun `any interaction shows the bar and records its time`() {
        val state = ControlsReducer.interaction(ControlsState(), 12_345)
        assertTrue(state.visible)
        assertEquals(12_345L, state.lastInteractionAtMs)
    }

    @Test
    fun `interaction keeps an open panel open`() {
        val state = ControlsReducer.interaction(ControlsReducer.openPanel(ControlsState(), 1_000), 2_000)
        assertTrue(state.panelOpen)
        assertEquals(2_000L, state.lastInteractionAtMs)
    }

    // ---------------------------------------------------------------- Masquage automatique

    @Test
    fun `tick keeps the bar visible at 4999 ms and hides it at exactly 5000 ms`() {
        val shown = shownAt(10_000)

        assertTrue(ControlsReducer.tick(shown, 10_000 + 4_999).visible)
        assertFalse(ControlsReducer.tick(shown, 10_000 + 5_000).visible)
    }

    @Test
    fun `tick keeps the bar hidden long after the delay`() {
        val shown = shownAt(10_000)
        assertFalse(ControlsReducer.tick(shown, 10_000 + 60_000).visible)
    }

    @Test
    fun `tick right after the interaction changes nothing`() {
        val shown = shownAt(10_000)
        assertEquals(shown, ControlsReducer.tick(shown, 10_000))
        assertEquals(shown, ControlsReducer.tick(shown, 10_001))
    }

    @Test
    fun `each interaction restarts the delay`() {
        val first = shownAt(1_000)
        val second = ControlsReducer.interaction(first, 4_000)

        // 1 000 + 5 000 = 6 000 : sans la seconde interaction la barre serait masquée ici.
        assertTrue(ControlsReducer.tick(second, 6_000).visible)
        assertTrue(ControlsReducer.tick(second, 8_999).visible)
        assertFalse(ControlsReducer.tick(second, 9_000).visible)
    }

    @Test
    fun `tick on a hidden bar changes nothing`() {
        val hidden = ControlsState()
        assertEquals(hidden, ControlsReducer.tick(hidden, 1_000_000))
    }

    @Test
    fun `tick never hides the bar while the clock went backwards`() {
        val shown = shownAt(100_000)
        assertTrue(ControlsReducer.tick(shown, 50_000).visible)
    }

    @Test
    fun `tick honors a custom delay`() {
        val shown = shownAt(0)
        assertTrue(ControlsReducer.tick(shown, 1_999, hideDelayMs = 2_000).visible)
        assertFalse(ControlsReducer.tick(shown, 2_000, hideDelayMs = 2_000).visible)
    }

    // ---------------------------------------------------------------- Panneau ouvert

    @Test
    fun `opening a panel shows the bar and marks the panel open`() {
        val state = ControlsReducer.openPanel(ControlsState(), 3_000)
        assertTrue(state.visible)
        assertTrue(state.panelOpen)
        assertEquals(3_000L, state.lastInteractionAtMs)
    }

    @Test
    fun `bar is never hidden while a panel is open`() {
        val open = ControlsReducer.openPanel(ControlsState(), 1_000)

        assertTrue(ControlsReducer.tick(open, 1_000 + delay).visible)
        assertTrue(ControlsReducer.tick(open, 1_000 + 10 * delay).visible)
        assertTrue(ControlsReducer.tick(open, 1_000 + 1_000_000).visible)
        assertNull(ControlsReducer.hideDueAtMs(open))
    }

    @Test
    fun `hide is ignored while a panel is open`() {
        val open = ControlsReducer.openPanel(ControlsState(), 1_000)
        assertEquals(open, ControlsReducer.hide(open))
    }

    @Test
    fun `closing the panel restarts the delay`() {
        val open = ControlsReducer.openPanel(ControlsState(), 1_000)
        val closed = ControlsReducer.closePanel(open, 30_000)

        assertFalse(closed.panelOpen)
        assertTrue(closed.visible)
        assertEquals(30_000L, closed.lastInteractionAtMs)
        assertTrue(ControlsReducer.tick(closed, 34_999).visible)
        assertFalse(ControlsReducer.tick(closed, 35_000).visible)
    }

    // ---------------------------------------------------------------- Déplacement (scrubbing)

    @Test
    fun `scrubbing shows the bar`() {
        val state = ControlsReducer.scrub(ControlsState(), active = true, nowMs = 2_000)
        assertTrue(state.visible)
        assertTrue(state.scrubbing)
    }

    @Test
    fun `bar is never hidden while scrubbing`() {
        val scrubbing = ControlsReducer.scrub(ControlsState(), active = true, nowMs = 1_000)

        assertTrue(ControlsReducer.tick(scrubbing, 1_000 + delay).visible)
        assertTrue(ControlsReducer.tick(scrubbing, 1_000 + 60_000).visible)
        assertNull(ControlsReducer.hideDueAtMs(scrubbing))
    }

    @Test
    fun `end of scrubbing restarts the delay`() {
        val scrubbing = ControlsReducer.scrub(ControlsState(), active = true, nowMs = 1_000)
        val done = ControlsReducer.scrub(scrubbing, active = false, nowMs = 20_000)

        assertFalse(done.scrubbing)
        assertTrue(ControlsReducer.tick(done, 24_999).visible)
        assertFalse(ControlsReducer.tick(done, 25_000).visible)
    }

    @Test
    fun `an explicit hide clears the scrubbing flag`() {
        val scrubbing = ControlsReducer.scrub(ControlsState(), active = true, nowMs = 1_000)
        val hidden = ControlsReducer.hide(scrubbing)
        assertFalse(hidden.visible)
        assertFalse(hidden.scrubbing)
    }

    // ---------------------------------------------------------------- hide / hideDueAtMs

    @Test
    fun `hide hides a visible bar when no panel is open`() {
        val hidden = ControlsReducer.hide(shownAt(1_000))
        assertFalse(hidden.visible)
    }

    @Test
    fun `hide due time is the last interaction plus the delay`() {
        assertEquals(1_000 + delay, ControlsReducer.hideDueAtMs(shownAt(1_000)))
        assertEquals(1_500L, ControlsReducer.hideDueAtMs(shownAt(1_000), hideDelayMs = 500))
    }

    @Test
    fun `no hide due time for a hidden bar`() {
        assertNull(ControlsReducer.hideDueAtMs(ControlsState()))
    }

    // ---------------------------------------------------------------- Retour

    @Test
    fun `back closes the panel first`() {
        val open = ControlsReducer.openPanel(ControlsState(), 1_000)
        assertEquals(BackOutcome.CLOSE_PANEL, ControlsReducer.backOutcome(open))
    }

    @Test
    fun `back closes the panel even while scrubbing`() {
        val state = ControlsReducer.openPanel(ControlsReducer.scrub(ControlsState(), true, 1_000), 2_000)
        assertEquals(BackOutcome.CLOSE_PANEL, ControlsReducer.backOutcome(state))
    }

    @Test
    fun `back hides the bar when it is visible and no panel is open`() {
        assertEquals(BackOutcome.HIDE_BAR, ControlsReducer.backOutcome(shownAt(1_000)))
    }

    @Test
    fun `back exits the player when the bar is hidden`() {
        assertEquals(BackOutcome.EXIT_PLAYER, ControlsReducer.backOutcome(ControlsState()))
    }

    @Test
    fun `applyBack from a panel closes it, keeps the bar and restarts the delay`() {
        val open = ControlsReducer.openPanel(ControlsState(), 1_000)
        val after = ControlsReducer.applyBack(open, 9_000)

        assertFalse(after.panelOpen)
        assertTrue(after.visible)
        assertEquals(9_000L, after.lastInteractionAtMs)
    }

    @Test
    fun `applyBack on a visible bar hides it`() {
        val after = ControlsReducer.applyBack(shownAt(1_000), 2_000)
        assertFalse(after.visible)
    }

    @Test
    fun `applyBack on a hidden bar leaves the state unchanged`() {
        val hidden = ControlsState()
        assertSame(hidden, ControlsReducer.applyBack(hidden, 2_000))
    }

    @Test
    fun `three consecutive back presses go panel, bar, exit`() {
        var state = ControlsReducer.openPanel(ControlsState(), 1_000)

        assertEquals(BackOutcome.CLOSE_PANEL, ControlsReducer.backOutcome(state))
        state = ControlsReducer.applyBack(state, 2_000)

        assertEquals(BackOutcome.HIDE_BAR, ControlsReducer.backOutcome(state))
        state = ControlsReducer.applyBack(state, 3_000)

        assertEquals(BackOutcome.EXIT_PLAYER, ControlsReducer.backOutcome(state))
        assertEquals(state, ControlsReducer.applyBack(state, 4_000))
    }
}
