package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerBackPolicyTest {

    private fun step(
        error: Boolean = false,
        nextCard: Boolean = false,
        subPage: Boolean = false,
        panel: Boolean = false,
        bar: Boolean = false,
    ) = PlayerBackPolicy.resolve(
        errorOpen = error,
        nextCardOpen = nextCard,
        settingsSubPageOpen = subPage,
        panelOpen = panel,
        barVisible = bar,
    )

    @Test
    fun `back closes an open panel in a single step`() {
        assertEquals(PlayerBackStep.CLOSE_PANEL, step(panel = true))
    }

    @Test
    fun `back closes the panel even when the bar state is stale`() {
        // Un panneau à l'écran : Retour n'est jamais sans effet, quel que soit l'état de la barre.
        assertEquals(PlayerBackStep.CLOSE_PANEL, step(panel = true, bar = false))
        assertEquals(PlayerBackStep.CLOSE_PANEL, step(panel = true, bar = true))
    }

    @Test
    fun `back goes from a settings page to the settings menu before closing the panel`() {
        assertEquals(PlayerBackStep.SETTINGS_TO_HUB, step(subPage = true, panel = true, bar = true))
    }

    @Test
    fun `back hides the bar when no panel is open`() {
        assertEquals(PlayerBackStep.HIDE_BAR, step(bar = true))
    }

    @Test
    fun `back leaves the player only when nothing is left to close`() {
        assertEquals(PlayerBackStep.EXIT_PLAYER, step())
    }

    @Test
    fun `back dismisses the next episode card before anything else`() {
        assertEquals(PlayerBackStep.DISMISS_NEXT_CARD, step(nextCard = true, panel = true, bar = true))
    }

    @Test
    fun `back leaves the player at once on a playback error`() {
        assertEquals(PlayerBackStep.EXIT_PLAYER, step(error = true, panel = true, bar = true))
    }

    @Test
    fun `every step closes one level only`() {
        // Un appui = une étape : depuis un panneau de réglages ouvert, trois appuis (page, menu, barre) puis la sortie.
        var subPage = true
        var panel = true
        var bar = true
        val steps = buildList {
            repeat(4) {
                val next = step(subPage = subPage, panel = panel, bar = bar)
                add(next)
                when (next) {
                    PlayerBackStep.SETTINGS_TO_HUB -> subPage = false
                    PlayerBackStep.CLOSE_PANEL -> panel = false
                    PlayerBackStep.HIDE_BAR -> bar = false
                    else -> Unit
                }
            }
        }
        assertEquals(
            listOf(
                PlayerBackStep.SETTINGS_TO_HUB,
                PlayerBackStep.CLOSE_PANEL,
                PlayerBackStep.HIDE_BAR,
                PlayerBackStep.EXIT_PLAYER,
            ),
            steps,
        )
    }
}

