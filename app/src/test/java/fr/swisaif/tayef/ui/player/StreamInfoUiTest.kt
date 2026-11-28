package fr.swisaif.tayef.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import fr.swisaif.tayef.domain.player.ChannelLayout
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ticket #91 : « Infos du flux » n'affiche que les valeurs annoncées, et le dit quand il n'y en a encore aucune. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class StreamInfoUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `announced values are shown, missing ones are not`() {
        compose.setContent {
            TayefTheme {
                StreamInfoContent(
                    StreamSnapshot(
                        width = 1920, height = 1080, frameRate = 25f, videoCodec = "H.264", videoCodecs = "avc1.640028",
                        audioCodec = "AAC", audioChannels = ChannelLayout.Stereo, audioSampleRate = 48_000,
                        bufferedMs = 12_400, bandwidthBps = 18_300_000, droppedFrames = 3,
                    ),
                )
            }
        }
        compose.onNodeWithText("1920 × 1080").assertExists()
        compose.onNodeWithText("25").assertExists()
        compose.onNodeWithText("H.264 · avc1.640028").assertExists()
        compose.onNodeWithText("AAC · stéréo · 48,0 kHz").assertExists()
        compose.onNodeWithText("12,4 s").assertExists()
        compose.onNodeWithText("18,3 Mbit/s").assertExists()
        compose.onNodeWithText("3").assertExists()
        compose.onNodeWithText("Débit vidéo annoncé").assertDoesNotExist()
        compose.onNodeWithText("Décodeur vidéo").assertDoesNotExist()
    }

    @Test
    fun `a replayed programme tells how it moves and which archive address form is used, never the address`() {
        compose.setContent { TayefTheme { StreamInfoContent(StreamSnapshot(replaySeekable = false, replayQueryForm = true)) } }
        compose.onNodeWithText("Avance / retour").assertExists()
        compose.onNodeWithText("À la minute (nouvelle adresse)").assertExists()
        compose.onNodeWithText("Adresse d’archive").assertExists()
        compose.onNodeWithText("Forme requête (secours)").assertExists()
    }

    @Test
    fun `outside a replay, no catch up line`() {
        compose.setContent { TayefTheme { StreamInfoContent(StreamSnapshot(width = 1920, height = 1080)) } }
        compose.onNodeWithText("Avance / retour").assertDoesNotExist()
        compose.onNodeWithText("Adresse d’archive").assertDoesNotExist()
    }

    @Test
    fun `nothing announced yet`() {
        compose.setContent { TayefTheme { StreamInfoContent(StreamSnapshot()) } }
        compose.onNodeWithText("Aucune information du flux pour le moment.").assertExists()
    }
}
