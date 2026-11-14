package fr.swisaif.tayef.ui.common

import androidx.activity.ComponentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Clavier TV intégré (ticket #21) : chiffres toujours visibles, saisie, effacement, validation, focus initial. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class TvKeyboardUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var text by mutableStateOf("")
    private var searches = 0

    private fun start() {
        rule.setContent {
            val focus = remember { FocusRequester() }
            TvKeyboard(text = text, onTextChange = { text = it }, onSearch = { searches++ }, firstKeyFocus = focus)
            LaunchedEffect(Unit) { focus.requestFocus() }
        }
        rule.waitForIdle()
    }

    private fun press(label: String) {
        rule.onNodeWithContentDescription(label).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    @Test
    fun `the digit row is displayed without any extra key press`() {
        start()
        "1234567890".forEach { rule.onNodeWithText(it.toString()).assertIsDisplayed() }
    }

    @Test
    fun `the first letter has the initial focus`() {
        start()
        rule.onNodeWithContentDescription("a").assertIsFocused()
    }

    @Test
    fun `digits and letters are typed, backspace and clear edit the query`() {
        start()
        press("d"); press("u"); press("n"); press("e"); press("2")
        assertEquals("dune2", text)

        press("Effacer (appui long : le mot)")
        assertEquals("dune", text)

        press("Vider")
        assertEquals("", text)
    }

    @Test
    fun `the arabic layout keeps the digit row on top`() {
        start()
        press("Clavier arabe")

        rule.onNodeWithText("ض").assertIsDisplayed()
        "1234567890".forEach { rule.onNodeWithText(it.toString()).assertIsDisplayed() }
        press("ض")
        assertEquals("ض", text)
    }

    @Test
    fun `search validates the query`() {
        start()
        press("Rechercher")
        assertEquals(1, searches)
    }
}
