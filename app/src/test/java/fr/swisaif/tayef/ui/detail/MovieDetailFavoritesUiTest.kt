package fr.swisaif.tayef.ui.detail

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.data.MovieDetail
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class MovieHost {
    var detail by mutableStateOf(partial())
    var favorite by mutableStateOf(false)
    var canPlay by mutableStateOf(false)
    var failed by mutableStateOf(false)
    val played = mutableListOf<Long>()
    var toggles = 0

    companion object {
        /** Ce que la route transmet depuis un résultat de recherche : un objet partiel, sans résumé ni distribution. */
        fun partial() = MovieDetail(
            id = "201", title = "Film A", poster = null, backdrop = null, plot = null, genre = null, cast = null,
            director = null, year = null, duration = null, rating = null, extension = null,
        )
    }
}

/**
 * Fiche d'un film ouverte depuis la recherche : l'action Favoris (et son état) est toujours présente, même quand la fiche
 * détaillée n'est pas chargée ou a échoué ; « Lire » seul peut attendre. Contenu réel de l'écran, exécuté sur la JVM.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class MovieDetailFavoritesUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun start(): MovieHost {
        val host = MovieHost()
        rule.setContent {
            MovieDetailContent(
                m = host.detail,
                record = null as ProgressRecord?,
                policy = WatchedPolicy(),
                isFavorite = host.favorite,
                canPlay = host.canPlay,
                detailFailed = host.failed,
                onPlay = { host.played += it },
                onToggleFavorite = { host.toggles++ },
            )
        }
        rule.waitForIdle()
        return host
    }

    private fun click(text: String) {
        rule.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    @Test
    fun `the favorite action is shown while the detail is not loaded, play is the only action waiting`() {
        val host = start()

        rule.onNodeWithText("Ajouter aux favoris").assertExists().assertIsEnabled()
        rule.onNodeWithText("Lire le film").assertExists().assertIsNotEnabled()
        host.canPlay = true
        rule.waitForIdle()
        rule.onNodeWithText("Lire le film").assertIsEnabled()
    }

    @Test
    fun `the favorite action stays usable when the detail failed, and says so`() {
        val host = start()
        host.failed = true
        rule.waitForIdle()

        rule.onNodeWithText("Fiche détaillée indisponible pour le moment : l’essentiel reste accessible.").assertExists()
        click("Ajouter aux favoris")
        assertEquals(1, host.toggles)
    }

    @Test
    fun `the label and the state follow the shared favorite state at once`() {
        val host = start()
        rule.onNodeWithText("Ajouter aux favoris").assertExists()

        host.favorite = true // ajouté depuis un autre écran
        rule.waitForIdle()
        rule.onNodeWithText("Retirer des favoris").assertExists()
        rule.onNodeWithText("Ajouter aux favoris").assertDoesNotExist()

        host.favorite = false
        rule.waitForIdle()
        rule.onNodeWithText("Ajouter aux favoris").assertExists()
    }

    @Test
    fun `the detail arriving later keeps the favorite action and its state`() {
        val host = start()
        host.favorite = true
        rule.waitForIdle()

        host.detail = host.detail.copy(plot = "Résumé", year = "2024", poster = "affiche.png")
        host.canPlay = true
        rule.waitForIdle()

        rule.onNodeWithText("Retirer des favoris").assertExists()
        rule.onNodeWithText("Résumé").assertExists()
    }

    @Test
    fun `play starts from the beginning when nothing was watched`() {
        val host = start()
        host.canPlay = true
        rule.waitForIdle()

        click("Lire le film")

        assertEquals(listOf(0L), host.played)
    }
}

