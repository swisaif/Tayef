package fr.swisaif.tayef.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ticket #94 : « Ajouter un fichier de sous-titres… » et « Retirer le fichier ajouté » seulement quand c'est possible. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class SubtitleFileRowsUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(add: (() -> Unit)?, remove: (() -> Unit)?) {
        rule.setContent {
            TayefTheme {
                AudioSubtitlesPanel(
                    audio = emptyList(),
                    subtitles = emptyList(),
                    subtitlesEnabled = false,
                    onSelectAudio = {},
                    onSelectSubtitle = {},
                    onDisableSubtitles = {},
                    onOpenSettings = {},
                    onAddSubtitleFile = add,
                    onRemoveSubtitleFile = remove,
                )
            }
        }
    }

    @Test
    fun `without a file picker nor an added file, no extra row`() {
        show(null, null)
        rule.onNodeWithText("Ajouter un fichier de sous-titres…").assertDoesNotExist()
        rule.onNodeWithText("Retirer le fichier ajouté").assertDoesNotExist()
    }

    @Test
    fun `the rows call their actions`() {
        var added = 0
        var removed = 0
        show({ added++ }, { removed++ })
        rule.onNodeWithText("Ajouter un fichier de sous-titres…").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("Retirer le fichier ajouté").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, added)
        assertEquals(1, removed)
    }
}
