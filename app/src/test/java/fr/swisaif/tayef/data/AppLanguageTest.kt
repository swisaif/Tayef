package fr.swisaif.tayef.data

import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Langue de l'interface (ticket #3) : mémorisation, application au contexte, sens RTL pour l'arabe. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr")
class AppLanguageTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun clear() {
        context.getSharedPreferences("tayef_ui", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `without a choice the system language is kept`() {
        assertNull(AppLanguage.saved(context))
        assertSame(context, AppLanguage.wrap(context))
        assertEquals(AppLanguage.FRENCH, AppLanguage.displayed(context))
    }

    @Test
    fun `the choice is remembered`() {
        AppLanguage.save(context, AppLanguage.ARABIC)
        assertEquals(AppLanguage.ARABIC, AppLanguage.saved(context))

        AppLanguage.save(context, AppLanguage.FRENCH)
        assertEquals(AppLanguage.FRENCH, AppLanguage.saved(context))
    }

    @Test
    fun `arabic switches texts and layout direction to right to left`() {
        AppLanguage.save(context, AppLanguage.ARABIC)
        val wrapped = AppLanguage.wrap(context)

        assertEquals(AppLanguage.ARABIC, AppLanguage.displayed(wrapped))
        assertEquals(View.LAYOUT_DIRECTION_RTL, wrapped.resources.configuration.layoutDirection)
        assertEquals("طيف", wrapped.getString(fr.swisaif.tayef.R.string.app_name))
    }

    @Test
    fun `french keeps left to right`() {
        AppLanguage.save(context, AppLanguage.FRENCH)
        val wrapped = AppLanguage.wrap(context)

        assertEquals(View.LAYOUT_DIRECTION_LTR, wrapped.resources.configuration.layoutDirection)
        assertEquals("Tayef", wrapped.getString(fr.swisaif.tayef.R.string.app_name))
    }

    @Test
    fun `tags are read leniently`() {
        assertEquals(AppLanguage.ARABIC, AppLanguage.fromTag("ar-TN"))
        assertEquals(AppLanguage.FRENCH, AppLanguage.fromTag("FR"))
        assertNull(AppLanguage.fromTag("en"))
        assertNull(AppLanguage.fromTag(null))
    }

    @Test
    fun `interface language is independent from audio and subtitle preferences`() {
        AppLanguage.save(context, AppLanguage.ARABIC)

        val playerPrefs = context.getSharedPreferences("tayef_ui", Context.MODE_PRIVATE).all.keys
        assertEquals("seule la langue d'interface est stockée ici", setOf("ui_language"), playerPrefs)
    }
}
