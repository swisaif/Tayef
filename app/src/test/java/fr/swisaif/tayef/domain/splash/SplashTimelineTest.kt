package fr.swisaif.tayef.domain.splash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chronologie de l'introduction : reflet de 0,2 s à 0,9 s, durée de 2 s, rien en boucle, animations désactivées. */
class SplashTimelineTest {

    private fun frame(ms: Number, reduced: Boolean = false) = SplashTimeline.frame(ms.toFloat(), reduced)

    @Test
    fun `the intro lasts about two seconds`() {
        assertEquals(2_000L, SplashTimeline.TOTAL_MS)
    }

    @Test
    fun `the sweep window is 0,2 s to 0,9 s`() {
        assertEquals(200L, SplashTimeline.SWEEP_START_MS)
        assertEquals(900L, SplashTimeline.SWEEP_END_MS)
    }

    @Test
    fun `the sweep is absent before 0,2 s and after 0,9 s`() {
        assertNull(frame(0).sweep)
        assertNull(frame(199.9f).sweep)
        assertNull(frame(900.1f).sweep)
        assertNull(frame(1_500).sweep)
        assertNull(frame(2_000).sweep)
    }

    @Test
    fun `the sweep starts at the left edge at 0,2 s and reaches the right edge at 0,9 s`() {
        assertEquals(0f, frame(200).sweep!!, 0.0001f)
        assertEquals(1f, frame(900).sweep!!, 0.0001f)
        assertEquals(0.5f, frame(550).sweep!!, 0.0001f)
    }

    @Test
    fun `the sweep only moves forward, from left to right`() {
        var previous = -1f
        var ms = 200f
        while (ms <= 900f) {
            val position = frame(ms).sweep
            assertNotNull("sweep at $ms ms", position)
            assertTrue("sweep at $ms ms must not go backwards", position!! >= previous)
            previous = position
            ms += 5f
        }
    }

    @Test
    fun `the sweep geometry is the same in any layout direction and starts and ends outside the logo`() {
        val width = 176f
        val band = SweepGeometry.bandWidth(width)
        assertTrue("start fully left of the logo", SweepGeometry.centerX(0f, width) + band / 2f <= 0f)
        assertTrue("end fully right of the logo", SweepGeometry.centerX(1f, width) - band / 2f >= width)
        var previous = Float.NEGATIVE_INFINITY
        for (step in 0..100) {
            val x = SweepGeometry.centerX(step / 100f, width)
            assertTrue(x > previous)
            previous = x
        }
    }

    @Test
    fun `the logo fades in progressively before the sweep ends`() {
        assertEquals(0f, frame(0).logoAlpha, 0.0001f)
        assertTrue(frame(100).logoAlpha in 0.01f..0.99f)
        assertEquals(1f, frame(500).logoAlpha, 0.0001f)
        assertTrue("le logo est déjà visible quand le reflet démarre", frame(200).logoAlpha > 0.5f)
    }

    @Test
    fun `the glow accompanies the sweep and goes back to nothing`() {
        assertEquals(0f, frame(200).glow, 0.0001f)
        assertEquals(1f, frame(550).glow, 0.0001f)
        assertEquals(0f, frame(1_100).glow, 0.0001f)
        assertEquals("le logo retrouve son aspect normal", 0f, frame(1_400).glow, 0.0001f)
        assertTrue(frame(350).glow in 0.01f..0.99f)
        assertTrue(frame(800).glow in 0.01f..0.99f)
    }

    @Test
    fun `the tagline and the signature appear after the sweep, tagline first`() {
        assertEquals(0f, frame(900).taglineAlpha, 0.0001f)
        assertEquals(0f, frame(1_100).creditAlpha, 0.0001f)
        assertEquals(1f, frame(1_300).taglineAlpha, 0.0001f)
        assertEquals(1f, frame(1_500).creditAlpha, 0.0001f)
        assertTrue(frame(1_100).taglineAlpha > 0f)
        assertTrue(frame(1_300).creditAlpha > 0f)
        assertTrue(frame(1_300).creditAlpha < 1f)
    }

