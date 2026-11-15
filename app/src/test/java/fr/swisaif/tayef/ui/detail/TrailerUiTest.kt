package fr.swisaif.tayef.ui.detail

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.data.MovieDetail
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Fiche d'un film (ticket #89) : badges techniques du serveur et bouton « Bande-annonce » seulement s'il peut s'ouvrir. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class TrailerUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun movie(badges: List<String>) = MovieDetail(
        id = "201", title = "Film fictif", poster = null, backdrop = null, plot = null, genre = null, cast = null,
        director = null, year = "2020", duration = null, rating = null, extension = "mp4", trailer = "abcDEF12_-x", badges = badges,
    )

    @Test
    fun `badges are shown and the trailer button opens the trailer`() {
        var opened = 0
        rule.setContent {
            MovieDetailContent(
                m = movie(listOf("4K", "HDR", "5.1")), record = null, policy = WatchedPolicy(), isFavorite = false, canPlay = true,
                detailFailed = false, onPlay = {}, onToggleFavorite = {}, onTrailer = { opened++ },
            )
        }
        rule.waitForIdle()

        rule.onNodeWithText("4K", substring = true).assertExists()
        rule.onNodeWithText("HDR", substring = true).assertExists()
        rule.onNodeWithText("Bande-annonce").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, opened)
    }

    @Test
    fun `no openable trailer means no button`() {
        rule.setContent {
            MovieDetailContent(
                m = movie(emptyList()), record = null, policy = WatchedPolicy(), isFavorite = false, canPlay = true,
                detailFailed = false, onPlay = {}, onToggleFavorite = {}, onTrailer = null,
            )
        }
        rule.waitForIdle()

        assertEquals(0, rule.onAllNodesWithText("Bande-annonce").fetchSemanticsNodes().size)
    }
}
