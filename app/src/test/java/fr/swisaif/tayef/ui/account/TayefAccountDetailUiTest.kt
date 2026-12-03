package fr.swisaif.tayef.ui.account

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.dp
import fr.swisaif.tayef.data.TayefAccountUiState
import fr.swisaif.tayef.data.TayefSyncStatus
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Page « Compte Tayef » à la télécommande (#172) : la ligne d'action garde le focus quand l'état change (Relier →
 * préparation → code affiché → reliée → déliée → échec), OK déclenche l'action de l'état courant, et le code s'affiche
 * en deux groupes. Contenu réel de la page ([TayefAccountDetail]) sur la JVM ; ne prouve pas le comportement du
 * micrologiciel de la Xiaomi Box.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class TayefAccountDetailUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf<TayefAccountUiState>(TayefAccountUiState.Unlinked)
    private var status by mutableStateOf(TayefSyncStatus())
    private val actions = mutableListOf<String>()
    private val focus = FocusRequester()

    private fun start() {
        rule.setContent {
            TayefTheme {
                // Comme l'écran : le menu des pages vient d'abord dans l'ordre du focus. Si la ligne d'action perdait le
                // focus, la vue le rendrait à ce menu, et le test le verrait.
                Row {
                    SettingsRow(label = "Menu", onClick = {}, modifier = Modifier.width(240.dp))
                    Column(Modifier.weight(1f)) {
                        TayefAccountDetail(
                            state = state,
                            syncStatus = status,
                            onLink = { actions += "relier" },
                            onCancel = { actions += "annuler" },
                            onUnlink = { actions += "délier" },
                            firstFocus = focus,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle { focus.requestFocus() }
        rule.waitForIdle()
    }

    private fun becomes(next: TayefAccountUiState) {
        rule.runOnIdle { state = next }
        rule.waitForIdle()
    }

    /** OK de la télécommande, reçu par l'élément qui a le focus (comme sur la box). */
    private fun pressOk() {
        rule.onRoot().performKeyInput { keyDown(Key.DirectionCenter) }
        rule.waitForIdle()
        rule.onRoot().performKeyInput { keyUp(Key.DirectionCenter) }
        rule.waitForIdle()
    }

    @Test
    fun `the action row keeps the focus through every state and OK does what it says`() {
        start()
        rule.onNodeWithText("Relier cette box").assertIsFocused()
        pressOk()

        becomes(TayefAccountUiState.Linking)
        rule.onNodeWithText("Annuler").assertIsFocused()

        becomes(TayefAccountUiState.Pairing("ABCDEFGH", "https://example.invalid"))
        rule.onNodeWithText("ABCD-EFGH", substring = true).assertExists()
        rule.onNodeWithText("https://example.invalid", substring = true).assertExists()
        rule.onNodeWithText("Annuler").assertIsFocused()
        pressOk()

        becomes(TayefAccountUiState.Linked("ami@example.invalid", "Salon"))
        rule.onNodeWithText("Délier cette box").assertIsFocused()
        rule.onNodeWithText("Pas encore synchronisée.").assertExists()
        pressOk()

        becomes(TayefAccountUiState.Unlinked)
        rule.onNodeWithText("Relier cette box").assertIsFocused()

        becomes(TayefAccountUiState.Failed("expired_token"))
        rule.onNodeWithText("Le code a expiré.").assertExists()
        rule.onNodeWithText("Réessayer").assertIsFocused()
        pressOk()

        assertEquals(listOf("relier", "annuler", "délier", "relier"), actions)
    }

    @Test
    fun `a sync problem is shown in words on the page, and the row cannot act before the link is read`() {
        state = TayefAccountUiState.Loading
        start()
        rule.onNodeWithText("Relier cette box").assertIsNotEnabled()

        becomes(TayefAccountUiState.Linked("ami@example.invalid", "Salon"))
        rule.runOnIdle { status = TayefSyncStatus(errorCode = "network_error") }
        rule.waitForIdle()
        rule.onNodeWithText("Synchronisation interrompue. Le serveur Tayef ne répond pas. Nouvel essai plus tard.").assertExists()
    }
}
