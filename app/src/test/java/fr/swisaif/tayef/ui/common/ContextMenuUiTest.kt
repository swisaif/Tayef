package fr.swisaif.tayef.ui.common

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.ui.design.DesignButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Menu contextuel de contenu : actions proposées selon l'état (historique, favori), focus à l'ouverture, garde contre
 * l'appui long qui a ouvert le menu, Retour sans modification. Composants réels, exécutés sur la JVM (Robolectric).
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class ContextMenuUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val selected = mutableListOf<String>()

    private val source = "fixture-source"
    private val movie = FavoriteItem(ContentType.MOVIE, "m1", "Film A", sourceId = source)
    private val historyKey = HistoryKey(source, ContentType.MOVIE, "m1")

    private fun actions() = listOf(
        ContextMenuAction("Retirer de l’historique", { selected += "history" }),
        ContextMenuAction("Ajouter aux favoris", { selected += "favorite" }),
        ContextMenuAction("Annuler", { selected += "cancel" }),
    )

    private fun tap(key: Key) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    private fun raw(action: Int, key: Key, repeat: Int) {
        rule.onRoot().performKeyPress(ComposeKeyEvent(AndroidKeyEvent(0L, 0L, action, key.nativeKeyCode, repeat)))
        rule.waitForIdle()
    }

    /** Active l'action d'un bouton du menu comme le fait la télécommande (action sémantique « clic » des composants TV). */
    private fun SemanticsNodeInteraction.activate() = performSemanticsAction(SemanticsActions.OnClick)

    // ------------------------------------------------------------ Contenu du menu (sans fenêtre)

    @Test
    fun the_first_action_has_the_focus_when_the_menu_opens() {
        rule.setContent { ContextMenuPanel("Film A", actions()) }
        rule.waitForIdle()

        rule.onNodeWithText("Retirer de l’historique").assertIsFocused()
        assertTrue("rien n'est activé à l'ouverture", selected.isEmpty())
    }

    @Test
    fun the_title_of_the_content_is_shown() {
        rule.setContent { ContextMenuPanel("Film A", actions()) }
        rule.waitForIdle()

        rule.onNodeWithText("Film A").assertExists()
    }

    @Test
    fun an_unguarded_button_would_click_at_the_release_of_the_press_that_opened_the_menu() {
        // Documente le risque : un bouton TV clique au relâchement, même sans avoir vu l'appui lui-même. C'est ce que la garde évite.
        var clicks = 0
        val seen = mutableListOf<KeyEventType>()
        rule.setContent {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocusWhenReady() }
            Box(Modifier.onPreviewKeyEvent { event -> seen += event.type; false }) {
                DesignButton("Premier", primary = false, onClick = { clicks++ }, modifier = Modifier.focusRequester(focus))
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Premier").assertIsFocused()

        raw(AndroidKeyEvent.ACTION_DOWN, Key.DirectionCenter, 2)
        raw(AndroidKeyEvent.ACTION_UP, Key.DirectionCenter, 0)

        // Compose ne livre un relâchement qu'après avoir vu l'appui ou une de ses répétitions : c'est le cas du menu ouvert
        // pendant un maintien (les répétitions arrivent dans sa fenêtre).
        assertEquals(listOf(KeyEventType.KeyDown, KeyEventType.KeyUp), seen)
        assertEquals("le relâchement active le bouton focalisé, sans appui préalable de ce bouton", 1, clicks)
    }

    @Test
    fun the_press_that_opened_the_menu_does_not_activate_its_first_action() {
        rule.setContent { ContextMenuPanel("Film A", actions()) }
        rule.waitForIdle()

        // La fenêtre s'ouvre alors que OK est encore enfoncé : répétitions, puis relâchement.
        raw(AndroidKeyEvent.ACTION_DOWN, Key.DirectionCenter, 2)
        raw(AndroidKeyEvent.ACTION_DOWN, Key.DirectionCenter, 3)
        raw(AndroidKeyEvent.ACTION_UP, Key.DirectionCenter, 0)

        assertTrue("l'appui long d'ouverture n'active aucune action", selected.isEmpty())
        rule.onNodeWithText("Retirer de l’historique").assertIsFocused()

        // Le vrai appui suivant active l'action focalisée, une seule fois.
        tap(Key.DirectionCenter)
        assertEquals(listOf("history"), selected)
    }

    @Test
    fun a_release_seen_before_the_menu_opened_does_not_swallow_the_next_real_press() {
        rule.setContent { ContextMenuPanel("Film A", actions()) }
        rule.waitForIdle()

        // OK a été relâché avant l'ouverture : la première touche reçue ici est un nouvel appui.
        tap(Key.DirectionCenter)

        assertEquals(listOf("history"), selected)
    }

    @Test
    fun the_d_pad_moves_between_actions_and_ok_activates_the_focused_one() {
        rule.setContent { ContextMenuPanel("Film A", actions()) }
        rule.waitForIdle()

        tap(Key.DirectionDown)
        rule.onNodeWithText("Ajouter aux favoris").assertIsFocused()
        tap(Key.DirectionCenter)
        tap(Key.DirectionDown)
        rule.onNodeWithText("Annuler").assertIsFocused()
        tap(Key.DirectionCenter)

        assertEquals(listOf("favorite", "cancel"), selected)
    }

    // ------------------------------------------------------------ Menu de contenu (fenêtre réelle)

    private class MenuHost {
        val state = ContentMenuState()
        val favorites = mutableListOf<Pair<FavoriteItem, Boolean>>()
        val removedFromHistory = mutableListOf<ContentMenuTarget>()
        val closed = mutableListOf<MenuOutcome>()
        val openedDetail = mutableListOf<ContentMenuTarget>()
    }

    private fun startMenu(
        host: MenuHost,
        favoriteKeys: Set<FavoriteKey> = emptySet(),
        history: Boolean = true,
        detail: Boolean = false,
    ) {
        rule.setContent {
            ContentContextMenu(
                state = host.state,
                favoriteKeys = favoriteKeys,
                onSetFavorite = { item, favorite -> host.favorites += item to favorite },
                onRemoveFromHistory = if (history) ({ target -> host.removedFromHistory += target }) else null,
                onOpenDetail = if (detail) ({ target -> host.openedDetail += target }) else null,
                onClosed = { _, outcome -> host.closed += outcome },
            )
        }
        rule.runOnUiThread { host.state.open(ContentMenuTarget(movie, if (history) historyKey else null)) }
        rule.waitForIdle()
    }

    @Test
    fun a_history_entry_that_is_not_a_favorite_offers_remove_add_and_cancel() {
        startMenu(MenuHost())

        rule.onNodeWithText("Retirer de l’historique").assertExists()
        rule.onNodeWithText("Ajouter aux favoris").assertExists()
        rule.onNodeWithText("Annuler").assertExists()
        rule.onNodeWithText("Retirer des favoris").assertDoesNotExist()
        rule.onNodeWithText("Retirer de l’historique").assertIsFocused()
    }

    @Test
    fun continue_watching_offers_the_detail_first_and_opening_it_closes_the_menu() {
        // Ticket #57 : OK sur la carte lance la lecture ; la fiche reste à un appui long.
        val host = MenuHost()
        startMenu(host, detail = true)

        rule.onNodeWithText("Voir la fiche").assertIsFocused()
        rule.onNodeWithText("Voir la fiche").activate()
        rule.waitForIdle()

        assertEquals(listOf(historyKey), host.openedDetail.map { it.history })
        assertTrue("rien d'autre de modifié", host.favorites.isEmpty() && host.removedFromHistory.isEmpty())
        assertEquals(listOf(MenuOutcome.CANCELLED), host.closed)
        assertNull(host.state.target)
    }

    @Test
    fun a_catalog_card_never_offers_the_detail_entry() {
        startMenu(MenuHost(), history = false, detail = true)

        rule.onNodeWithText("Voir la fiche").assertDoesNotExist()
    }

    @Test
    fun a_history_entry_that_is_a_favorite_offers_remove_from_favorites() {
        startMenu(MenuHost(), favoriteKeys = setOf(FavoriteKey(source, ContentType.MOVIE, "m1")))

        rule.onNodeWithText("Retirer des favoris").assertExists()
        rule.onNodeWithText("Ajouter aux favoris").assertDoesNotExist()
    }

    @Test
    fun a_catalog_card_offers_only_the_favorite_action_and_cancel() {
        startMenu(MenuHost(), history = false)

        rule.onNodeWithText("Retirer de l’historique").assertDoesNotExist()
        rule.onNodeWithText("Ajouter aux favoris").assertExists()
        rule.onNodeWithText("Annuler").assertExists()
        rule.onNodeWithText("Ajouter aux favoris").assertIsFocused()
    }

    @Test
    fun removing_from_the_history_closes_the_menu_and_reports_the_removal_only() {
        val host = MenuHost()
        startMenu(host)

        rule.onNodeWithText("Retirer de l’historique").activate()
        rule.waitForIdle()

        assertEquals(listOf(historyKey), host.removedFromHistory.map { it.history })
        assertTrue("aucun favori modifié", host.favorites.isEmpty())
        assertEquals(listOf(MenuOutcome.HISTORY_REMOVED), host.closed)
        assertNull("le menu est fermé", host.state.target)
        rule.onNodeWithText("Annuler").assertDoesNotExist()
    }

    @Test
    fun adding_a_favorite_reports_it_and_leaves_the_history_alone() {
        val host = MenuHost()
        startMenu(host)

        rule.onNodeWithText("Ajouter aux favoris").activate()
        rule.waitForIdle()

        assertEquals(listOf(movie to true), host.favorites)
        assertTrue(host.removedFromHistory.isEmpty())
        assertEquals(listOf(MenuOutcome.FAVORITE_ADDED), host.closed)
    }

    @Test
    fun removing_a_favorite_reports_it() {
        val host = MenuHost()
        startMenu(host, favoriteKeys = setOf(FavoriteKey(source, ContentType.MOVIE, "m1")), history = false)

        rule.onNodeWithText("Retirer des favoris").activate()
        rule.waitForIdle()

        assertEquals(listOf(movie to false), host.favorites)
        assertEquals(listOf(MenuOutcome.FAVORITE_REMOVED), host.closed)
    }

    @Test
    fun cancel_closes_the_menu_without_any_modification() {
        val host = MenuHost()
        startMenu(host)

        rule.onNodeWithText("Annuler").activate()
        rule.waitForIdle()

        assertTrue(host.favorites.isEmpty())
        assertTrue(host.removedFromHistory.isEmpty())
        assertEquals(listOf(MenuOutcome.CANCELLED), host.closed)
        assertNull(host.state.target)
    }

    @Suppress("DEPRECATION")
    @Test
    fun back_closes_the_menu_without_any_modification() {
        val host = MenuHost()
        startMenu(host)

        rule.runOnUiThread { ShadowDialog.getLatestDialog().onBackPressed() }
        rule.waitForIdle()

        assertTrue(host.favorites.isEmpty())
        assertTrue(host.removedFromHistory.isEmpty())
        assertEquals(listOf(MenuOutcome.CANCELLED), host.closed)
        assertNull(host.state.target)
    }

    @Test
    fun the_menu_never_opens_twice_for_the_repeats_of_one_key_hold() {
        val host = MenuHost()
        startMenu(host)

        val reopened = rule.runOnUiThread { host.state.open(ContentMenuTarget(movie.copy(id = "m2"), null)) }

        assertEquals("un menu est déjà ouvert : la répétition de touche est ignorée", false, reopened)
        assertEquals("m1", host.state.target?.favorite?.id)
    }
}








