package fr.swisaif.tayef.ui.common

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import fr.swisaif.tayef.ui.design.ContentCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** État de l'hôte : la liste, la cible de focus partagée des écrans et le jeton qui déclenche une demande de focus. */
private class RowState {
    val ids = mutableStateListOf("a", "b", "c", "d")
    val target = FocusTarget<String>()
    var token by mutableIntStateOf(0)
    var favorites by mutableStateOf(emptySet<String>())
    val taps = mutableListOf<String>()
}

/** Rangée de cartes réelles (design Tayef) dans une liste paresseuse, avec la cible de focus des écrans. */
@Composable
private fun RowHost(state: RowState) {
    // Comme les écrans : une demande de focus par événement (jeton), jamais à chaque recomposition.
    LaunchedEffect(state.token) {
        if (state.token > 0) state.target.request()
    }
    LazyRow {
        items(state.ids, key = { it }) { id ->
            ContentCard(
                title = id,
                image = null,
                isFavorite = id in state.favorites,
                onClick = { state.taps += id },
                modifier = Modifier.focusTargetFor(state.target, id).testTag(id),
            )
        }
    }
}

/**
 * Cible de focus des écrans (retour sur le contenu d'origine, voisin d'un élément retiré) avec les cartes réelles dans
 * une rangée paresseuse : le focus suit l'élément visé malgré les mises à jour de la liste, et ne bouge pas sans demande.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class FocusTargetUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val state = RowState()

    private fun start(focused: String) {
        state.target.key = focused
        state.token = 1
        rule.setContent { RowHost(state) }
        rule.waitForIdle()
        rule.onNodeWithTag(focused).assertIsFocused()
    }

    private fun press(key: Key) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    /** Ce que fait un écran : désigne la carte à focaliser, applique la mise à jour de la liste, puis demande le focus. */
    private fun requestOn(key: String, update: () -> Unit = {}) {
        rule.runOnUiThread {
            state.target.key = key
            update()
            state.token++
        }
        rule.waitForIdle()
    }

    @Test
    fun the_focus_returns_to_the_origin_card_after_a_menu_without_removal() {
        start("a")
        press(Key.DirectionRight)
        rule.onNodeWithTag("b").assertIsFocused()

        requestOn("a")

        rule.onNodeWithTag("a").assertIsFocused()
    }

    @Test
    fun a_removed_card_hands_the_focus_to_its_next_neighbour() {
        start("b")

        requestOn("c") { state.ids.remove("b") }

        assertEquals(listOf("a", "c", "d"), state.ids.toList())
        rule.onNodeWithTag("c").assertIsFocused()
    }

    @Test
    fun the_last_card_removed_hands_the_focus_to_the_previous_one() {
        start("d")

        requestOn("c") { state.ids.remove("d") }

        rule.onNodeWithTag("c").assertIsFocused()
    }

    @Test
    fun the_first_card_removed_hands_the_focus_to_the_next_one_not_to_the_end() {
        start("a")

        requestOn("b") { state.ids.remove("a") }

        rule.onNodeWithTag("b").assertIsFocused()
    }

    @Test
    fun a_list_update_without_a_request_never_steals_the_focus() {
        start("b")

        rule.runOnUiThread { state.ids.add(0, "z") }
        rule.waitForIdle()
        rule.runOnUiThread { state.ids.remove("d") }
        rule.waitForIdle()

        rule.onNodeWithTag("b").assertIsFocused()
        assertTrue(state.taps.isEmpty())
    }

    @Test
    fun toggling_the_favorite_state_updates_the_icon_and_never_moves_the_focus() {
        start("b")

        rule.runOnUiThread { state.favorites = setOf("b", "d") }
        rule.waitForIdle()
        rule.onAllNodes(hasContentDescription("Favori")).assertCountEquals(2)
        rule.onNodeWithTag("b").assertIsFocused()

        rule.runOnUiThread { state.favorites = setOf("d") }
        rule.waitForIdle()
        rule.onAllNodes(hasContentDescription("Favori")).assertCountEquals(1)
        rule.onNodeWithTag("b").assertIsFocused()
    }

    @Test
    fun ok_activates_the_card_that_holds_the_focus_exactly_once() {
        start("a")
        press(Key.DirectionRight)

        press(Key.DirectionCenter)

        assertEquals(listOf("b"), state.taps)
    }
}






