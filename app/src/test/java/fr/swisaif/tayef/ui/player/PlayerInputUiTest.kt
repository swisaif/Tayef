package fr.swisaif.tayef.ui.player

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.LayoutDirection
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.player.BarControl
import fr.swisaif.tayef.domain.player.ControlsReducer
import fr.swisaif.tayef.domain.player.PlayerControlsPolicy
import fr.swisaif.tayef.domain.player.QualityLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

/**
 * Non-régression des touches de télécommande et du focus du lecteur, exécutée sur la JVM (Robolectric + Compose) avec
 * l'état, les entrées de touches et les composants réels du lecteur ([PlayerInputHarness]) : seul ExoPlayer est absent.
 *
 * Chaque appui est rejoué comme sur une télécommande : appui, images de composition, puis relâchement.
 * Ces tests ne remplacent pas la validation sur la Xiaomi Box (rendu, timing réel de la télécommande, Home).
 */
@OptIn(ExperimentalTestApi::class)
abstract class PlayerInputUiTestBase {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    protected lateinit var state: PlayerHarnessState

    private val chrome get() = state.chrome

    protected fun start(
        live: Boolean,
        levels: List<QualityLevel> = emptyList(),
        channels: Int = 6,
        startIndex: Int = 2,
    ): PlayerHarnessState {
        val s = PlayerHarnessState(live, channels, startIndex)
        state = s
        rule.setContent { PlayerInputHarness(s, levels) }
        rule.waitForIdle()
        return s
    }

    // ---------------------------------------------------------------- Télécommande

    /** Appui complet : appui, composition, relâchement (les touches maintenues sont rejouées par [hold]). */
    private fun tap(key: Key) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    /**
     * Appui prolongé comme sur une télécommande : l'appui, [repeats] répétitions (`repeatCount` croissant, chacune suivie
     * d'une composition), puis le relâchement. L'injecteur de touches de Compose refuse deux appuis sans relâchement :
     * les répétitions sont donc envoyées comme des événements Android complets.
     */
    private fun hold(key: Key, repeats: Int) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        for (count in 1..repeats) {
            val repeat = AndroidKeyEvent(0L, 0L, AndroidKeyEvent.ACTION_DOWN, key.nativeKeyCode, count)
            rule.onRoot().performKeyPress(ComposeKeyEvent(repeat))
            rule.waitForIdle()
        }
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    private fun ok() = tap(Key.DirectionCenter)

