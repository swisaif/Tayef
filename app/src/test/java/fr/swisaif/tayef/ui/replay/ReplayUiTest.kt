package fr.swisaif.tayef.ui.replay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.domain.catalog.ArchiveProgramme
import fr.swisaif.tayef.ui.common.ContentContextMenu
import fr.swisaif.tayef.ui.common.ContentMenuState
import fr.swisaif.tayef.ui.common.ContentMenuTarget
import fr.swisaif.tayef.ui.common.LocalReplayActions
import fr.swisaif.tayef.ui.common.ReplayActions
import fr.swisaif.tayef.ui.common.formatTime
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ticket #87, étape 2 : écran « Revoir » (jours, programmes, lecture) et entrée « Revoir » du menu d'une chaîne. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class ReplayUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val start = 1_794_812_400_000L
    private val journal = ArchiveProgramme("Journal", "Résumé fictif", start, start + 1_800_000, "2026-11-16 08:00:00", true)
    private val meteo = ArchiveProgramme("Météo", "", start - 86_400_000, start - 86_400_000 + 600_000, "2026-11-15 08:00:00", null)

    @Test
    fun `days then programmes, and OK plays the programme`() {
        val played = mutableListOf<ArchiveProgramme>()
        val state = ReplayState.Ready(listOf(ReplayDay(20_408, listOf(journal)), ReplayDay(20_407, listOf(meteo))), today = 20_408)
        rule.setContent { TayefTheme { ReplayContent(state) { played += it } } }

        rule.onNodeWithText("Aujourd’hui").assertExists()
        rule.onNodeWithText("Hier").assertExists()
        rule.onNodeWithText("${formatTime(journal.startMs)} – ${formatTime(journal.endMs)}  Journal").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf(journal), played)
    }

    @Test
    fun `a started programme says where it resumes, at the whole minute the address will start`() {
        val positions = mapOf("2026-11-16 08:00:00" to 12 * 60_000L + 40_000L)
        val state = ReplayState.Ready(listOf(ReplayDay(20_408, listOf(journal))), today = 20_408)
        rule.setContent { TayefTheme { ReplayContent(state, positions) {} } }
        rule.onNodeWithText("Commencé, reprise à 12:00 · Résumé fictif").assertExists()
    }

    @Test
    fun `resume position - floored to the minute, nothing when barely started or unknown`() {
        assertEquals(12 * 60_000L, resumePositionMs(journal, mapOf("2026-11-16 08:00:00" to 12 * 60_000L + 40_000L)))
        assertEquals(null, resumePositionMs(journal, mapOf("2026-11-16 08:00:00" to 40_000L)))
        assertEquals(null, resumePositionMs(journal, emptyMap()))
        assertEquals(null, resumePositionMs(journal.copy(serverStart = null), mapOf("2026-11-16 08:00:00" to 12 * 60_000L)))
        assertEquals("jamais au-delà de la dernière minute", 29 * 60_000L, resumePositionMs(journal, mapOf("2026-11-16 08:00:00" to 45 * 60_000L)))
    }

    @Test
    fun `nothing to replay is said plainly`() {
        rule.setContent { TayefTheme { ReplayContent(ReplayState.Empty) {} } }
        rule.onNodeWithText("Le guide de cette chaîne ne donne aucun programme à revoir.").assertExists()
    }

    private fun showMenu(type: ContentType, days: Int?, opened: MutableList<String>) {
        rule.setContent {
            TayefTheme {
                CompositionLocalProvider(LocalReplayActions provides ReplayActions(daysOf = { days }, open = { opened += it.id })) {
                    val state = remember { ContentMenuState().apply { open(ContentMenuTarget(FavoriteItem(type, "42", "Chaîne fictive", sourceId = "fixture-source"))) } }
                    ContentContextMenu(state = state, favoriteKeys = emptySet(), onSetFavorite = { _, _ -> })
                }
            }
        }
    }

    @Test
    fun `a channel announcing an archive offers Revoir in its menu`() {
        val opened = mutableListOf<String>()
        showMenu(ContentType.LIVE, 7, opened)
        rule.waitUntil(5_000) { runCatching { rule.onNodeWithText("Revoir").assertExists() }.isSuccess }
        rule.onNodeWithText("Revoir").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("42"), opened)
    }

    @Test
    fun `no archive, no Revoir`() {
        showMenu(ContentType.LIVE, null, mutableListOf())
        rule.waitForIdle()
        rule.onNodeWithText("Revoir").assertDoesNotExist()
    }
}
