package fr.swisaif.tayef.ui.common

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Pavé du code PIN (ticket #86) : tout au pavé à l'écran, 4ᵉ chiffre envoyé, « Effacer », message d'erreur. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class PinPadUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the keypad types four digits, erase removes one and the fourth sends the code`() {
        val sent = mutableListOf<String>()
        var dismissed = 0
        compose.setContent {
            TayefTheme { PinPadContent("Code parental", "Code incorrect", onSubmit = { sent += it }, onDismiss = { dismissed++ }) }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Code incorrect").assertExists()
        compose.onNodeWithText("1").assertIsFocused()
        fun press(label: String) = compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick)
        press("1"); press("2"); press("9"); press("Effacer"); press("3"); press("4")
        press("Annuler")

        assertEquals(listOf("1234"), sent)
        assertEquals(1, dismissed)
    }
}