    /**
     * Appui maintenu qui ouvre un menu dans sa propre fenêtre : deux racines existent alors (`onRoot()` échouerait) ; tous les
     * événements, du premier appui au relâchement, sont des événements Android envoyés à la première racine.
     */
    private fun holdWithMenu(key: Key, repeats: Int) {
        fun send(action: Int, count: Int) {
            rule.onAllNodes(isRoot()).onFirst().performKeyPress(ComposeKeyEvent(AndroidKeyEvent(0L, 0L, action, key.nativeKeyCode, count)))
            rule.waitForIdle()
        }
        send(AndroidKeyEvent.ACTION_DOWN, 0)
        for (count in 1..repeats) send(AndroidKeyEvent.ACTION_DOWN, count)
        send(AndroidKeyEvent.ACTION_UP, 0)
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    /**
     * Retour comme sur la télécommande : appui, [repeats] répétitions, relâchement, envoyés à l'activité (chemin réel :
     * hiérarchie Compose d'abord, puis `onKeyDown` / `onKeyUp` de l'activité qui déclenche le gestionnaire système).
     * [keyCode] vaut `KEYCODE_ESCAPE` pour une touche Exit.
     */
    private fun backKey(repeats: Int = 0, keyCode: Int = AndroidKeyEvent.KEYCODE_BACK) {
        fun send(action: Int, count: Int) {
            rule.runOnUiThread {
                val now = SystemClock.uptimeMillis()
                rule.activity.dispatchKeyEvent(AndroidKeyEvent(now, now, action, keyCode, count))
            }
            rule.waitForIdle()
        }
        send(AndroidKeyEvent.ACTION_DOWN, 0)
        for (count in 1..repeats) send(AndroidKeyEvent.ACTION_DOWN, count)
        send(AndroidKeyEvent.ACTION_UP, 0)
    }

    private fun str(id: Int, vararg args: Any) = rule.activity.getString(id, *args)

    private fun channel(n: Int) = str(R.string.player_live_title, n, "Chaîne $n")

    private fun selects() = state.log.filter { it.startsWith("select:") }

    private fun assertRootFocused() = rule.onNodeWithTag("root").assertIsFocused()

    private fun assertChannelFocused(n: Int) = rule.onNodeWithText(channel(n)).assertIsFocused()

    private fun playPause() = rule.onNodeWithContentDescription(str(R.string.player_pause))

    private fun audioButton() = rule.onNodeWithText(str(R.string.player_audio_subtitles))

    private fun skipForwardButton() = rule.onNodeWithText(str(R.string.player_skip_forward_label, 30))

    private fun skipBackButton() = rule.onNodeWithText(str(R.string.player_skip_back_label, 10))

    // ================================================================ 1. Direct

    @Test
    fun live_ok_opens_the_channel_list_with_the_focus_on_the_current_channel() {
        start(live = true)
        assertRootFocused()

        ok()

        assertEquals(1, state.count("action:OPEN_CHANNELS"))
        assertEquals(PlayerPanel.Channels, chrome.panel)
        assertChannelFocused(3)
        assertEquals("l'appui qui ouvre la liste ne doit rien sélectionner", emptyList<String>(), selects())
    }

    @Test
    fun live_ok_opens_the_list_even_after_the_banner_was_shown() {
        start(live = true)
        tap(Key.DirectionRight) // affiche la bannière
        assertTrue(chrome.controls.visible)
        assertRootFocused()

        ok()

        assertEquals(PlayerPanel.Channels, chrome.panel)
        assertChannelFocused(3)
        assertEquals(emptyList<String>(), selects())
    }

    @Test
    fun live_ok_opens_the_list_after_a_list_was_closed_and_the_player_regained_control() {
        start(live = true)
        ok()
        back()
        assertNull(chrome.panel)
        assertRootFocused()

        ok()

        assertEquals(PlayerPanel.Channels, chrome.panel)
        assertEquals(2, state.count("action:OPEN_CHANNELS"))
    }

    @Test
    fun live_has_no_play_pause_or_stop_button() {
        start(live = true)
        tap(Key.DirectionRight)
        assertTrue(chrome.controls.visible)

        rule.onAllNodesWithContentDescription(str(R.string.player_pause)).assertCountEquals(0)
        rule.onAllNodesWithContentDescription(str(R.string.player_play)).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.player_audio_subtitles)).assertCountEquals(0)
        assertRootFocused()
    }

    @Test
    fun live_the_banner_never_keeps_the_focus_or_consumes_ok() {
        start(live = true)
        tap(Key.DirectionRight)
        assertRootFocused()
        // Même bannière affichée, un OK ouvre la liste : aucun contrôle caché ou visible ne le retient.
        ok()
        assertEquals(PlayerPanel.Channels, chrome.panel)
    }

    @Test
    fun live_ok_selects_the_focused_channel_closes_the_list_and_does_not_reopen_it() {
        start(live = true)
        ok()
        assertChannelFocused(3)
        tap(Key.DirectionDown)
        assertChannelFocused(4)

        ok()

        assertEquals(listOf("select:3"), selects())
        assertNull(chrome.panel)
        assertEquals("la liste ne se rouvre pas", 1, state.count("action:OPEN_CHANNELS"))
        assertEquals(3, state.currentIndex)
        assertRootFocused()
    }

    @Test
    fun live_a_held_ok_on_a_channel_opens_its_menu_without_selecting_it_or_reopening_the_list() {
        start(live = true)
        ok()
        tap(Key.DirectionDown)
        assertChannelFocused(4)

        holdWithMenu(Key.DirectionCenter, repeats = 4)

        // Appui long sur une chaîne de la liste = menu des favoris (D21) : aucune chaîne n'est lancée derrière, la liste
        // reste ouverte et ne se rouvre pas ; OK sur l'image, lui, n'a pas changé (test précédent).
        assertEquals(emptyList<String>(), selects())
        assertEquals(PlayerPanel.Channels, chrome.panel)
        assertEquals(1, state.count("action:OPEN_CHANNELS"))
        rule.onNodeWithText(str(R.string.action_favorite)).assertExists()
        rule.onNodeWithText(str(R.string.action_cancel)).assertExists()

        // « Annuler » : le menu se ferme sans rien modifier et le focus revient sur la chaîne d'origine.
        rule.onNodeWithText(str(R.string.action_cancel)).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertChannelFocused(4)
        assertEquals(PlayerPanel.Channels, chrome.panel)

        // Un appui court sélectionne alors la chaîne 4 (index 3), une seule fois.
        ok()
        assertEquals(listOf("select:3"), selects())
        assertNull(chrome.panel)
        assertEquals(1, state.count("action:OPEN_CHANNELS"))
    }

    @Test
    fun live_a_held_ok_on_a_channel_without_a_favorite_keeps_the_single_selection() {
        // Une chaîne sans identité de favori (donnée incomplète) n'a pas de menu : le comportement d'avant est conservé.
        val s = PlayerHarnessState(live = true, channelCount = 6, startIndex = 2, withFavorites = false)
        state = s
        rule.setContent { PlayerInputHarness(s) }
        rule.waitForIdle()
        ok()
        tap(Key.DirectionDown)
        assertChannelFocused(4)

        hold(Key.DirectionCenter, repeats = 4)

        assertEquals(listOf("select:3"), selects())
        assertNull(chrome.panel)
        assertEquals(1, state.count("action:OPEN_CHANNELS"))
        assertRootFocused()
    }

    @Test
    fun live_a_held_ok_opens_the_list_once_and_selects_nothing() {
        start(live = true)

        hold(Key.DirectionCenter, repeats = 5)

        assertEquals(1, state.count("action:OPEN_CHANNELS"))
        assertEquals(emptyList<String>(), selects())
        assertEquals(PlayerPanel.Channels, chrome.panel)
        assertChannelFocused(3)
    }

    @Test
    fun live_back_closes_only_the_list_and_keeps_the_player() {
        start(live = true)
        ok()
        assertEquals(PlayerPanel.Channels, chrome.panel)

        back()

        assertNull(chrome.panel)
        assertFalse("Retour ne doit pas quitter le lecteur", rule.activity.isFinishing)
        assertFalse("la liste rend l'image seule, sans bannière", chrome.controls.visible)
        assertRootFocused()
    }

    // ---- Retour réel (ticket #12) : KEYCODE_BACK envoyé à l'activité, comme une télécommande, et non un appel direct du
    // dispatcher. Avec une racine focalisable et le focus sur un descendant (ligne de liste, bouton de barre), le système
    // consomme l'appui avant l'activité : seul un traitement en tête de chaîne ferme le panneau en un seul appui.

    @Test
    fun live_one_real_back_key_press_closes_the_list_without_leaving_the_player() {
        start(live = true)
        ok()
        assertEquals(PlayerPanel.Channels, chrome.panel)
        assertChannelFocused(3)

        backKey()

        assertNull("un seul appui sur Retour ferme la liste", chrome.panel)
        assertEquals("une seule fermeture, pas de double action appui / relâchement", 1, state.count("back"))
        assertEquals("la lecture n'est pas quittée", 0, state.count("exit"))
        assertFalse("pas de sortie de l'application", rule.activity.isFinishing)
        assertFalse("la liste rend l'image seule, sans bannière", chrome.controls.visible)
        assertRootFocused()
        assertEquals("fermer la liste ne sélectionne ni ne zappe", emptyList<String>(), selects())
        assertEquals(2, state.currentIndex)
    }

    @Test
    fun live_a_held_back_key_closes_the_list_once_and_does_not_leave_the_player() {
        start(live = true)
        ok()

        backKey(repeats = 4)

        assertNull(chrome.panel)
        assertEquals("un appui prolongé sur Retour ne ferme qu'une fois", 1, state.count("back"))
        assertEquals("ses répétitions ne quittent pas le lecteur", 0, state.count("exit"))
        assertRootFocused()
    }

    @Test
    fun live_after_one_back_ok_reopens_the_list_on_the_watched_channel() {
        start(live = true)
        ok()
        tap(Key.DirectionDown)
        tap(Key.DirectionDown)
        assertChannelFocused(5)

        backKey()
        assertNull(chrome.panel)
        assertRootFocused()

        ok()

        assertEquals(PlayerPanel.Channels, chrome.panel)
        assertChannelFocused(3)
        assertEquals("fermer sans choisir ne change pas la chaîne regardée", 2, state.currentIndex)
        assertEquals(emptyList<String>(), selects())
    }

    @Test
    fun live_the_exit_key_closes_the_list_in_one_press_like_back() {
        start(live = true)
        ok()
        assertEquals(PlayerPanel.Channels, chrome.panel)

        backKey(keyCode = AndroidKeyEvent.KEYCODE_ESCAPE)

        assertNull(chrome.panel)
        assertEquals(1, state.count("back"))
        assertEquals(0, state.count("exit"))
        assertRootFocused()
    }

    @Test
    fun live_back_hides_the_banner_first_then_leaves_the_player_once() {
        start(live = true)
        tap(Key.DirectionRight) // affiche la bannière
        assertTrue(chrome.controls.visible)

        backKey()
        assertFalse("premier appui : la bannière se masque", chrome.controls.visible)
        assertEquals(0, state.count("exit"))

        backKey()
        assertEquals("second appui : plus rien à fermer, le lecteur se quitte une fois", 1, state.count("exit"))
    }

    @Test
    fun live_a_held_back_with_nothing_to_close_leaves_the_player_once() {
        start(live = true)

        backKey(repeats = 4)

        assertEquals(1, state.count("exit"))
        assertEquals(0, state.count("back"))
    }

    @Test
    fun movie_one_real_back_key_hides_the_bar_even_with_the_focus_on_a_control() {
        start(live = false)
        ok()
        playPause().assertIsFocused()

        backKey()

        assertFalse("un seul appui masque la barre", chrome.controls.visible)
        assertEquals(1, state.count("back"))
        assertEquals(0, state.count("exit"))
        assertRootFocused()
    }

    @Test
    fun movie_one_real_back_key_closes_the_audio_panel_and_restores_the_focus_on_the_button() {
        start(live = false)
        ok()
        tap(Key.DirectionRight)
        tap(Key.DirectionRight)
        audioButton().assertIsFocused()
        ok()
        assertEquals(PlayerPanel.AudioSubtitles, chrome.panel)

        backKey()

        assertNull("un seul appui ferme le panneau", chrome.panel)
        assertEquals(1, state.count("back"))
        assertEquals(0, state.count("exit"))
        assertTrue("les contrôles restent affichés", chrome.controls.visible)
        audioButton().assertIsFocused()
    }

    @Test
    fun movie_real_back_keys_go_from_a_settings_page_to_the_menu_then_close_the_panel() {
        start(live = false)
        ok()
        rule.runOnUiThread { chrome.openPanel(PlayerPanel.Settings(SettingsPage.HUB)) }
        rule.waitForIdle()
        rule.runOnUiThread { chrome.panel = PlayerPanel.Settings(SettingsPage.ASPECT) }
        rule.waitForIdle()

        backKey()
        assertEquals("une page se referme sur le menu des réglages", PlayerPanel.Settings(SettingsPage.HUB), chrome.panel)

        backKey()
        assertNull("le menu se ferme au second appui", chrome.panel)
        assertEquals(2, state.count("back"))
        assertEquals(0, state.count("exit"))
    }




    @Test
    fun live_up_and_down_browse_the_channels_in_the_open_list() {
        start(live = true)
        ok()
        assertChannelFocused(3)

        tap(Key.DirectionDown)
        assertChannelFocused(4)
        tap(Key.DirectionDown)
        assertChannelFocused(5)
        tap(Key.DirectionUp)
        tap(Key.DirectionUp)
        tap(Key.DirectionUp)
        assertChannelFocused(2)

        assertEquals("parcourir la liste ne zappe pas", 0, state.count("action:ZAP_NEXT") + state.count("action:ZAP_PREVIOUS"))
    }

    @Test
    fun live_up_and_down_zap_when_the_list_is_closed() {
        start(live = true)

        tap(Key.DirectionUp)
        assertEquals(3, state.currentIndex)
        tap(Key.DirectionDown)
        tap(Key.DirectionDown)
        assertEquals(1, state.currentIndex)
        assertNull(chrome.panel)
    }

    @Test
    fun live_after_the_app_returns_from_the_background_ok_still_opens_the_list() {
        start(live = true)
        ok()
        back()

        rule.runOnUiThread { chrome.onStop() }
        rule.runOnUiThread { chrome.onStart() }
        rule.waitForIdle()
        assertRootFocused()

        ok()
        assertEquals(PlayerPanel.Channels, chrome.panel)
        assertChannelFocused(3)
    }

    @Test
    fun live_a_modal_window_keeps_the_keys() {
        start(live = true)
        rule.runOnUiThread { state.modal = true }
        rule.waitForIdle()

        ok()

        assertEquals("OK n'est pas détourné quand une fenêtre modale est ouverte", 0, state.count("action:OPEN_CHANNELS"))
        assertNull(chrome.panel)
    }

    // ================================================================ 3. Film et série

    @Test
    fun movie_ok_reveals_the_hidden_controls_with_the_focus_on_play_pause_without_activating_it() {
        start(live = false)
        assertRootFocused()

        ok()

        assertTrue(chrome.controls.visible)
        playPause().assertIsFocused()
        assertEquals("le relâchement de l'appui ne doit pas activer le bouton", 0, state.count("play_pause"))
    }

    // ---------------------------------------------------------------- Ticket #62 : ▲ affiche, ▲ masque

    @Test
    fun movie_up_shows_the_bar_on_the_progress_bar_and_a_second_up_hides_it() {
        start(live = false)
        assertRootFocused()

        tap(Key.DirectionUp)
        assertTrue("1er ▲ : barre affichée", chrome.controls.visible)
        assertEquals("focus sur la barre de progression", BarControl.SEEK_BAR, chrome.lastControl)

        tap(Key.DirectionUp)
        assertFalse("2e ▲ : barre masquée", chrome.controls.visible)
        assertRootFocused()

        tap(Key.DirectionUp)
        assertTrue("3e ▲ : barre de nouveau affichée", chrome.controls.visible)
        assertEquals(BarControl.SEEK_BAR, chrome.lastControl)
        assertEquals("aucun bouton activé", 0, state.count("play_pause"))
    }

    @Test
    fun movie_up_from_play_pause_climbs_to_the_progress_bar_then_hides_the_bar() {
        start(live = false)
        ok()
        playPause().assertIsFocused()

        tap(Key.DirectionUp)
        assertTrue(chrome.controls.visible)
        assertEquals(BarControl.SEEK_BAR, chrome.lastControl)

        tap(Key.DirectionUp)
        assertFalse(chrome.controls.visible)
        assertRootFocused()

        ok()
        playPause().assertIsFocused()
    }

    @Test
    fun movie_down_from_the_progress_bar_reaches_the_buttons_and_keeps_the_bar() {
        start(live = false)
        tap(Key.DirectionUp)
        assertEquals(BarControl.SEEK_BAR, chrome.lastControl)

        tap(Key.DirectionDown)

        assertTrue(chrome.controls.visible)
        assertTrue("un bouton de la barre a le focus", chrome.lastControl != null && chrome.lastControl != BarControl.SEEK_BAR)
    }

    // ---------------------------------------------------------------- Ticket #64 : OK sur la barre de progression

    @Test
    fun movie_ok_on_the_progress_bar_toggles_play_and_pause_once_per_press() {
        start(live = false)
        tap(Key.DirectionUp) // barre affichée, focus sur la progression (ticket #62)
        assertEquals(BarControl.SEEK_BAR, chrome.lastControl)

        ok()
        assertEquals("1er OK : pause", 1, state.count("play_pause"))
        assertTrue("la barre reste affichée", chrome.controls.visible)
        assertEquals("le focus reste sur la progression", BarControl.SEEK_BAR, chrome.lastControl)

        ok()
        assertEquals("2e OK : lecture", 2, state.count("play_pause"))
    }

    @Test
    fun movie_ok_after_moving_on_the_progress_bar_toggles_play_and_pause() {
        start(live = false)
        tap(Key.DirectionUp)
        tap(Key.DirectionLeft) // recul sur la barre
        tap(Key.DirectionRight)

        ok()

        assertEquals(1, state.count("play_pause"))
        assertEquals(BarControl.SEEK_BAR, chrome.lastControl)
    }

    @Test
    fun movie_holding_ok_on_the_progress_bar_acts_once() {
        start(live = false)
        tap(Key.DirectionUp)

        holdWithMenu(Key.DirectionCenter, repeats = 6)

        assertEquals("un appui maintenu = une seule action", 1, state.count("play_pause"))
    }

    // ---------------------------------------------------------------- Ticket #65 : épisode précédent / suivant

    private fun previousEpisodeButton() = rule.onNodeWithContentDescription(str(R.string.player_previous_episode))

    private fun nextEpisodeButton() = rule.onNodeWithContentDescription(str(R.string.player_next_episode))

    private fun startSeries(episodes: Int, startIndex: Int) {
        start(live = false, channels = episodes, startIndex = startIndex)
        rule.runOnUiThread { state.series = true }
        rule.waitForIdle()
    }

    @Test
    fun series_middle_episode_offers_previous_and_next() {
        startSeries(episodes = 3, startIndex = 1)
        ok()

        previousEpisodeButton().assertExists()
        nextEpisodeButton().assertExists()
        playPause().assertIsFocused()
    }

    @Test
    fun series_first_episode_has_no_previous_and_last_has_no_next() {
        startSeries(episodes = 3, startIndex = 0)
        ok()
        rule.onAllNodesWithContentDescription(str(R.string.player_previous_episode)).assertCountEquals(0)
        nextEpisodeButton().assertExists()

        rule.runOnUiThread { state.currentIndex = 2 }
        rule.waitForIdle()
        previousEpisodeButton().assertExists()
        rule.onAllNodesWithContentDescription(str(R.string.player_next_episode)).assertCountEquals(0)
    }

    @Test
    fun a_movie_has_no_episode_buttons() {
        start(live = false)
        ok()

        rule.onAllNodesWithContentDescription(str(R.string.player_previous_episode)).assertCountEquals(0)
        rule.onAllNodesWithContentDescription(str(R.string.player_next_episode)).assertCountEquals(0)
    }

    @Test
    fun series_next_plays_the_next_episode_and_the_focus_survives_the_last_one() {
        startSeries(episodes = 3, startIndex = 1)
        ok()
        tap(Key.DirectionRight) // +30 s
        tap(Key.DirectionRight) // épisode suivant
        nextEpisodeButton().assertIsFocused()

        ok()

        assertEquals(1, state.count("next_episode"))
        assertEquals(2, state.currentIndex)
        // Dernier épisode : le bouton disparaît, le focus passe à lecture/pause (jamais perdu).
        rule.onAllNodesWithContentDescription(str(R.string.player_next_episode)).assertCountEquals(0)
        playPause().assertIsFocused()
    }

    @Test
    fun series_previous_plays_the_previous_episode() {
        startSeries(episodes = 3, startIndex = 2)
        ok()
        tap(Key.DirectionLeft) // −10 s
        tap(Key.DirectionLeft) // épisode précédent
        previousEpisodeButton().assertIsFocused()

        ok()

        assertEquals(1, state.count("previous_episode"))
        assertEquals(1, state.currentIndex)
        previousEpisodeButton().assertExists()
    }

    // ---------------------------------------------------------------- Ticket #102 : ◀ ▶ mènent à la progression

    @Test
    fun movie_right_skips_then_keeps_moving_the_playback_from_the_progress_bar() {
        start(live = false)

        tap(Key.DirectionRight)
        assertEquals("1er ▶ : saut avant", 1, state.count("action:SKIP_FORWARD"))
        assertTrue("barre affichée", chrome.controls.visible)
        assertEquals("focus sur la progression", BarControl.SEEK_BAR, chrome.lastControl)

        tap(Key.DirectionRight)
        tap(Key.DirectionRight)
        assertEquals("▶ suivants : la lecture avance sur la barre", 2, state.count("seek:1"))
        assertEquals("jamais dans les boutons", BarControl.SEEK_BAR, chrome.lastControl)
    }

    @Test
    fun movie_left_skips_back_then_rewinds_from_the_progress_bar() {
        start(live = false)

        tap(Key.DirectionLeft)
        assertEquals(1, state.count("action:SKIP_BACK"))
        assertEquals(BarControl.SEEK_BAR, chrome.lastControl)

        tap(Key.DirectionLeft)
        assertEquals(1, state.count("seek:-1"))
        assertEquals(BarControl.SEEK_BAR, chrome.lastControl)
    }

    @Test
    fun movie_ok_still_opens_the_bar_on_play_pause_where_the_arrows_move_between_buttons() {
        // OK reste le chemin vers les boutons (lecture/pause, sauts, audio) ; ◀ ▶ y passent d'un bouton à l'autre.
        start(live = false)
        ok()
        playPause().assertIsFocused()

        tap(Key.DirectionRight)

        skipForwardButton().assertIsFocused()
        assertEquals("aucun déplacement de la lecture depuis les boutons", 0, state.count("seek:1"))
    }

    @Test
    fun movie_ok_on_visible_controls_activates_the_focused_button() {
        start(live = false)
        ok()
        playPause().assertIsFocused()

        ok()

        assertEquals(1, state.count("play_pause"))
    }

    @Test
    fun movie_all_four_controls_are_reachable_with_the_arrows() {
        start(live = false)
        ok()
        playPause().assertIsFocused()

        tap(Key.DirectionRight)
        skipForwardButton().assertIsFocused()
        tap(Key.DirectionRight)
        audioButton().assertIsFocused()
        tap(Key.DirectionLeft)
        tap(Key.DirectionLeft)
        playPause().assertIsFocused()
        tap(Key.DirectionLeft)
        skipBackButton().assertIsFocused()
    }

    @Test
    fun movie_audio_and_subtitles_opens_once_and_back_restores_the_focus_on_the_button_every_time() {
        start(live = false)
        ok()
        tap(Key.DirectionRight)
        tap(Key.DirectionRight)
        audioButton().assertIsFocused()

        repeat(3) { cycle ->
            ok()
            assertEquals("cycle $cycle : un seul panneau ouvert par appui", cycle + 1, state.count("open_audio_button"))
            assertEquals(PlayerPanel.AudioSubtitles, chrome.panel)
            // Le panneau reçoit le focus sur la première option disponible (aucune piste audio : « Désactivés »).
            rule.onNodeWithText(str(R.string.player_subtitles_off)).assertIsFocused()

            back()

            assertNull(chrome.panel)
            assertTrue("les contrôles restent affichés", chrome.controls.visible)
            audioButton().assertIsFocused()
        }
    }

    @Test
    fun movie_quality_settings_open_and_close_repeatedly_and_focus_returns_to_the_quality_row() {
        val levels = listOf(
            QualityLevel(height = 1080, groupIndex = 0, trackIndices = listOf(0), maxBitrate = 5_000_000),
            QualityLevel(height = 720, groupIndex = 0, trackIndices = listOf(1), maxBitrate = 2_500_000),
        )
        start(live = false, levels = levels)
        ok()
        rule.runOnUiThread { chrome.openPanel(PlayerPanel.Settings(SettingsPage.HUB)) }
        rule.waitForIdle()
        assertTrue("les réglages ne masquent jamais la barre", chrome.controls.panelOpen)
        rule.onNodeWithText(str(R.string.player_setting_speed)).assertIsFocused()

        repeat(3) {
            tap(Key.DirectionDown)
            tap(Key.DirectionDown)
            rule.onNodeWithText(str(R.string.player_setting_quality)).assertIsFocused()
            ok()
            assertEquals(PlayerPanel.Settings(SettingsPage.QUALITY), chrome.panel)
            // Le panneau reçoit le focus sur l'option active : « Automatique ».
            rule.onNodeWithText(str(R.string.quality_auto_playing, "1080p")).assertIsFocused()

            back()

            assertEquals(PlayerPanel.Settings(SettingsPage.HUB), chrome.panel)
            rule.onNodeWithText(str(R.string.player_setting_quality)).assertIsFocused()
            tap(Key.DirectionUp)
            tap(Key.DirectionUp)
        }

        back()
        assertNull(chrome.panel)
        playPause().assertIsFocused()
        assertFalse(rule.activity.isFinishing)
    }

    @Test
    fun movie_hide_then_show_the_controls_then_open_the_settings() {
        start(live = false)
        ok()
        playPause().assertIsFocused()

        // Fin du délai d'inactivité : la barre est retirée, rien d'invisible ne reste focalisable.
        rule.runOnUiThread { chrome.controls = ControlsReducer.hide(chrome.controls) }
        rule.waitForIdle()
        assertFalse(chrome.controls.visible)
        rule.onAllNodesWithText(str(R.string.player_audio_subtitles)).assertCountEquals(0)
        rule.onAllNodesWithContentDescription(str(R.string.player_pause)).assertCountEquals(0)
        assertRootFocused()

        ok()
        assertTrue(chrome.controls.visible)
        playPause().assertIsFocused()
        tap(Key.DirectionRight)
        tap(Key.DirectionRight)
        audioButton().assertIsFocused()

        ok()
        assertEquals(1, state.count("open_audio_button"))
        assertEquals(PlayerPanel.AudioSubtitles, chrome.panel)
    }

    @Test
    fun movie_focus_left_on_the_image_while_the_bar_is_visible_is_brought_back_on_the_controls() {
        start(live = false)
        ok()
        playPause().assertIsFocused()
        rule.runOnUiThread { chrome.rootFocus.requestFocus() }
        rule.waitForIdle()
        assertRootFocused()
        assertTrue(chrome.controls.visible)

        tap(Key.DirectionRight)

        playPause().assertIsFocused()
        assertEquals("la touche de récupération n'active rien", 0, state.count("play_pause") + state.count("skip_forward"))
    }

    @Test
    fun movie_the_bar_survives_the_return_from_the_background_with_the_same_focus() {
        start(live = false)
        ok()
        tap(Key.DirectionRight)
        tap(Key.DirectionRight)
        audioButton().assertIsFocused()

        rule.runOnUiThread { chrome.onStop() }
        rule.runOnUiThread { chrome.onStart() }
        rule.waitForIdle()

        audioButton().assertIsFocused()
        ok()
        assertEquals(PlayerPanel.AudioSubtitles, chrome.panel)
    }

    @Test
    fun movie_the_hide_delay_is_suspended_while_a_panel_is_open() {
        start(live = false)
        ok()
        tap(Key.DirectionRight)
        tap(Key.DirectionRight)
        ok()
        assertEquals(PlayerPanel.AudioSubtitles, chrome.panel)

        assertNull(ControlsReducer.hideDueAtMs(chrome.controls))
        val later = ControlsReducer.tick(chrome.controls, nowMs = 10 * PlayerControlsPolicy.HIDE_DELAY_MS)
        assertTrue(later.visible && later.panelOpen)
    }

    @Test
    fun movie_a_held_arrow_on_the_hidden_bar_skips_once() {
        start(live = false)
        assertFalse(chrome.controls.visible)

        hold(Key.DirectionRight, repeats = 4)

        assertEquals(1, state.count("action:SKIP_FORWARD"))
    }

    @Test
    fun movie_a_modal_window_keeps_the_keys() {
        start(live = false)
        rule.runOnUiThread { state.modal = true }
        rule.waitForIdle()

        ok()

        assertFalse("OK n'affiche pas la barre sous une fenêtre modale", chrome.controls.visible)
        assertEquals(0, state.count("action:SHOW_BAR"))
    }
}

