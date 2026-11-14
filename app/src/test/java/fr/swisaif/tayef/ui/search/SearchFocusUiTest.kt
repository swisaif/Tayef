package fr.swisaif.tayef.ui.search

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.LiveStream
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.SearchResults
import fr.swisaif.tayef.data.initials
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.ui.common.requestFocusWhenReady
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Écran de recherche simulé : le contenu réel ([SearchContent]) et une « fiche » qui prend le focus à son ouverture. */
private class SearchHost(results: SearchResults) {
    val memory = SearchScreenMemory()
    var query by mutableStateOf("ab")
    var state by mutableStateOf(SearchViewModel.UiState(searched = true, results = results))
    var detailOpen by mutableStateOf(false)
    val opened = mutableListOf<String>()
    val played = mutableListOf<String>()
}

@Composable
private fun SearchHostContent(host: SearchHost) {
    if (host.detailOpen) {
        val detailFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { detailFocus.requestFocusWhenReady() }
        BackHandler { host.detailOpen = false }
        Box(Modifier.fillMaxSize()) {
            Button(onClick = {}, modifier = Modifier.focusRequester(detailFocus).testTag("detail")) { Text("Lire") }
        }
    } else {
        SearchContent(
            query = host.query,
            onQueryChange = { host.query = it },
            state = host.state,
            memory = host.memory,
            sourceId = "fixture_source",
            progress = emptyMap(),
            policy = WatchedPolicy(),
            liveItems = { list -> list.map { PlayItem(title = it.name, url = "https://example.invalid/live/${it.streamId}.m3u8") } },
            onOpen = {
                host.opened += it.id
                host.detailOpen = true
            },
            onPlay = { items, index, _, _ ->
                host.played += items[index].title
                host.detailOpen = true
            },
        )
    }
}

