package fr.swisaif.tayef.domain.input

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Garde du menu ouvert par un appui long : les répétitions et le relâchement de l'appui d'origine sont absorbés, un
 * nouvel appui passe, les autres touches ne sont jamais absorbées.
 */
class LongPressReleaseGuardTest {

    private val ok = true
    private val other = false

    @Test
    fun `repeats and release of the opening press are swallowed`() {
        val guard = LongPressReleaseGuard()

        assertTrue(guard.consumes(ok, down = true, repeatCount = 2))
        assertTrue(guard.consumes(ok, down = true, repeatCount = 3))
        assertTrue("le relâchement de l'appui long n'active rien", guard.consumes(ok, down = false, repeatCount = 0))
    }

    @Test
    fun `after the release the next real press goes through exactly once`() {
        val guard = LongPressReleaseGuard()
        guard.consumes(ok, down = true, repeatCount = 2)
        guard.consumes(ok, down = false, repeatCount = 0)

        assertFalse(guard.consumes(ok, down = true, repeatCount = 0))
        assertFalse(guard.consumes(ok, down = false, repeatCount = 0))
    }

    @Test
    fun `a release that happened before the window opened does not swallow the next press`() {
        val guard = LongPressReleaseGuard()

        // Le relâchement est parti vers la fenêtre précédente : la première touche vue ici est un nouvel appui.
        assertFalse(guard.consumes(ok, down = true, repeatCount = 0))
        assertFalse(guard.consumes(ok, down = false, repeatCount = 0))
    }

    @Test
    fun `a fresh press ends the hold even if no release was seen`() {
        val guard = LongPressReleaseGuard()

        assertFalse(guard.consumes(ok, down = true, repeatCount = 0))
        assertFalse("une répétition d'un vrai appui n'est plus absorbée", guard.consumes(ok, down = true, repeatCount = 1))
        assertFalse(guard.consumes(ok, down = false, repeatCount = 0))
    }

    @Test
    fun `other keys are never swallowed, even while OK is still held`() {
        val guard = LongPressReleaseGuard()

        assertFalse(guard.consumes(other, down = true, repeatCount = 0))
        assertFalse(guard.consumes(other, down = true, repeatCount = 4))
        assertFalse(guard.consumes(other, down = false, repeatCount = 0))
        assertTrue("OK reste absorbé : la garde n'a pas été consommée par une autre touche", guard.consumes(ok, down = false, repeatCount = 0))
    }

    @Test
    fun `the release is swallowed only once`() {
        val guard = LongPressReleaseGuard()

        assertTrue(guard.consumes(ok, down = false, repeatCount = 0))
        assertFalse(guard.consumes(ok, down = false, repeatCount = 0))
    }
}

