package fr.swisaif.tayef.ui.search

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.data.LiveStream
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.SearchResults
import fr.swisaif.tayef.data.initials
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val SOURCE = "fixture-source"

private class FavoritesHost(results: SearchResults) {
    val memory = SearchScreenMemory()
    var state by mutableStateOf(SearchViewModel.UiState(searched = true, results = results))
    var favoriteKeys by mutableStateOf(emptySet<FavoriteKey>())
    val opened = mutableListOf<String>()
    val played = mutableListOf<String>()
    val favoriteChanges = mutableListOf<Pair<FavoriteItem, Boolean>>()
}

@Composable
private fun FavoritesHostContent(host: FavoritesHost) {
    SearchContent(
        query = "ab",
        onQueryChange = {},
        state = host.state,
        memory = host.memory,
        sourceId = SOURCE,
        progress = emptyMap(),
        policy = WatchedPolicy(),
        liveItems = { list -> list.map { PlayItem(title = it.name, url = "https://example.invalid/live/${it.streamId}.m3u8") } },
        onOpen = { host.opened += it.id },
        onPlay = { items, index, _, _ -> host.played += items[index].title },
        favoriteKeys = host.favoriteKeys,
        onSetFavorite = { item, favorite -> host.favoriteChanges += item to favorite },
    )
}

