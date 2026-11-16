package fr.swisaif.tayef.ui.search

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.ui.theme.TayefTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale

/** Ticket #95 : bouton micro seulement avec un service vocal ; il lance la recherche vocale ; intention demandée. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w960dp-h540dp-xhdpi")
class VoiceSearchUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(voice: (() -> Unit)?) {
        rule.setContent {
            TayefTheme {
                SearchContent(
                    query = "",
                    onQueryChange = {},
                    state = SearchViewModel.UiState(),
                    memory = SearchScreenMemory(),
                    sourceId = "fixture-source",
                    progress = emptyMap(),
                    policy = WatchedPolicy(),
                    liveItems = { emptyList() },
                    onOpen = {},
                    onPlay = { _, _, _, _ -> },
                    voiceSearch = voice,
                )
            }
        }
    }

    @Test
    fun `without a voice service there is no microphone button`() {
        show(null)
        rule.onNodeWithTag(VOICE_SEARCH_TAG).assertDoesNotExist()
    }

    @Test
    fun `the microphone button starts the voice search`() {
        var started = 0
        show { started++ }
        rule.onNodeWithText("Dicter").assertExists()
        rule.onNodeWithTag(VOICE_SEARCH_TAG).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, started)
    }

    @Test
    fun `availability follows the system voice service and the request asks the interface language`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertFalse(VoiceSearch.isAvailable(context))
        shadowOf(context.packageManager).addResolveInfoForIntent(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH),
            ResolveInfo().apply { activityInfo = ActivityInfo().apply { packageName = "fictif.voix"; name = "Reconnaissance" } },
        )
        assertTrue(VoiceSearch.isAvailable(context))

        val intent = VoiceSearch.intent(Locale("ar"), "قل ما تبحث عنه")
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, intent.action)
        assertEquals("ar", intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        assertEquals(RecognizerIntent.LANGUAGE_MODEL_FREE_FORM, intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL))
        assertEquals(1, intent.getIntExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 0))
    }
}
