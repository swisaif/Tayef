package fr.swisaif.tayef.ui.detail

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import fr.swisaif.tayef.data.Episode
import fr.swisaif.tayef.data.SeriesDetail
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Liste des épisodes d'une fiche série à la télécommande (ticket #13) : Bas sur le dernier épisode garde le focus, sans
 * bouclage ni perte, même en appui prolongé ; Haut remonte aussitôt ; OK ouvre l'épisode focalisé. Contenu réel de
 * l'écran ([SeriesContent]), exécuté sur la JVM avec des épisodes fictifs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class SeriesEpisodesFocusUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val played = mutableListOf<String>()
    private var season by mutableIntStateOf(1)
    private var restoreId by mutableStateOf<String?>(null)

    private fun episode(season: Int, n: Int) = Episode(
        id = "e$season-$n", season = season, number = n, title = "Titre S${season}E$n",
        plot = null, image = null, duration = null, extension = "mp4",
    )

    private fun series(counts: Map<Int, Int>) = SeriesDetail(
        id = "fixture_series", title = "Série fictive", cover = null, backdrop = null, plot = null, genre = null,
        cast = null, year = null, rating = null,
        seasons = counts.mapValues { (s, count) -> List(count) { episode(s, it + 1) } },
    )

    private fun start(counts: Map<Int, Int>, restore: String? = null) {
        restoreId = restore
        val detail = series(counts)
        rule.setContent {
            SeriesContent(
                series = detail,
                season = season,
                episodesStatus = EpisodesStatus.Ready,
                isFavorite = false,
                completed = false,
                resumeEpisode = null,
                restoreEpisodeId = restoreId,
                policy = WatchedPolicy(),
                recordOf = { null },
                onSeason = { season = it },
                onEpisodeFocused = { restoreId = it.id },
                onPlayEpisode = { played += it.id },
                onResumeSeries = {},
                onFavorite = {},
                onRetry = {},
            )
        }
        rule.waitForIdle()
    }

    private fun tap(key: Key) {
        rule.onRoot().performKeyInput { keyDown(key) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(key) }
        rule.waitForIdle()
    }

    /** Appui prolongé : l'appui, [repeats] répétitions, puis le relâchement. */
    private fun hold(key: Key, repeats: Int) {
        fun send(action: Int, count: Int) {
            rule.onRoot().performKeyPress(ComposeKeyEvent(AndroidKeyEvent(0L, 0L, action, key.nativeKeyCode, count)))
            rule.waitForIdle()
        }
        send(AndroidKeyEvent.ACTION_DOWN, 0)
        for (count in 1..repeats) send(AndroidKeyEvent.ACTION_DOWN, count)
        send(AndroidKeyEvent.ACTION_UP, 0)
    }

    /** Titre de l'épisode focalisé, ou une description de ce qui a le focus (message d'échec exploitable). */
    private fun focused(): String {
        val nodes = rule.onAllNodes(isFocused(), useUnmergedTree = false).fetchSemanticsNodes()
        if (nodes.isEmpty()) return "aucun nœud focalisé"
        return nodes.joinToString(" ; ") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
                ?.let { text -> Regex("Titre S\\d+E\\d+").find(text)?.value ?: text }
                ?: "autre (${node.boundsInRoot})"
        }
    }

    @Test
    fun `down on the last episode keeps the focus there`() {
        start(mapOf(1 to 12), restore = "e1-12")
        assertEquals("Titre S1E12", focused())

        repeat(3) { tap(Key.DirectionDown) }

        assertEquals("Titre S1E12", focused())
    }

    @Test
    fun `walking down the whole list never loses the focus and stops on the last episode`() {
        start(mapOf(1 to 12))
        assertEquals("Titre S1E1", focused())

        repeat(15) { tap(Key.DirectionDown) }

        assertEquals("Titre S1E12", focused())
    }

    @Test
    fun `holding down on the last episode keeps the focus there`() {
        start(mapOf(1 to 12), restore = "e1-12")

        hold(Key.DirectionDown, repeats = 10)

        assertEquals("Titre S1E12", focused())
    }

    @Test
    fun `up right after the bottom goes back to the previous episode`() {
        start(mapOf(1 to 12), restore = "e1-12")
        repeat(2) { tap(Key.DirectionDown) }

        tap(Key.DirectionUp)

        assertEquals("Titre S1E11", focused())
    }

    @Test
    fun `ok on the last episode after pressing down plays that episode`() {
        start(mapOf(1 to 12), restore = "e1-12")
        tap(Key.DirectionDown)

        tap(Key.DirectionCenter)

        assertEquals(listOf("e1-12"), played)
    }

    @Test
    fun `a single episode keeps the focus on down`() {
        start(mapOf(1 to 1))

        repeat(2) { tap(Key.DirectionDown) }

        assertEquals("Titre S1E1", focused())
    }

    @Test
    fun `the last episode of a short season also keeps the focus`() {
        start(mapOf(1 to 3, 2 to 2))

        repeat(5) { tap(Key.DirectionDown) }

        assertEquals("Titre S1E3", focused())
    }
}