/**
 * Recherche : appui long sur un résultat (chaîne, film, série) = menu des favoris ; OK garde son rôle. Contenu réel de
 * l'écran de recherche, exécuté sur la JVM (Robolectric) ; la fenêtre du menu est la vraie.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class SearchFavoritesUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun movie(i: Int) = CatalogItem(id = "m$i", title = "Film $i", image = null, type = ContentType.MOVIE)
    private fun series(i: Int) = CatalogItem(id = "s$i", title = "Série $i", image = null, type = ContentType.SERIES)
    private fun channel(i: Int) = LiveStream(num = "$i", name = "Chaîne $i", streamId = "c$i")

    private val results = SearchResults(
        live = List(2) { channel(it + 1) },
        movies = List(4) { movie(it + 1) },
        series = List(2) { series(it + 1) },
    )

    private lateinit var host: FavoritesHost

    private fun start(): FavoritesHost {
        host = FavoritesHost(results)
        rule.setContent { FavoritesHostContent(host) }
        rule.waitForIdle()
        return host
    }

    private fun tap(key: Key) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    /**
     * Appui maintenu : l'appui, [repeats] répétitions (`repeatCount` 1, 2, 3…), puis le relâchement, en événements Android
     * complets (l'injecteur de touches refuse deux appuis sans relâchement). Le menu s'ouvre dès la première répétition :
     * il existe alors deux racines, d'où `onFirst()` plutôt que `onRoot()`.
     */
    private fun hold(key: Key, repeats: Int) {
        fun send(action: Int, count: Int) {
            rule.onAllNodes(isRoot()).onFirst()
                .performKeyPress(ComposeKeyEvent(AndroidKeyEvent(0L, 0L, action, key.nativeKeyCode, count)))
            rule.waitForIdle()
        }
        send(AndroidKeyEvent.ACTION_DOWN, 0)
        for (count in 1..repeats) send(AndroidKeyEvent.ACTION_DOWN, count)
        send(AndroidKeyEvent.ACTION_UP, 0)
    }

    /** Active une action du menu comme le fait la télécommande (action sémantique « clic » des composants TV). */
    private fun SemanticsNodeInteraction.activate() = performSemanticsAction(SemanticsActions.OnClick)

    private fun card(title: String) = rule.onNodeWithText(initials(title))

    private fun menuAction(label: String) = rule.onNodeWithText(label)

    /** Numéro du film dont la carte a le focus (la recherche tombe sur la carte la plus proche, pas forcément la première). */
    private fun focusedMovieNumber(): Int {
        val text = rule.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
        return text?.takeIf { it.startsWith("F") }?.drop(1)?.toIntOrNull()
            ?: throw AssertionError("une carte de film devrait avoir le focus : $text")
    }

    /** Met le focus sur la carte du film [i] : ▼ ▼ depuis le champ (la recherche de focus est géométrique), puis ◀ ▶. */
    private fun focusMovie(i: Int) {
        tap(Key.DirectionDown)
        tap(Key.DirectionDown)
        val delta = i - focusedMovieNumber()
        repeat(kotlin.math.abs(delta)) { tap(if (delta > 0) Key.DirectionRight else Key.DirectionLeft) }
        card("Film $i").assertIsFocused()
    }

    @Test
    fun a_long_press_on_a_movie_opens_the_menu_and_neither_opens_the_movie_nor_changes_a_favorite() {
        start()
        focusMovie(2)

        hold(Key.DirectionCenter, repeats = 4)

        menuAction("Ajouter aux favoris").assertExists()
        menuAction("Annuler").assertExists()
        assertTrue("OK long n'ouvre pas la fiche derrière le menu", host.opened.isEmpty())
        assertTrue(host.favoriteChanges.isEmpty())
    }

    @Test
    fun a_short_press_still_opens_the_result_and_shows_no_menu() {
        start()
        focusMovie(2)

        tap(Key.DirectionCenter)

        assertEquals(listOf("m2"), host.opened)
        menuAction("Ajouter aux favoris").assertDoesNotExist()
    }

    @Test
    fun adding_a_favorite_from_the_menu_reports_the_movie_of_the_current_source_and_returns_the_focus_to_the_card() {
        start()
        focusMovie(2)
        hold(Key.DirectionCenter, repeats = 3)

        menuAction("Ajouter aux favoris").activate()
        rule.waitForIdle()

        val (item, favorite) = host.favoriteChanges.single()
        assertEquals(true, favorite)
        assertEquals(FavoriteKey(SOURCE, ContentType.MOVIE, "m2"), item.favoriteKey)
        card("Film 2").assertIsFocused()
        assertTrue("aucune lecture ni ouverture derrière le menu", host.opened.isEmpty())
    }

    @Test
    fun a_short_press_right_after_the_menu_closed_opens_the_card_at_the_first_press() {
        start()
        focusMovie(2)
        hold(Key.DirectionCenter, repeats = 3)
        menuAction("Annuler").activate()
        rule.waitForIdle()
        card("Film 2").assertIsFocused()

        tap(Key.DirectionCenter)

        assertEquals(listOf("m2"), host.opened)
    }

    @Test
    fun a_favorite_result_shows_its_icon_and_offers_to_remove_it() {
        start()
        host.favoriteKeys = setOf(FavoriteKey(SOURCE, ContentType.MOVIE, "m2"))
        rule.waitForIdle()
        rule.onAllNodes(hasContentDescription("Favori")).assertCountEquals(1)

        focusMovie(2)
        hold(Key.DirectionCenter, repeats = 3)

        menuAction("Retirer des favoris").assertExists()
        menuAction("Ajouter aux favoris").assertDoesNotExist()
        menuAction("Retirer des favoris").activate()
        rule.waitForIdle()
        assertEquals(false, host.favoriteChanges.single().second)
    }

    @Test
    fun cancel_changes_nothing() {
        start()
        focusMovie(1)
        hold(Key.DirectionCenter, repeats = 3)

        menuAction("Annuler").activate()
        rule.waitForIdle()

        assertTrue(host.favoriteChanges.isEmpty())
        assertTrue(host.opened.isEmpty())
        menuAction("Annuler").assertDoesNotExist()
    }

    @Test
    fun a_long_press_on_a_channel_opens_the_menu_without_playing_it() {
        start()
        tap(Key.DirectionDown)

        hold(Key.DirectionCenter, repeats = 3)

        menuAction("Ajouter aux favoris").assertExists()
        assertTrue("la chaîne n'est pas lancée", host.played.isEmpty())
        menuAction("Ajouter aux favoris").activate()
        rule.waitForIdle()
        val (item, favorite) = host.favoriteChanges.single()
        assertEquals(ContentType.LIVE, item.type)
        assertEquals(true, favorite)
    }

    @Test
    fun a_long_press_on_a_series_offers_the_series_favorite_not_its_episodes() {
        start()
        tap(Key.DirectionDown)
        tap(Key.DirectionDown)
        tap(Key.DirectionDown)

        hold(Key.DirectionCenter, repeats = 3)
        menuAction("Ajouter aux favoris").activate()
        rule.waitForIdle()

        val (item, _) = host.favoriteChanges.single()
        assertEquals(ContentType.SERIES, item.type)
        assertTrue("l'identifiant est celui de la série", item.id.startsWith("s"))
    }

    @Test
    fun the_menu_is_opened_only_once_for_a_single_hold() {
        start()
        focusMovie(2)

        hold(Key.DirectionCenter, repeats = 12)

        rule.onAllNodes(hasText("Annuler")).assertCountEquals(1)
    }
}

