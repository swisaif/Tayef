package fr.swisaif.tayef.ui.search

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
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

private class RecentHost {
    var query by mutableStateOf("")
    var recents by mutableStateOf(listOf("Dune", "Matrix", "مسلسل"))
    var state by mutableStateOf(SearchViewModel.UiState())
    val selected = mutableListOf<String>()
    val deleted = mutableListOf<String>()
    var cleared = 0
    var validated = 0
    var resultOpened = 0
    val opened = mutableListOf<String>()
}

/**
 * Recherches récentes à l'écran (champ vide) : affichage, OK relance, suppression d'une entrée, « Effacer l'historique »,
 * validation explicite du clavier, ouverture d'un résultat. Contenu réel de l'écran de recherche, exécuté sur la JVM.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class SearchRecentUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var host: RecentHost

    private fun start(configure: RecentHost.() -> Unit = {}): RecentHost {
        host = RecentHost().apply(configure)
        rule.setContent {
            SearchContent(
                query = host.query,
                onQueryChange = { host.query = it },
                state = host.state,
                memory = SearchScreenMemory(),
                sourceId = "fixture-source",
                progress = emptyMap(),
                policy = WatchedPolicy(),
                liveItems = { list -> list.map { PlayItem(title = it.name, url = "https://example.invalid/${it.streamId}.m3u8") } },
                onOpen = { host.opened += it.id },
                onPlay = { _, _, _, _ -> },
                recentSearches = host.recents,
                onQueryValidated = { host.validated++ },
                onResultOpened = { host.resultOpened++ },
                onRecentSelected = { host.selected += it },
                onRecentDeleted = { host.deleted += it },
                onRecentsCleared = { host.cleared++ },
            )
        }
        rule.waitForIdle()
        return host
    }

    private fun tap(key: Key) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    private fun click(tag: String) {
        rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    @Test
    fun `the recent searches are listed when the field is empty`() {
        start()

        rule.onNodeWithText("Recherches récentes").assertExists()
        rule.onNodeWithTag(recentSearchTag("Dune")).assertExists()
        rule.onNodeWithTag(recentSearchTag("Matrix")).assertExists()
        rule.onNodeWithTag(recentSearchTag("مسلسل")).assertExists()
        rule.onNodeWithTag(RECENT_SEARCH_CLEAR_TAG).assertExists()
        rule.onNodeWithText("Effacer l’historique").assertExists()
    }

    @Test
    fun `they are hidden as soon as something is typed`() {
        val h = start()
        h.query = "du"
        rule.waitForIdle()

        rule.onNodeWithText("Recherches récentes").assertDoesNotExist()
        rule.onNodeWithTag(recentSearchTag("Dune")).assertDoesNotExist()
    }

    @Test
    fun `without any recent search the usual hint is shown`() {
        start { recents = emptyList() }

        rule.onNodeWithText("Recherches récentes").assertDoesNotExist()
        rule.onNode(hasText("Tapez au moins deux lettres", substring = true)).assertExists()
    }

    @Test
    fun `OK on an entry relaunches that search`() {
        val h = start()

        click(recentSearchTag("Matrix"))

        assertEquals(listOf("Matrix"), h.selected)
    }

    @Test
    fun `the remote reaches the first recent entry from the field and OK relaunches it`() {
        val h = start()
        rule.onNodeWithTag(SEARCH_FIELD_TAG).assertIsFocused()

        tap(Key.DirectionDown)
        rule.onNodeWithTag(recentSearchTag("Dune")).assertIsFocused()
        tap(Key.DirectionCenter)

        assertEquals(listOf("Dune"), h.selected)
    }

    @Test
    fun `the delete action removes one entry only`() {
        val h = start()

        click(recentSearchDeleteTag("Matrix"))

        assertEquals(listOf("Matrix"), h.deleted)
        assertTrue(h.selected.isEmpty())
        assertEquals("rien n'est relancé ni effacé", 0, h.cleared)
    }

    @Test
    fun `the right key reaches the delete action of the focused entry`() {
        val h = start()
        tap(Key.DirectionDown)
        tap(Key.DirectionRight)

        rule.onNodeWithTag(recentSearchDeleteTag("Dune")).assertIsFocused()
        tap(Key.DirectionCenter)

        assertEquals(listOf("Dune"), h.deleted)
    }

    @Test
    fun `clear history empties it from the screen and gives the focus back to the field`() {
        val h = start()

        click(RECENT_SEARCH_CLEAR_TAG)
        h.recents = emptyList() // le dépôt vide la liste
        rule.waitForIdle()

        assertEquals(1, h.cleared)
        rule.onNodeWithText("Recherches récentes").assertDoesNotExist()
        rule.onNodeWithTag(SEARCH_FIELD_TAG).assertIsFocused()
    }

    @Test
    fun `after deleting an entry the focus moves to a neighbour entry, never to nothing`() {
        val h = start()
        tap(Key.DirectionDown)
        tap(Key.DirectionRight)
        tap(Key.DirectionCenter) // supprime « Dune » (première entrée)
        h.recents = listOf("Matrix", "مسلسل")
        rule.waitForIdle()

        rule.onNodeWithTag(recentSearchTag("Matrix")).assertIsFocused()
    }

    @Test
    fun `the keyboard search action validates the typed query`() {
        val h = start { query = "Dune" }

        rule.onNodeWithTag(SEARCH_FIELD_TAG).performImeAction()

        assertEquals(1, h.validated)
    }

    @Test
    fun `opening a result reports it so the search is recorded`() {
        val h = start {
            query = "film"
            state = SearchViewModel.UiState(
                searched = true,
                results = SearchResults(movies = listOf(CatalogItem("m1", "Film 1", null, ContentType.MOVIE))),
            )
        }

        tap(Key.DirectionDown)
        tap(Key.DirectionDown)
        rule.onNodeWithText(initials("Film 1")).assertIsFocused()
        tap(Key.DirectionCenter)

        assertEquals(listOf("m1"), h.opened)
        assertEquals(1, h.resultOpened)
    }
}