    @Test
    fun `the intro has no fade-out of its own, the logo stays visible and fixed at the end`() {
        // Le logo ne s'éteint pas : si le chargement continue, il reste affiché ; l'hôte fond vers l'application.
        for (ms in listOf(1_749, 1_750, 1_900, 2_000)) {
            assertEquals("logo à $ms ms", 1f, frame(ms).logoAlpha, 0.0001f)
            assertEquals("nom à $ms ms", 1f, frame(ms).nameAlpha, 0.0001f)
            assertEquals("phrase à $ms ms", 1f, frame(ms).taglineAlpha, 0.0001f)
        }
        assertEquals(SplashTimeline.settled, frame(SplashTimeline.TOTAL_MS))
    }

    @Test
    fun `the final frame is the settled one with a fixed logo, no sweep, no glow and no scale change`() {
        val settled = SplashTimeline.settled

        assertNull(settled.sweep)
        assertEquals(0f, settled.glow, 0f)
        assertEquals(1f, settled.logoAlpha, 0f)
        assertEquals(1f, settled.logoScale, 0f)
        assertEquals(1f, settled.nameAlpha, 0f)
        assertEquals(1f, settled.taglineAlpha, 0f)
        assertEquals(1f, settled.creditAlpha, 0f)
        assertEquals("même image avec ou sans animations", settled, frame(0, reduced = true))
        assertEquals("la traversée est terminée à 2 s : plus aucun reflet", settled, frame(SplashTimeline.TOTAL_MS + 3_000L))
    }

    @Test
    fun `the preparation window is four seconds at most, and longer than the intro`() {
        assertEquals(4_000L, SplashTimeline.PREPARATION_WINDOW_MS)
        assertTrue(SplashTimeline.PREPARATION_WINDOW_MS <= 4_000L)
        assertTrue("l'introduction tient largement dans la fenêtre", SplashTimeline.TOTAL_MS + SplashTimeline.SOUND_READY_TIMEOUT_MS < SplashTimeline.PREPARATION_WINDOW_MS)
    }

    @Test
    fun `every value stays between 0 and 1 and nothing is outside the timeline`() {
        var ms = -50f
        while (ms <= 2_500f) {
            val f = frame(ms)
            listOf(f.logoAlpha, f.nameAlpha, f.taglineAlpha, f.creditAlpha, f.glow).forEach {
                assertTrue("valeur $it à $ms ms", it in 0f..1f)
            }
            assertTrue(f.logoScale in 0.94f..1f)
            f.sweep?.let { assertTrue(it in 0f..1f) }
            ms += 7f
        }
    }

    @Test
    fun `the timeline has no loop, the final frame is the same after the end`() {
        assertEquals(frame(2_000), frame(2_000f + 5_000f))
        assertEquals(frame(2_000), frame(120_000))
    }

    @Test
    fun `with animations disabled the final image is fixed, without sweep, glow or fade`() {
        val reference = frame(0, reduced = true)
        var ms = 0f
        while (ms <= 2_500f) {
            assertEquals(reference, frame(ms, reduced = true))
            ms += 50f
        }
        assertNull(reference.sweep)
        assertEquals(0f, reference.glow, 0f)
        assertEquals(1f, reference.logoAlpha, 0f)
        assertEquals(1f, reference.taglineAlpha, 0f)
        assertEquals(1f, reference.creditAlpha, 0f)
        assertFalse(reference.logoScale != 1f)
    }

    @Test
    fun `the name letter spacing is only applied to latin text, never to arabic`() {
        assertEquals(6f, SplashTypography.nameLetterSpacingSp(rtl = false), 0f)
        assertEquals(0f, SplashTypography.nameLetterSpacingSp(rtl = true), 0f)
    }

    @Test
    fun `the sound never delays the animation beyond half a second`() {
        assertTrue(SplashTimeline.SOUND_READY_TIMEOUT_MS <= 500L)
        assertTrue(SplashTimeline.SKIP_GUARD_MS in 300L..1_000L)
    }
}
