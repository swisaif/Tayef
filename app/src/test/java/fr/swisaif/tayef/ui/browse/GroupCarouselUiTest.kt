package fr.swisaif.tayef.ui.browse

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.catalog.Shortcut
import fr.swisaif.tayef.ui.common.LocalReducedMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Carrousel des groupes à la télécommande (tickets #4, #28). L'hôte reproduit l'écran réel : dès qu'un groupe est ouvert,
 * le carrousel disparaît et un bouton « Rechercher » prend le focus, comme la barre d'outils de `BrowseScreen`.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class GroupCarouselUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val shortcuts = listOf(GroupId.SERIES, GroupId.SERIES_ARABIC, GroupId.SERIES_NETFLIX).map { Shortcut(it, null) }
    private val opened = mutableListOf<GroupId>()
    private var searches = 0

    private fun start(reducedMotion: Boolean = false) {
        rule.setContent { CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
            var open by remember { mutableStateOf<GroupId?>(null) }
            val carouselFocus = remember { FocusRequester() }
            val searchFocus = remember { FocusRequester() }
            Column {
                if (open == null) {
                    GroupCarousel(
                        shortcuts = shortcuts,
                        current = GroupId.SERIES,
                        covers = emptyMap(),
                        onOpen = {
                            opened += it
                            open = it
                        },
                        focusRequester = carouselFocus,
                    )
                    LaunchedEffect(Unit) { carouselFocus.requestFocus() }
                } else {
                    Button(onClick = { searches++ }, modifier = Modifier.focusRequester(searchFocus)) { Text("Rechercher") }
                    LaunchedEffect(Unit) { searchFocus.requestFocus() }
                }
            }
        } }
        rule.waitForIdle()
    }

    private fun press(key: Key) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    @Test
    fun `ok on a card opens its group and never the search`() {
        start()

        press(Key.DirectionCenter)

        assertEquals(listOf(GroupId.SERIES), opened)
        assertEquals("le relâchement d'OK ne doit pas cliquer « Rechercher » (ticket #28)", 0, searches)
    }

    @Test
    fun `right then ok opens the next group`() {
        start()

        press(Key.DirectionRight)
        press(Key.DirectionCenter)

        assertEquals(listOf(GroupId.SERIES_ARABIC), opened)
        assertEquals(0, searches)
    }

    @Test
    fun `left from the first card wraps to the last one`() {
        start()

        press(Key.DirectionLeft)
        press(Key.DirectionCenter)

        assertEquals(listOf(GroupId.SERIES_NETFLIX), opened)
    }

    @Test
    fun `a release without a press on the carousel opens nothing`() {
        start()

        // Relâchement seul (événement Android brut : l'injecteur de touches refuse un relâchement sans appui).
        rule.onRoot().performKeyPress(ComposeKeyEvent(AndroidKeyEvent(0L, 0L, AndroidKeyEvent.ACTION_UP, Key.DirectionCenter.nativeKeyCode, 0)))
        rule.waitForIdle()

        assertTrue(opened.isEmpty())
    }

    @Test
    fun `with animations removed the carousel still navigates and opens instantly`() {
        start(reducedMotion = true)

        press(Key.DirectionRight)
        press(Key.DirectionCenter)

        assertEquals(listOf(GroupId.SERIES_ARABIC), opened)
        assertEquals(0, searches)
    }
}
