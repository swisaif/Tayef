package fr.swisaif.tayef.ui.common

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Garde du focus d'ouverture (ticket #47). L'hôte reproduit l'écran réel : la barre du haut (« Rechercher ») reçoit le focus
 * par défaut, comme le fait Compose quand l'élément focalisé disparaît, et la cible n'apparaît qu'une fois prête.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class OpeningFocusUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val opening = OpeningFocus()
    private val searchFocus = FocusRequester()
    private val targetFocus = FocusRequester()
    private var ready by mutableStateOf(false)
    private var outcome: OpeningOutcome? = null

    private fun start(windowMs: Long = 6_000) {
        rule.setContent {
            Column(Modifier.trackUserKeys(opening)) {
                Button(onClick = {}, modifier = Modifier.focusRequester(searchFocus).testTag("search")) { Text("Rechercher") }
                Box(Modifier.openingTarget(opening)) {
                    if (ready) {
                        Button(onClick = {}, modifier = Modifier.focusRequester(targetFocus).testTag("target")) { Text("Contenu") }
                    }
                }
            }
            // Focus par défaut de Compose : le premier élément focalisable, la barre du haut.
            LaunchedEffect(Unit) { searchFocus.requestFocus() }
            LaunchedEffect(Unit) { outcome = opening.hold(windowMs, ready = { ready }, request = { targetFocus.requestFocus() }) }
        }
        rule.waitForIdle()
    }

    private fun press(key: Key) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    @Test
    fun `the focus leaves the top bar for the target as soon as it is ready`() {
        start()
        rule.onNodeWithTag("search").assertIsFocused()

        ready = true
        rule.waitForIdle()

        rule.onNodeWithTag("target").assertIsFocused()
        rule.onNodeWithTag("search").assertIsNotFocused()
    }

    @Test
    fun `a focus that falls back to the top bar after the placement is brought back`() {
        ready = true
        start()
        rule.onNodeWithTag("target").assertIsFocused()

        rule.runOnIdle { searchFocus.requestFocus() }
        rule.waitForIdle()

        rule.onNodeWithTag("target").assertIsFocused()
    }

    @Test
    fun `once the user has pressed a key the focus is never moved again`() {
        start()
        rule.onNodeWithTag("search").assertIsFocused()

        press(Key.DirectionLeft)
        ready = true
        rule.waitForIdle()

        rule.onNodeWithTag("search").assertIsFocused()
        rule.onNodeWithTag("target").assertIsNotFocused()
        assertEquals(OpeningOutcome.USER_MOVED, outcome)
    }

    @Test
    fun `the guard ends not focused when the target never becomes ready`() {
        start(windowMs = 1_000)

        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()

        assertEquals(OpeningOutcome.NOT_FOCUSED, outcome)
        rule.onNodeWithTag("search").assertIsFocused()
    }

    @Test
    fun `the guard ends focused when the window elapses with the focus on the target`() {
        ready = true
        start(windowMs = 1_000)

        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()

        assertEquals(OpeningOutcome.FOCUSED, outcome)
        rule.onNodeWithTag("target").assertIsFocused()
    }

    @Test
    fun `after the window the guard no longer moves the focus`() {
        start(windowMs = 1_000)
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()

        ready = true
        rule.waitForIdle()

        rule.onNodeWithTag("search").assertIsFocused()
        rule.onNodeWithTag("target").assertIsNotFocused()
    }
}

