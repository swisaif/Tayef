package fr.swisaif.tayef.ui.browse

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.catalog.BrowseFamily
import fr.swisaif.tayef.domain.catalog.BrowseQueries
import fr.swisaif.tayef.domain.catalog.BrowseSelection
import fr.swisaif.tayef.domain.catalog.CatalogLayoutBuilder
import fr.swisaif.tayef.domain.catalog.FilterDimension
import fr.swisaif.tayef.domain.catalog.FilterKey
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.catalog.Subset
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Composants de la navigation par groupes sous Robolectric : raccourcis, barre Recherche · Filtres · Favoris, panneau de
 * filtres (focus à l'ouverture, un filtre par dimension, liste de catégories recherchable). Libellés FR.
 */
@RunWith(RobolectricTestRunner::class)
// Écran TV (1920 × 1080 en xhdpi) : sur l'écran de téléphone par défaut, la barre et les panneaux sortaient du cadre.
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class BrowseComponentsUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun cats(vararg p: Pair<String, String>) = p.map { Category(it.first, it.second) }

    private val seriesGroup = CatalogLayoutBuilder.build(
        ContentType.SERIES,
        cats("1" to "NETFLIX | EN", "2" to "FR | Séries", "3" to "Apple TV+ | EN"),
        mapOf("1" to 5, "2" to 6, "3" to 7),
    ).group(GroupId.SERIES)!!

    private val manyCategories = (1..12).map { "$it" to "Genre numéro $it" } + ("13" to "Western spaghetti")
    // Une catégorie arabe en plus : sans elle, « Autres catégories » contiendrait tout et serait omis (doublon de Derniers films).
    private val otherGroup = CatalogLayoutBuilder.build(
        ContentType.MOVIE,
        cats(*(manyCategories + ("99" to "AR | Action")).toTypedArray()),
        manyCategories.associate { it.first to 3 } + ("99" to 3),
    ).group(GroupId.OTHER_MOVIES)!!

    @Test
    fun `the three video shortcuts are displayed in order and a click chooses the group`() {
        val chosen = mutableListOf<GroupId>()
        val shortcuts = BrowseQueries.shortcuts(BrowseFamily.SERIES, emptyMap()) + BrowseQueries.shortcuts(BrowseFamily.MOVIES, emptyMap())
        compose.setContent {
            TayefTheme {
                ShortcutBar(shortcuts, selected = GroupId.MOVIES_LATEST, onSelect = { chosen += it }, selectedFocus = remember { FocusRequester() })
            }
        }

        compose.onNodeWithText("Dernières séries").assertIsDisplayed()
                compose.onNodeWithText("Derniers films").assertIsDisplayed()
        compose.onNodeWithText("Dernières séries").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Derniers films").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf(GroupId.SERIES, GroupId.MOVIES_LATEST), chosen)
    }

    @Test
    fun `search and filters stay reachable, the scope is shown and active filters can be reset`() {
        var selection by mutableStateOf(BrowseSelection(GroupId.SERIES))
        var searched = 0
        var filtersOpened = 0
        var reset = 0
        val netflix = seriesGroup.filters.first { it.key == FilterKey.PLATFORM_NETFLIX }
        compose.setContent {
            TayefTheme {
                BrowseToolbar(
                    selection = selection,
                    group = seriesGroup,
                    scopeLabel = "Séries",
                    live = false,
                    resumeCount = 2,
                    onSearch = { searched++ },
                    onOpenFilters = { filtersOpened++ },
                    onToggleSubset = { selection = selection.withSubset(it) },
                    onResume = {},
                    onReset = { reset++; selection = selection.reset() },
                )
            }
        }

        compose.onNodeWithText("Rechercher").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Filtres").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Dans : Séries").assertIsDisplayed()
        compose.onNodeWithText("Reprendre").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Réinitialiser").fetchSemanticsNodes().size)
        assertEquals(listOf(1, 1), listOf(searched, filtersOpened))

        selection = selection.toggle(netflix).withSubset(Subset.FAVORITES)
        compose.waitForIdle()
        compose.onNodeWithText("Filtres (1)").assertIsDisplayed()
        compose.onNodeWithText("Réinitialiser").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        assertEquals(1, reset)
        assertEquals(0, compose.onAllNodesWithText("Réinitialiser").fetchSemanticsNodes().size)
        compose.onNodeWithText("Filtres").assertIsDisplayed()
    }

    @Test
    fun `a group without any relevant filter shows no Filters button, live shows Recents instead of Resume`() {
        val noFilters = CatalogLayoutBuilder.build(ContentType.SERIES, cats("1" to "Séries 2024"), mapOf("1" to 4)).group(GroupId.SERIES)!!
        compose.setContent {
            TayefTheme {
                Column {
                    BrowseToolbar(BrowseSelection(GroupId.SERIES), noFilters, "Séries", live = true, resumeCount = 3, onSearch = {}, onOpenFilters = {}, onToggleSubset = {}, onResume = {}, onReset = {})
                }
            }
        }

        assertEquals(0, compose.onAllNodesWithText("Filtres").fetchSemanticsNodes().size)
        compose.onNodeWithText("Récentes").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Reprendre").fetchSemanticsNodes().size)
        compose.onNodeWithText("Favoris").assertIsDisplayed()
    }

    @Test
    fun `the filter panel gives the first filter the focus and one value per dimension is chosen`() {
        val toggled = mutableListOf<String>()
        val cleared = mutableListOf<FilterDimension>()
        compose.setContent {
            TayefTheme {
                FilterPanelContent(seriesGroup, BrowseSelection(GroupId.SERIES), onToggle = { toggled += it.id }, onClear = { cleared += it }, onReset = {}, onDismiss = {})
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Langue").assertIsDisplayed()
        compose.onNodeWithText("Plateforme").assertIsDisplayed()
        compose.onAllNodesWithText("Tous")[0].assertIsFocused()
        compose.onNodeWithText("Anglais / International").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Netflix").performSemanticsAction(SemanticsActions.OnClick)
        compose.onAllNodesWithText("Tous")[1].performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf("lang:en", "platform:netflix"), toggled)
        assertEquals(listOf(FilterDimension.PLATFORM), cleared)
        compose.onNodeWithText("Regroupements d’après le nom des catégories de votre source. Aucun lien avec les marques citées.").assertIsDisplayed()
    }

    @Test
    fun `the order section comes after the filters and chooses the source order`() {
        val chosen = mutableListOf<Boolean>()
        compose.setContent {
            TayefTheme {
                FilterPanelContent(
                    seriesGroup, BrowseSelection(GroupId.SERIES), onToggle = {}, onClear = {}, onReset = {}, onDismiss = {},
                    sourceOrder = false, onSourceOrder = { chosen += it },
                )
            }
        }
        compose.waitForIdle()

        compose.onAllNodesWithText("Tous")[0].assertIsFocused()
        compose.onNodeWithText("Ordre").assertExists()
        compose.onNodeWithText("Ordre de la source").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Ajouts récents").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf(true, false), chosen)
    }

    @Test
    fun `done closes the panel and reset is offered only when a filter is active`() {
        var dismissed = 0
        var selection by mutableStateOf(BrowseSelection(GroupId.SERIES))
        compose.setContent {
            TayefTheme {
                FilterPanelContent(seriesGroup, selection, onToggle = {}, onClear = {}, onReset = { selection = selection.reset() }, onDismiss = { dismissed++ })
            }
        }
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("Réinitialiser").fetchSemanticsNodes().size)

        selection = selection.toggle(seriesGroup.filters.first())
        compose.waitForIdle()
        compose.onNodeWithText("Réinitialiser").assertIsDisplayed()
        compose.onNodeWithText("Terminé").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(1, dismissed)
    }

    @Test
    fun `a long category list is searchable, keeps original names and filters on the normalized name`() {
        val toggled = mutableListOf<String>()
        compose.setContent {
            TayefTheme {
                FilterPanelContent(otherGroup, BrowseSelection(GroupId.OTHER_MOVIES), onToggle = { toggled += it.id }, onClear = {}, onReset = {}, onDismiss = {})
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Filtrer les catégories").assertIsDisplayed()
        compose.onNodeWithText("Genre numéro 1 · 3").assertIsDisplayed()
        compose.onNodeWithText("Western spaghetti · 3").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf("category:13"), toggled)
        assertTrue("noms d'origine conservés", otherGroup.filters.any { it.categoryName == "Western spaghetti" })
    }

    // ------------------------------------------------------------ Ticket #67 : un seul OK, « Terminé » toujours visible

    @Test
    fun `picking a sub category applies it and closes the panel in one ok`() {
        val events = mutableListOf<String>()
        compose.setContent {
            TayefTheme {
                FilterPanelContent(
                    otherGroup, BrowseSelection(GroupId.OTHER_MOVIES),
                    onToggle = { events += "toggle:${it.id}" }, onClear = { events += "clear:$it" }, onReset = {},
                    onDismiss = { events += "dismiss" }, onPicked = { events += "picked" },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Western spaghetti · 3").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals("filtre appliqué puis panneau fermé, jamais « Terminé » nécessaire", listOf("toggle:category:13", "picked"), events)
    }

    @Test
    fun `choosing all sub categories also closes the panel`() {
        val events = mutableListOf<String>()
        compose.setContent {
            TayefTheme {
                FilterPanelContent(
                    otherGroup, BrowseSelection(GroupId.OTHER_MOVIES),
                    onToggle = {}, onClear = { events += "clear:$it" }, onReset = {}, onDismiss = {}, onPicked = { events += "picked" },
                )
            }
        }
        compose.waitForIdle()

        compose.onAllNodesWithText("Tous")[0].performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf("clear:${FilterDimension.CATEGORY}", "picked"), events)
    }

    @Test
    fun `other dimensions keep the panel open to combine filters`() {
        var picked = 0
        val toggled = mutableListOf<String>()
        compose.setContent {
            TayefTheme {
                FilterPanelContent(
                    seriesGroup, BrowseSelection(GroupId.SERIES),
                    onToggle = { toggled += it.id }, onClear = {}, onReset = {}, onDismiss = {}, onPicked = { picked++ },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Netflix").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf("platform:netflix"), toggled)
        assertEquals("le panneau reste ouvert", 0, picked)
    }

    @Test
    fun `done is in the header, visible above a long list without scrolling`() {
        compose.setContent {
            TayefTheme {
                FilterPanelContent(otherGroup, BrowseSelection(GroupId.OTHER_MOVIES), onToggle = {}, onClear = {}, onReset = {}, onDismiss = {})
            }
        }
        compose.waitForIdle()

        val done = compose.onNodeWithText("Terminé").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val firstChip = compose.onNodeWithText("Genre numéro 1 · 3").fetchSemanticsNode().boundsInRoot
        assertTrue("« Terminé » au-dessus de la liste", done.bottom <= firstChip.top)
        compose.onNodeWithText("Retour pour fermer").assertIsDisplayed()
    }
}
