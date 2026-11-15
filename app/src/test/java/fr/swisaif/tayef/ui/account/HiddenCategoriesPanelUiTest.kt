package fr.swisaif.tayef.ui.account

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Réglage « Catégories masquées » (ticket #85) sous Robolectric : sections, focus d'ouverture, masquer et réafficher. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class HiddenCategoriesPanelUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val categories = mapOf(
        ContentType.LIVE to listOf(Category("1", "Chaînes fictives A"), Category("2", "Chaînes fictives B")),
        ContentType.MOVIE to listOf(Category("3", "Films fictifs")),
        ContentType.SERIES to emptyList(),
    )

    @Test
    fun `the live section opens first, OK hides or shows a category and the other sections are reachable`() {
        val toggled = mutableListOf<Triple<ContentType, String, Boolean>>()
        val shown = mutableListOf<ContentType>()
        compose.setContent {
            TayefTheme {
                HiddenCategoriesContent(
                    categories = categories,
                    hidden = mapOf(ContentType.LIVE to setOf("2")),
                    onToggle = { type, id, hidden -> toggled += Triple(type, id, hidden) },
                    onShowAll = { shown += it },
                    onDismiss = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Direct · 1").assertIsFocused()
        compose.onNodeWithText("Chaînes fictives A").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Chaînes fictives B · masquée").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Tout réafficher").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Films").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Films fictifs").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(
            listOf(Triple(ContentType.LIVE, "1", true), Triple(ContentType.LIVE, "2", false), Triple(ContentType.MOVIE, "3", true)),
            toggled,
        )
        assertEquals(listOf(ContentType.LIVE), shown)
    }
}
