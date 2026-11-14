package fr.swisaif.tayef.ui.common

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.getBoundsInRoot
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.ui.design.ContentCard
import fr.swisaif.tayef.ui.detail.FavoriteButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Menu d'appui long, icône de favori et bouton des fiches dans les deux langues : libellés issus des ressources FR ou AR,
 * icône de favori dans le coin « fin » de la miniature (à droite en français, à gauche en arabe : RTL réel).
 */
@OptIn(ExperimentalTestApi::class)
abstract class FavoritesLocaleUiTestBase(private val rtl: Boolean) {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int) = rule.activity.getString(id)

    private val source = "fixture-source"
    private val favoriteItem = FavoriteItem(ContentType.MOVIE, "m1", "Film A", sourceId = source)

    @Test
    fun the_menu_actions_use_the_texts_of_the_current_language() {
        val state = ContentMenuState()
        rule.setContent {
            ContentContextMenu(
                state = state,
                favoriteKeys = emptySet(),
                onSetFavorite = { _, _ -> },
                onRemoveFromHistory = { },
            )
        }
        rule.runOnUiThread { state.open(ContentMenuTarget(favoriteItem, HistoryKey(source, ContentType.MOVIE, "m1"))) }
        rule.waitForIdle()

        rule.onNodeWithText(str(R.string.menu_history_remove)).assertExists()
        rule.onNodeWithText(str(R.string.action_favorite)).assertExists()
        rule.onNodeWithText(str(R.string.action_cancel)).assertExists()
        if (rtl) {
            assertTrue("libellé arabe", str(R.string.menu_history_remove).any { it in '\u0600'..'\u06FF' })
        } else {
            assertEquals("Retirer de l’historique", str(R.string.menu_history_remove))
        }
    }

    @Test
    fun the_detail_button_shows_the_add_label_then_the_remove_label_following_the_real_state() {
        var favorite by mutableStateOf(false)
        rule.setContent { FavoriteButton(isFavorite = favorite, onClick = {}) }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.action_favorite)).assertExists()

        rule.runOnUiThread { favorite = true }
        rule.waitForIdle()

        rule.onNodeWithText(str(R.string.action_favorite_remove)).assertExists()
        rule.onNodeWithText(str(R.string.action_favorite)).assertDoesNotExist()
    }

    @Test
    fun the_favorite_icon_sits_in_the_end_corner_of_the_thumbnail() {
        rule.setContent {
            ContentCard(title = "Film A", image = null, onClick = {}, isFavorite = true, modifier = Modifier.testTag("card"))
        }
        rule.waitForIdle()

        val card = rule.onNodeWithTag("card").getBoundsInRoot()
        val badge = rule.onNode(hasContentDescription(str(R.string.favorite_description)), useUnmergedTree = true).getBoundsInRoot()
        val cardCenter = (card.left + card.right) / 2
        val badgeCenter = (badge.left + badge.right) / 2

        if (rtl) {
            assertTrue("RTL : le cœur est dans le coin de fin, à gauche ($badgeCenter < $cardCenter)", badgeCenter < cardCenter)
        } else {
            assertTrue("LTR : le cœur est dans le coin de fin, à droite ($badgeCenter > $cardCenter)", badgeCenter > cardCenter)
        }
        assertTrue("le cœur reste dans la moitié haute de la miniature", badge.bottom < card.top + (card.bottom - card.top) / 2)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class FavoritesLocaleFrenchUiTest : FavoritesLocaleUiTestBase(rtl = false)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-ldrtl-w960dp-h540dp-xhdpi")
class FavoritesLocaleArabicRtlUiTest : FavoritesLocaleUiTestBase(rtl = true)



