package fr.swisaif.tayef.ui.account

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import fr.swisaif.tayef.data.GuideCheck
import fr.swisaif.tayef.domain.catalog.ArchiveProgramme
import fr.swisaif.tayef.domain.catalog.GuideReport
import fr.swisaif.tayef.ui.common.formatTime
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ticket #88 : page « Test du guide », lisible sur une photo, valeurs absentes dites « inconnu ». */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class GuideCheckUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val start = 1_794_812_400_000L
    private val journal = ArchiveProgramme("Journal", "", start, start + 1_800_000, "2026-11-16 09:00:00", null)

    @Test
    fun `the measures are shown with the server and device clocks and an example to compare`() {
        val report = GuideReport(
            sampled = 20, failed = 1, withGuide = 14, withCurrent = 12, pastHours = 72, futureHours = 24, programmes = 180,
            bytes = 45_000, elapsedMs = 400, serverOffsetMinutes = 60, example = "Chaîne fictive" to journal,
        )
        rule.setContent { TayefTheme { Column { GuideCheckStatus(GuideCheckState.Done(GuideCheck(4_532, 812, report), deviceOffsetMinutes = 60)) } } }

        rule.onNodeWithText("812 / 4532").assertExists()
        rule.onNodeWithText("14 / 20").assertExists()
        rule.onNodeWithText("12 / 20").assertExists()
        rule.onNodeWithText("72 h / 24 h").assertExists()
        rule.onNodeWithText("180").assertExists()
        rule.onNodeWithText("UTC+01:00 (appareil : UTC+01:00)").assertExists()
        rule.onNodeWithText("Chaîne fictive : Journal (${formatTime(journal.startMs)} – ${formatTime(journal.endMs)})").assertExists()
        rule.onNodeWithText("Chaînes sans réponse").assertExists()
    }

    @Test
    fun `missing measures are said unknown, never invented`() {
        val report = GuideReport(3, 0, 0, 0, null, null, null, 120, 90, null, null)
        rule.setContent { TayefTheme { Column { GuideCheckStatus(GuideCheckState.Done(GuideCheck(3, 0, report), deviceOffsetMinutes = 0)) } } }
        rule.onNodeWithText("inconnu h / inconnu h").assertExists()
        rule.onNodeWithText("inconnu (appareil : UTC+00:00)").assertExists()
        rule.onNodeWithText("Exemple à comparer à l’image").assertDoesNotExist()
        rule.onNodeWithText("Chaînes sans réponse").assertDoesNotExist()
    }

    @Test
    fun `offsets are written plainly`() {
        assertEquals("UTC+01:00", utcOffsetLabel(60))
        assertEquals("UTC−05:30", utcOffsetLabel(-330))
        assertEquals("UTC+00:00", utcOffsetLabel(0))
    }
}