/**
 * Recherche : ouvrir un résultat, naviguer, revenir (requête, résultats, focus), mises à jour pendant la navigation.
 * Exécuté sur la JVM avec le contenu réel de l'écran ; la fiche est simulée.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class SearchFocusUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun movie(i: Int) = CatalogItem(id = "m$i", title = "Film $i", image = null, type = ContentType.MOVIE)
    private fun series(i: Int) = CatalogItem(id = "s$i", title = "Série $i", image = null, type = ContentType.SERIES)
    private fun channel(i: Int) = LiveStream(num = "$i", name = "Chaîne $i", streamId = "c$i")

    private val results = SearchResults(
        live = List(3) { channel(it + 1) },
        movies = List(6) { movie(it + 1) },
        series = List(3) { series(it + 1) },
    )

    private lateinit var host: SearchHost

    private fun start(initial: SearchResults = results): SearchHost {
        host = SearchHost(initial)
        rule.setContent { SearchHostContent(host) }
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
     * Appui prolongé : l'appui, [repeats] répétitions (`repeatCount` croissant), puis le relâchement, en événements Android
     * complets (l'injecteur de touches refuse deux appuis sans relâchement). Un appui long ouvre le menu des favoris dans sa
     * propre fenêtre : il existe alors deux racines, d'où `onFirst()` plutôt que `onRoot()`.
     */
    private fun hold(key: Key, repeats: Int) {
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
     * La carte focalisable d'un résultat. Son titre est un texte voisin de la carte (non focalisable) : la carte se
     * retrouve par les initiales affichées en attendant l'image (aucune image distante dans ces tests).
     */
    private fun card(title: String) = rule.onNodeWithText(initials(title))

    /** Ce qui a le focus (texte ou étiquette), pour un message d'échec exploitable. */
    private fun focusedNow(): String =
        rule.onAllNodes(isFocused()).fetchSemanticsNodes().joinToString(" ; ") { node ->
            val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
            val tag = node.config.getOrNull(SemanticsProperties.TestTag)
            "text=$text tag=$tag bounds=${node.boundsInRoot}"
        }.ifEmpty { "aucun nœud focalisé" }

    /** Texte (initiales) de la carte qui a le focus, `null` si ce n'est pas une carte. */
    private fun focusedCard(): String? =
        rule.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

    /** Numéro de la carte focalisée (« F3 » → 3) si elle appartient à la rangée [row] (« F », « S » ou « C »). */
    private fun focusedNumber(row: String): Int =
        focusedCard()?.takeIf { it.startsWith(row) }?.drop(row.length)?.toIntOrNull()
            ?: throw AssertionError("une carte « $row » devrait avoir le focus : ${focusedNow()}")

    private fun focusMovie(i: Int) {
        // Du champ vers la rangée des films : la recherche de focus de Compose est géométrique (le champ est large : elle
        // tombe sur la carte la plus proche, pas forcément la première) ; ▼ ▼ puis ◀ ▶ jusqu'à la carte voulue.
        tap(Key.DirectionDown)
        tap(Key.DirectionDown)
        val delta = i - focusedNumber("F")
        repeat(kotlin.math.abs(delta)) { tap(if (delta > 0) Key.DirectionRight else Key.DirectionLeft) }
        card("Film $i").assertIsFocused()
    }

    // ---------------------------------------------------------------- Entrée

    @Test
    fun the_d_pad_leaves_the_search_field_instead_of_staying_trapped_in_it() {
        start()
        rule.onNodeWithTag(SEARCH_FIELD_TAG).assertIsFocused()

        // Un champ d'une seule ligne n'utilise pas ▲ ▼ : sans sortie, il gardait le focus et la télécommande restait bloquée.
        tap(Key.DirectionDown)
        focusedNumber("C")
        tap(Key.DirectionUp)
        rule.onNodeWithTag(SEARCH_FIELD_TAG).assertIsFocused()
    }
    @Test
    fun first_entry_gives_the_initial_focus_to_the_search_field() {
        start()
        rule.onNodeWithTag(SEARCH_FIELD_TAG).assertIsFocused()
    }

    // ---------------------------------------------------------------- Ouvrir, revenir, rouvrir

    @Test
    fun ok_opens_the_selected_result_exactly_once_and_the_new_screen_gets_the_focus() {
        start()
        focusMovie(2)

        tap(Key.DirectionCenter)

        assertEquals(listOf("m2"), host.opened)
        assertTrue(host.detailOpen)
        rule.onNodeWithTag("detail").assertIsFocused()
    }

    @Test
    fun a_held_ok_opens_the_menu_once_and_never_the_result() {
        start()
        focusMovie(2)

        hold(Key.DirectionCenter, repeats = 4)

        // Appui long = menu des favoris (D21) : ni fiche ni lecture, et un seul menu malgré les répétitions.
        assertTrue(host.opened.isEmpty())
        rule.onAllNodes(hasText("Annuler")).assertCountEquals(1)
    }

    @Test
    fun back_restores_the_query_the_results_and_the_focus_on_the_previous_result_not_on_the_field() {
        start()
        focusMovie(3)
        tap(Key.DirectionCenter)
        rule.onNodeWithTag("detail").assertIsFocused()

        back()

        assertEquals("la requête est conservée", "ab", host.query)
        card("Film 3").assertIsFocused()
        // Le champ (et son clavier) ne reprend pas le focus derrière les résultats.
        assertEquals(ResultRef(SearchSection.MOVIES, "m3"), host.memory.focused)
    }

    @Test
    fun open_navigate_come_back_and_open_another_result() {
        start()
        focusMovie(2)
        tap(Key.DirectionCenter)
        back()
        card("Film 2").assertIsFocused()

        // La navigation à la télécommande fonctionne immédiatement après le retour.
        tap(Key.DirectionRight)
        card("Film 3").assertIsFocused()
        tap(Key.DirectionCenter)
        assertEquals(listOf("m2", "m3"), host.opened)
        rule.onNodeWithTag("detail").assertIsFocused()

        back()
        card("Film 3").assertIsFocused()
        tap(Key.DirectionLeft)
        tap(Key.DirectionLeft)
        card("Film 1").assertIsFocused()
        tap(Key.DirectionCenter)
        assertEquals(listOf("m2", "m3", "m1"), host.opened)
    }

    @Test
    fun opening_a_series_and_a_channel_restores_their_own_focus() {
        start()
        // Série : ▼ ▼ ▼ depuis le champ (le focus tombe sur la carte la plus proche de la rangée).
        tap(Key.DirectionDown)
        tap(Key.DirectionDown)
        tap(Key.DirectionDown)
        val seriesNumber = focusedNumber("S")
        card("Série $seriesNumber").assertIsFocused()
        tap(Key.DirectionCenter)
        assertEquals(listOf("s$seriesNumber"), host.opened)
        back()
        card("Série $seriesNumber").assertIsFocused()

        // Chaîne : ▲ ▲ puis OK lance la lecture de la chaîne (liste complète des résultats).
        tap(Key.DirectionUp)
        tap(Key.DirectionUp)
        val channelNumber = focusedNumber("C")
        card("Chaîne $channelNumber").assertIsFocused()
        tap(Key.DirectionCenter)
        assertEquals(listOf("Chaîne $channelNumber"), host.played)
        back()
        card("Chaîne $channelNumber").assertIsFocused()
    }

    @Test
    fun a_result_that_disappeared_gives_the_initial_focus_back_to_the_field() {
        start()
        focusMovie(2)
        tap(Key.DirectionCenter)
        // Pendant que la fiche est ouverte, une autre requête remplace les résultats.
        host.state = host.state.copy(results = SearchResults(movies = listOf(movie(9))))
        rule.waitForIdle()

        back()

        rule.onNodeWithTag(SEARCH_FIELD_TAG).assertIsFocused()
    }

    // ---------------------------------------------------------------- Mises à jour pendant la navigation

    @Test
    fun a_results_update_while_a_card_has_the_focus_does_not_steal_it() {
        start()
        focusMovie(2)

        // Des résultats arrivent : une chaîne de plus en tête et deux films en fin de rangée.
        val more = SearchResults(
            live = listOf(channel(0)) + results.live,
            movies = results.movies + listOf(movie(7), movie(8)),
            series = results.series,
        )
        host.state = host.state.copy(loading = true, results = more)
        rule.waitForIdle()

        card("Film 2").assertIsFocused()
        tap(Key.DirectionRight)
        card("Film 3").assertIsFocused()
    }

    @Test
    fun a_new_query_in_progress_keeps_the_previous_results_and_the_focus() {
        start()
        focusMovie(2)

        // Nouvelle requête en cours : « loading » avec les résultats précédents encore affichés.
        host.state = host.state.copy(loading = true)
        rule.waitForIdle()
        card("Film 2").assertIsFocused()

        host.state = host.state.copy(loading = false)
        rule.waitForIdle()
        card("Film 2").assertIsFocused()
        tap(Key.DirectionDown)
        focusedNumber("S")
    }

    @Test
    fun no_overlay_intercepts_the_keys_after_coming_back() {
        start()
        focusMovie(2)
        tap(Key.DirectionCenter)
        back()

        // ▲ ▼ ◀ ▶ OK Retour fonctionnent tout de suite.
        card("Film 2").assertIsFocused()
        tap(Key.DirectionUp)
        focusedNumber("C")
        tap(Key.DirectionDown)
        focusedNumber("F")
        val film = focusedNumber("F")
        tap(Key.DirectionRight)
        assertEquals(film + 1, focusedNumber("F"))
        tap(Key.DirectionLeft)
        assertEquals(film, focusedNumber("F"))
        assertEquals(listOf("m2"), host.opened)
    }
}








