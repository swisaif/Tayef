package fr.swisaif.tayef.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Canevas de conception : 1 dp vaut 1 pixel de la maquette 1920 × 1080 quelle que soit la résolution (UI_SPEC_V3.md § 1).
 */
class DesignScaleTest {

    @Test
    fun `the Xiaomi Box (1920 px at 320 dpi, 960 dp) scales to one dp per mock pixel`() {
        assertEquals(1f, designScale(screenWidthDp = 960, densityDpi = 320, fallbackDensity = 2f), 1e-4f)
    }

    @Test
    fun `720p keeps the same proportions as 1080p`() {
        // 1280 px à 320 dpi : 640 dp.
        assertEquals(1280f / 1920f, designScale(screenWidthDp = 640, densityDpi = 320, fallbackDensity = 2f), 1e-4f)
    }

    @Test
    fun `a tvdpi device gives the same layout as an xhdpi one`() {
        // 1920 px à 213 dpi : 1442 dp ; le canevas dépend des pixels, pas de la densité.
        assertEquals(1f, designScale(screenWidthDp = 1442, densityDpi = 213, fallbackDensity = 1.33f), 1e-2f)
        assertEquals(1f, designScale(screenWidthDp = 1920, densityDpi = 160, fallbackDensity = 1f), 1e-4f)
    }

    @Test
    fun `native 4K doubles the density`() {
        assertEquals(2f, designScale(screenWidthDp = 1920, densityDpi = 320, fallbackDensity = 2f), 1e-4f)
    }

    @Test
    fun `an unknown size falls back to the system density`() {
        assertEquals(2f, designScale(screenWidthDp = 0, densityDpi = 320, fallbackDensity = 2f), 0f)
        assertEquals(1.5f, designScale(screenWidthDp = 960, densityDpi = 0, fallbackDensity = 1.5f), 0f)
    }

    @Test
    fun `the palette is the v3 one`() {
        assertEquals(Color(0xFF090F1D), AppColors.Night)
        assertEquals(Color(0xFF37E2CF), AppColors.Marquee)
        assertEquals(Color(0xFF9580FF), AppColors.Violet)
        assertEquals(Color(0xFF5BE7A9), AppColors.Success)
        assertEquals(Color(0xFF172238), AppColors.Panel)
    }
}



