package fr.swisaif.tayef.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.domain.session.ExpiryNotice
import fr.swisaif.tayef.ui.common.formatDate
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ticket #96 : texte du rappel (aujourd'hui, demain, dans N jours, avec la date du serveur) et « Fermer ». */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class ExpiryBannerUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val expiresAt = 1_795_000_000_000L
    private val date = formatDate((expiresAt / 1000).toString())!!

    @Test
    fun `the reminder names the days left and the date, and closes`() {
        var dismissed = 0
        compose.setContent { TayefTheme { ExpiryBanner(ExpiryNotice(expiresAt, 3), onDismiss = { dismissed++ }) } }

        compose.onNodeWithText("Votre abonnement se termine dans 3 jours ($date).").assertExists()
        compose.onNodeWithText("Fermer").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, dismissed)
    }

    @Test
    fun `today and tomorrow are said in words`() {
        compose.setContent {
            TayefTheme {
                androidx.compose.foundation.layout.Column {
                    ExpiryBanner(ExpiryNotice(expiresAt, 0), onDismiss = {})
                    ExpiryBanner(ExpiryNotice(expiresAt, 1), onDismiss = {})
                }
            }
        }
        compose.onNodeWithText("Votre abonnement se termine aujourd’hui ($date).").assertExists()
        compose.onNodeWithText("Votre abonnement se termine demain ($date).").assertExists()
    }
}
