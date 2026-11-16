package fr.swisaif.tayef.ui.account

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.data.SpeedTest
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.ui.theme.TayefTheme
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ticket #91 : page « Test de débit » (sans film : test impossible) et affichage du résultat. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class SpeedTestUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `without a movie the test says it cannot run`() {
        compose.setContent {
            TayefTheme { Column { SpeedTestDetail(findUrl = { null }, speedTest = SpeedTest(OkHttpClient(), FakeClock()), firstFocus = FocusRequester()) } }
        }
        compose.onNodeWithText("Lancer le test").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Aucun film dans le catalogue : test impossible.").assertExists() }.isSuccess }
        compose.onNodeWithText("Lancer le test").assertExists()
    }

    @Test
    fun `the result shows rate, response time and data received`() {
        compose.setContent {
            TayefTheme { Column { SpeedTestStatus(SpeedTestState.Done(SpeedTest.Result(bytes = 52_500_000, transferMs = 10_000, latencyMs = 180))) } }
        }
        compose.onNodeWithText("42,0 Mbit/s").assertExists()
        compose.onNodeWithText("180 ms").assertExists()
        compose.onNodeWithText("Temps de réponse").assertExists()
    }
}
