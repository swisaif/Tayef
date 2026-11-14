package fr.swisaif.tayef.ui.theme

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.graphics.luminance
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Rapport de contraste WCAG entre deux couleurs opaques. */
private fun contrast(a: Color, b: Color): Double {
    val l1 = a.luminance().toDouble()
    val l2 = b.luminance().toDouble()
    return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
}

/**
 * Cause du « texte noir sur fond bleu sombre » : `LocalContentColor` de tv-material vaut noir par défaut. Ces tests
 * verrouillent la correction (valeur fournie par `TayefTheme`) et la lisibilité des paires de couleurs du thème.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeContrastTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a text without explicit colour inside the theme is off white, never black`() {
        var content: Color? = null
        compose.setContent { TayefTheme { content = LocalContentColor.current } }
        compose.waitForIdle()

        assertEquals(AppColors.Text, content)
        assertTrue("le texte par défaut doit être clair sur le fond", contrast(AppColors.Text, AppColors.Night) >= 15.0)
    }

    @Test
    fun `without the theme the library default would be black (regression guard for the root cause)`() {
        var content: Color? = null
        compose.setContent { content = LocalContentColor.current }
        compose.waitForIdle()

        assertEquals("tv-material 1.0.0 : valeur par défaut = noir", Color.Black, content)
    }

    @Test
    fun `a surface keeps providing its own content colour inside the theme`() {
        var inside: Color? = null
        compose.setContent {
            TayefTheme {
                Surface(onClick = {}) { inside = LocalContentColor.current }
            }
        }
        compose.waitForIdle()

        // Hors fond turquoise, jamais de texte plus sombre que le texte secondaire sur les surfaces sombres.
        assertTrue(inside!!.luminance() > 0.3f)
    }

    @Test
    fun `primary and secondary text stay readable on the background and the surfaces`() {
        val backgrounds = listOf(AppColors.Night, AppColors.Night2, AppColors.Panel, AppColors.PanelHigh, AppColors.CardTextArea)
        backgrounds.forEach { bg ->
            assertTrue("texte principal sur $bg", contrast(AppColors.Text, bg) >= 7.0)
            assertTrue("texte secondaire sur $bg", contrast(AppColors.TextMuted, bg) >= 4.5)
        }
    }

    @Test
    fun `dark text is only used on the turquoise accent`() {
        assertTrue(contrast(AppColors.OnMarquee, AppColors.Marquee) >= 7.0)
        assertTrue(contrast(AppColors.OnSelected, AppColors.SelectedContainer) >= 7.0)
        // Le même texte sombre sur le fond sombre serait illisible : c'est exactement le défaut corrigé.
        assertTrue(contrast(AppColors.OnMarquee, AppColors.Night) < 1.1)
    }

    @Test
    fun `focus ring, accent and disabled states are distinguishable`() {
        assertTrue("contour de focus visible", contrast(AppColors.FocusRing, AppColors.Panel) >= 3.0)
        assertTrue("désactivé lisible sans être du texte actif", contrast(AppColors.Disabled, AppColors.Panel) >= 3.0)
        assertTrue("désactivé plus discret que le texte secondaire", contrast(AppColors.Disabled, AppColors.Panel) < contrast(AppColors.TextMuted, AppColors.Panel))
    }

    @Test
    fun `the palette matches the requested tokens`() {
        assertEquals(Color(0xFF090F1D), AppColors.Night)
        assertEquals(Color(0xFF172238), AppColors.Panel)
        assertEquals(Color(0xFFF4F7FB), AppColors.Text)
        assertEquals(Color(0xFFB8C4D6), AppColors.TextMuted)
        assertEquals(Color(0xFF37E2CF), AppColors.Marquee)
        assertEquals(Color(0xFF9580FF), AppColors.Violet)
    }
}

