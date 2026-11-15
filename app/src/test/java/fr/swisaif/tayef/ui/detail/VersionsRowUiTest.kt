package fr.swisaif.tayef.ui.detail

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** « Versions » dans la fiche (ticket #109) : libellés de langue, version courante, OK ouvre une autre version. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class VersionsRowUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun movie(id: String, title: String) = CatalogItem(id, title, null, ContentType.MOVIE, categoryId = "10")

    @Test
    fun `the versions are labelled by language and OK opens another one`() {
        val opened = mutableListOf<String>()
        val versions = listOf(movie("1", "FR - Titre fictif"), movie("2", "AR - 4K - Titre fictif")).map(VersionChoice::of)
        compose.setContent { TayefTheme { VersionsRow(versions, currentId = "1", onOpen = { opened += it.id }) } }
        compose.waitForIdle()

        compose.onNodeWithText("Versions").assertExists()
        compose.onNodeWithText("FR").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("AR · 4K").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals("la version affichée ne se rouvre pas", listOf("2"), opened)
    }

    @Test
    fun `a single version shows nothing`() {
        compose.setContent { TayefTheme { VersionsRow(listOf(VersionChoice.of(movie("1", "FR - Titre fictif"))), currentId = "1", onOpen = {}) } }
        compose.waitForIdle()

        assertEquals(0, compose.onAllNodesWithText("Versions").fetchSemanticsNodes().size)
    }
}