/** Français, sens de lecture de gauche à droite, écran de téléviseur (1920 × 1080 px, xhdpi : 960 × 540 dp). */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class PlayerInputFrenchUiTest : PlayerInputUiTestBase() {

    @Test
    fun the_test_environment_is_left_to_right() {
        rule.setContent { Box(Modifier.testTag(if (LocalLayoutDirection.current == LayoutDirection.Ltr) "ltr" else "rtl")) }
        rule.onNodeWithTag("ltr").assertExists()
    }
}

/**
 * Arabe, sens de lecture de droite à gauche : mêmes scénarios. La barre de contrôles garde l'ordre média de gauche à
 * droite (convention), donc les flèches physiques restent celles du visuel ; les libellés viennent de `values-ar`.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-ldrtl-w960dp-h540dp-xhdpi")
class PlayerInputArabicRtlUiTest : PlayerInputUiTestBase() {

    @Test
    fun the_test_environment_is_right_to_left() {
        rule.setContent { Box(Modifier.testTag(if (LocalLayoutDirection.current == LayoutDirection.Rtl) "rtl" else "ltr")) }
        rule.onNodeWithTag("rtl").assertExists()
    }

    @Test
    fun the_channel_list_title_is_the_arabic_resource() {
        start(live = true)
        rule.onRoot().performKeyInput { keyDown(Key.DirectionCenter) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(Key.DirectionCenter) }
        rule.waitForIdle()

        assertEquals(PlayerPanel.Channels, state.chrome.panel)
        assertEquals("القنوات", rule.activity.getString(R.string.player_live_channels))
        rule.onNodeWithText("القنوات").assertExists()
    }
}










