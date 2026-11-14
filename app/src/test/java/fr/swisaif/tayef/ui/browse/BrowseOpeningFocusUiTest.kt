package fr.swisaif.tayef.ui.browse

import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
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
import fr.swisaif.tayef.ui.common.OpeningFocus
import fr.swisaif.tayef.ui.common.openingTarget
import fr.swisaif.tayef.ui.common.trackUserKeys
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Focus d'ouverture de l'écran des groupes (ticket #47) : le carrousel à l'ouverture d'une section, le premier contenu à
 * l'ouverture d'une sous-catégorie, « Filtres » si elle est vide, jamais « Rechercher » tant que l'utilisateur n'a rien
 * touché. L'hôte reproduit la structure de `BrowseScreen` : barre du haut, puis le carrousel ou « Filtres » et le contenu.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class BrowseOpeningFocusUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val opening = OpeningFocus()
    private val searchFocus = FocusRequester()
    private val carouselFocus = FocusRequester()
    private val contentFocus = FocusRequester()
    private val filtersFocus = FocusRequester()

    private var groupsMode by mutableStateOf(true)
    private var shortcutsReady by mutableStateOf(false)
    private var content by mutableStateOf(ContentReadiness.LOADING)

    private fun start() {
        rule.setContent {
            BrowseOpeningFocus(
                opening = opening,
                groupsMode = groupsMode,
                carouselReady = { shortcutsReady },
                content = { content },
                carouselFocus = carouselFocus,
                contentFocus = contentFocus,
                filtersFocus = filtersFocus,
            )
            Column(Modifier.trackUserKeys(opening)) {
                Button(onClick = {}, modifier = Modifier.focusRequester(searchFocus).testTag("search")) { Text("Rechercher") }
                if (groupsMode) {
                    Box(Modifier.openingTarget(opening)) {
                        if (shortcutsReady) {
                            Box(Modifier.testTag("carousel").focusRequester(carouselFocus).focusable()) { Text("Carrousel") }
                        }
                    }
                } else {
                    Button(
                        onClick = {},
                        modifier = Modifier.focusRequester(filtersFocus).openingTarget(opening, OPENING_SLOT_FILTERS).testTag("filters"),
                    ) { Text("Filtres") }
                    Box(Modifier.openingTarget(opening)) {
                        if (content == ContentReadiness.LOADED) {
                            Button(onClick = {}, modifier = Modifier.focusRequester(contentFocus).testTag("content")) { Text("Premier contenu") }
                        }
                    }
                }
            }
            // Focus par défaut de Compose, quand l'élément focalisé disparaît : le premier focalisable, « Rechercher ».
            LaunchedEffect(Unit) { searchFocus.requestFocus() }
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
    fun `opening a section puts the focus on the carousel once its shortcuts are shown`() {
        start()
        rule.onNodeWithTag("search").assertIsFocused()

        shortcutsReady = true
        rule.waitForIdle()

        rule.onNodeWithTag("carousel").assertIsFocused()
    }

    @Test
    fun `a section whose shortcuts are already there opens on the carousel`() {
        shortcutsReady = true

        start()

        rule.onNodeWithTag("carousel").assertIsFocused()
    }

    @Test
    fun `the carousel takes the focus back when it falls to the top bar after the opening`() {
        shortcutsReady = true
        start()

        rule.runOnIdle { searchFocus.requestFocus() }
        rule.waitForIdle()

        rule.onNodeWithTag("carousel").assertIsFocused()
    }

    @Test
    fun `opening a category puts the focus on its first content once loaded`() {
        groupsMode = false
        start()
        rule.onNodeWithTag("search").assertIsFocused()

        content = ContentReadiness.LOADED
        rule.waitForIdle()

        rule.onNodeWithTag("content").assertIsFocused()
        rule.onNodeWithTag("filters").assertIsNotFocused()
    }

    @Test
    fun `a list replaced after the opening gives the focus to the new first content`() {
        // La liste de l'ancien groupe est affichée, le focus lui est donné, puis elle est remplacée par celle du groupe ouvert :
        // l'élément focalisé disparaît et le focus retombe sur « Rechercher ».
        groupsMode = false
        content = ContentReadiness.LOADED
        start()
        rule.onNodeWithTag("content").assertIsFocused()

        content = ContentReadiness.LOADING
        rule.waitForIdle()
        rule.runOnIdle { searchFocus.requestFocus() }
        content = ContentReadiness.LOADED
        rule.waitForIdle()

        rule.onNodeWithTag("content").assertIsFocused()
    }

    @Test
    fun `an empty category puts the focus on the filters button`() {
        groupsMode = false
        start()

        content = ContentReadiness.EMPTY
        rule.waitForIdle()

        rule.onNodeWithTag("filters").assertIsFocused()
    }

    @Test
    fun `a content still loading never takes the focus away from the top bar`() {
        groupsMode = false
        start()

        rule.waitForIdle()

        rule.onNodeWithTag("search").assertIsFocused()
    }

    @Test
    fun `back to the carousel from the contents places the focus on the carousel again`() {
        groupsMode = false
        content = ContentReadiness.LOADED
        start()
        rule.onNodeWithTag("content").assertIsFocused()

        groupsMode = true
        shortcutsReady = true
        rule.waitForIdle()
        // L'élément focalisé a disparu avec le contenu : Compose replace le focus sur la barre du haut.
        rule.runOnIdle { searchFocus.requestFocus() }
        rule.waitForIdle()

        rule.onNodeWithTag("carousel").assertIsFocused()
    }

    @Test
    fun `the user keeps the focus once a key has been pressed`() {
        start()
        press(Key.DirectionLeft)

        shortcutsReady = true
        rule.waitForIdle()

        rule.onNodeWithTag("search").assertIsFocused()
        rule.onNodeWithTag("carousel").assertIsNotFocused()
    }
}

