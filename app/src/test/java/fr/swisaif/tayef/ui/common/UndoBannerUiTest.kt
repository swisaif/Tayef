package fr.swisaif.tayef.ui.common

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Information « Retiré de l'historique · Annuler » : visible brièvement, une seule action d'annulation, disparaît d'elle-même,
 * ne prend le focus que sur demande. Composant réel, exécuté sur la JVM (Robolectric).
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class UndoBannerUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var offer by mutableStateOf<UndoOffer?>(null)
    private var undone = 0
    private var finished = 0

    @Composable
    private fun Host(takeFocus: Boolean) {
        UndoBanner(
            offer = offer,
            onFinished = {
                finished++
                offer = null
            },
            takeFocus = takeFocus,
        )
    }

    private fun show(message: String = "Retiré de l’historique") {
        offer = UndoOffer(message) { undone++ }
    }

    @Test
    fun nothing_is_shown_without_an_offer() {
        rule.setContent { Host(takeFocus = false) }
        rule.waitForIdle()

        rule.onNodeWithText("Annuler").assertDoesNotExist()
    }

    @Test
    fun the_message_and_the_cancel_action_are_shown() {
        rule.setContent { Host(takeFocus = false) }
        show()
        rule.waitForIdle()

        rule.onNodeWithText("Retiré de l’historique").assertExists()
        rule.onNodeWithText("Annuler").assertExists()
    }

    @Test
    fun cancel_runs_the_undo_once_and_hides_the_banner() {
        rule.setContent { Host(takeFocus = false) }
        show()
        rule.waitForIdle()

        rule.onNodeWithText("Annuler").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        assertEquals(1, undone)
        assertNull(offer)
        rule.onNodeWithText("Annuler").assertDoesNotExist()
    }

    @Test
    fun the_banner_hides_itself_after_a_short_delay_without_undoing() {
        rule.setContent { Host(takeFocus = false) }
        show()
        rule.waitForIdle()

        rule.mainClock.advanceTimeBy(UNDO_DURATION_MS - 1_000)
        rule.onNodeWithText("Annuler").assertExists()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()

        assertEquals(0, undone)
        assertEquals(1, finished)
        rule.onNodeWithText("Annuler").assertDoesNotExist()
    }

    @Test
    fun the_banner_keeps_the_focus_where_it_was_unless_asked_to_take_it() {
        rule.setContent { Host(takeFocus = false) }
        show()
        rule.waitForIdle()

        rule.onNodeWithText("Annuler").assertIsNotFocused()
    }

    @Test
    fun the_banner_takes_the_focus_when_the_list_became_empty() {
        rule.setContent { Host(takeFocus = true) }
        show()
        rule.waitForIdle()

        rule.onNodeWithText("Annuler").assertIsFocused()
    }
}



