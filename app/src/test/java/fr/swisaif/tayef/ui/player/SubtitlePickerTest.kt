package fr.swisaif.tayef.ui.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Ticket #144 : l'application factice d'Android TV n'est pas un sélecteur de fichiers ; une vraie l'est. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubtitlePickerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val intent = Intent(Intent.ACTION_GET_CONTENT).setType(SubtitlePicker.MIME_ANY).addCategory(Intent.CATEGORY_OPENABLE)

    private fun answer(packageName: String) {
        shadowOf(context.packageManager).addResolveInfoForIntent(
            intent,
            ResolveInfo().apply { activityInfo = ActivityInfo().apply { this.packageName = packageName; name = "Choisir" } },
        )
    }

    @Test
    fun `nothing answers, no picker`() {
        assertFalse(SubtitlePicker.isAvailable(context))
    }

    @Test
    fun `only the android tv stub answers, no picker`() {
        answer("com.android.tv.frameworkpackagestubs")
        answer("com.google.android.tv.frameworkpackagestubs")
        assertFalse(SubtitlePicker.isAvailable(context))
    }

    @Test
    fun `a real file manager answers, the picker is offered`() {
        answer("com.android.tv.frameworkpackagestubs")
        answer("fictif.gestionnaire.fichiers")
        assertTrue(SubtitlePicker.isAvailable(context))
    }
}
