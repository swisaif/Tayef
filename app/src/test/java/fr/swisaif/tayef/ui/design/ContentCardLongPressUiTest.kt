package fr.swisaif.tayef.ui.design

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import fr.swisaif.tayef.ui.common.requestFocusWhenReady
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Compteurs d'un hôte de carte : combien de fois chaque geste a été reçu. */
private class Taps {
    var clicks = 0
    var longPresses = 0
}

@Composable
private fun CardHost(taps: Taps, withLongPress: Boolean = true, isFavorite: Boolean = false) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusWhenReady() }
    Column {
        ContentCard(
            title = "Film A",
            image = null,
            onClick = { taps.clicks++ },
            onLongClick = if (withLongPress) ({ taps.longPresses++ }) else null,
            isFavorite = isFavorite,
            modifier = Modifier.focusRequester(focus).testTag("card"),
        )
    }
}

/**
 * Appui court et appui long sur une carte de contenu (composant réel du design Tayef, mécanisme `onLongClick` de
 * tv-material) : l'appui court garde son comportement, l'appui long est détecté une seule fois par maintien et ne
 * déclenche pas l'appui court au relâchement. Exécuté sur la JVM (Robolectric), sans appareil.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class ContentCardLongPressUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val taps = Taps()

    private fun start(withLongPress: Boolean = true) {
        rule.setContent { CardHost(taps, withLongPress) }
        rule.waitForIdle()
        rule.onNodeWithTag("card").assertIsFocused()
    }

    private fun tap(key: Key = Key.DirectionCenter) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    /** Appui maintenu : l'appui, [repeats] répétitions (`repeatCount` 1, 2, 3…), puis le relâchement. */
    private fun hold(key: Key = Key.DirectionCenter, repeats: Int) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        for (count in 1..repeats) {
            rule.onRoot().performKeyPress(ComposeKeyEvent(AndroidKeyEvent(0L, 0L, AndroidKeyEvent.ACTION_DOWN, key.nativeKeyCode, count)))
            rule.waitForIdle()
        }
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    @Test
    fun a_short_press_clicks_once_and_never_long_presses() {
        start()

        tap()

        assertEquals(1, taps.clicks)
        assertEquals(0, taps.longPresses)
    }

    @Test
    fun a_long_press_is_detected_once_and_the_release_does_not_click() {
        start()

        hold(repeats = 8)

        assertEquals("une seule détection par maintien, malgré les répétitions", 1, taps.longPresses)
        assertEquals("le relâchement après un appui long ne déclenche pas l'appui court", 0, taps.clicks)
    }

    @Test
    fun the_short_press_after_a_long_press_works_normally() {
        start()

        hold(repeats = 3)
        tap()

        assertEquals(1, taps.longPresses)
        assertEquals("le premier appui court après un appui long est bien pris en compte", 1, taps.clicks)
    }

    @Test
    fun two_successive_long_presses_are_two_detections() {
        start()

        hold(repeats = 3)
        hold(repeats = 3)

        assertEquals(2, taps.longPresses)
        assertEquals(0, taps.clicks)
    }

    @Test
    fun the_other_confirm_keys_behave_the_same() {
        start()

        tap(Key.Enter)
        hold(Key.NumPadEnter, repeats = 2)

        assertEquals(1, taps.clicks)
        assertEquals(1, taps.longPresses)
    }

    @Test
    fun a_card_without_a_long_press_action_keeps_its_usual_behaviour() {
        start(withLongPress = false)

        hold(repeats = 4)

        assertEquals("sans menu, un maintien reste un appui court (comportement existant)", 1, taps.clicks)
        assertEquals(0, taps.longPresses)
    }

    @Test
    fun a_favorite_card_announces_its_favorite_state() {
        rule.setContent { CardHost(taps, isFavorite = true) }
        rule.waitForIdle()

        rule.onNodeWithTag("card").assertIsFocused()
        // L'icône est un badge distinct des indicateurs de visionnage : il porte sa propre description.
        rule.onNode(hasContentDescription("Favori")).assertExists()
    }
}



