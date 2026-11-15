package fr.swisaif.tayef.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Liste des chaînes du lecteur avec les groupes du Direct (ticket #90) : parcourir un groupe, y choisir une chaîne. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class ChannelGroupsUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun channel(id: String, number: Int, title: String) =
        PlayItem(title, "https://example.invalid/live/$id.ts", liveStreamId = id, number = number)

    private val queue = listOf(channel("1", 1, "Chaîne fictive un"), channel("2", 2, "Chaîne fictive deux"))
    private val news = listOf(channel("7", 7, "Info fictive"), channel("2", 2, "Chaîne fictive deux"))

    @Test
    fun `the current list opens first, a group shows its channels and a choice there plays from that group`() {
        val browsed = mutableListOf<GroupId?>()
        val chosen = mutableListOf<Int>()
        var group by mutableStateOf<GroupId?>(null)
        compose.setContent {
            TayefTheme {
                ChannelListPanel(
                    items = queue,
                    currentIndex = 1,
                    lastIndex = null,
                    onSelect = {},
                    groups = listOf(GroupId.LIVE_NEWS, GroupId.LIVE_ALL),
                    browsedGroup = group,
                    groupItems = if (group == GroupId.LIVE_NEWS) news else null,
                    onBrowseGroup = { browsed += it; group = it },
                    onSelectInGroup = { chosen += it },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Liste en cours").assertExists()
        compose.onNodeWithText("2 · Chaîne fictive deux").assertIsFocused()

        compose.onNodeWithText("Actualités et généralistes").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("2 · Chaîne fictive deux").assertIsFocused()
        compose.onNodeWithText("7 · Info fictive").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf<GroupId?>(GroupId.LIVE_NEWS), browsed)
        assertEquals(listOf(0), chosen)
    }
}
