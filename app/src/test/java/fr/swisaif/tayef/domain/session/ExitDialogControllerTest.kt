package fr.swisaif.tayef.domain.session

import fr.swisaif.tayef.testutil.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fenêtre « Quitter Tayef ? » (D15) : une seule à la fois, répétitions de touche ignorées, Retour/OK ignorés pendant
 * 400 ms après l'ouverture, Home jamais intercepté, Menu distinct.
 */
class ExitDialogControllerTest {

    private val clock = FakeClock(10_000)
    private val dialog = ExitDialogController(clock)

    // ---------------------------------------------------------------- Ouverture

    @Test
    fun `the dialog is closed initially`() {
        assertFalse(dialog.visible)
    }

    @Test
    fun `requestExit opens the dialog`() {
        assertTrue(dialog.requestExit())
        assertTrue(dialog.visible)
    }

    @Test
    fun `a second requestExit does not stack a second dialog`() {
        assertTrue(dialog.requestExit())
        assertFalse(dialog.requestExit())
        assertFalse(dialog.requestExit())
        assertTrue(dialog.visible)

        clock.advance(ExitDialogController.GUARD_MS)
        assertTrue("une seule fenêtre à fermer", dialog.cancel())
        assertFalse("rien d'empilé dessous", dialog.visible)
        assertFalse(dialog.cancel())
    }

    @Test
    fun `a repeated key press is ignored`() {
        assertFalse(dialog.requestExit(repeatCount = 1))
        assertFalse(dialog.requestExit(repeatCount = 2))
        assertFalse(dialog.requestExit(repeatCount = 50))
        assertFalse(dialog.visible)
    }

    @Test
    fun `an initial key press with repeat count 0 opens the dialog`() {
        assertTrue(dialog.requestExit(repeatCount = 0))
        assertTrue(dialog.visible)
    }

    @Test
    fun `a repeated press while the dialog is open changes nothing`() {
        assertTrue(dialog.requestExit())
        assertFalse(dialog.requestExit(repeatCount = 3))
        assertTrue(dialog.visible)
    }

    // ---------------------------------------------------------------- Garde de 400 ms

    @Test
    fun `guard duration is 400 ms`() {
        assertEquals(400L, ExitDialogController.GUARD_MS)
    }

    @Test
    fun `cancel is ignored at 399 ms and accepted at 400 ms`() {
        dialog.requestExit()

        clock.advance(399)
        assertFalse(dialog.cancel())
        assertTrue("toujours ouverte", dialog.visible)

        clock.advance(1)
        assertTrue(dialog.cancel())
        assertFalse(dialog.visible)
    }

    @Test
    fun `confirm is ignored at 399 ms and accepted at 400 ms`() {
        dialog.requestExit()

        clock.advance(399)
        assertFalse(dialog.confirm())
        assertTrue("toujours ouverte, l'application ne se ferme pas", dialog.visible)

        clock.advance(1)
        assertTrue(dialog.confirm())
        assertFalse(dialog.visible)
    }

    @Test
    fun `cancel and confirm are ignored immediately after opening`() {
        dialog.requestExit()
        assertFalse(dialog.cancel())
        assertFalse(dialog.confirm())
        assertTrue(dialog.visible)
    }

    @Test
    fun `an ignored cancel does not consume the dialog, a later one still works`() {
        dialog.requestExit()
        clock.advance(100)
        assertFalse(dialog.cancel())
        clock.advance(100)
        assertFalse(dialog.confirm())
        clock.advance(300)
        assertTrue(dialog.cancel())
    }

    @Test
    fun `a repeated request during the guard does not extend it`() {
        dialog.requestExit()
        clock.advance(300)
        assertFalse(dialog.requestExit()) // ne doit pas relancer la garde
        clock.advance(100)
        assertTrue("400 ms après l'ouverture initiale", dialog.cancel())
    }

    @Test
    fun `the guard applies again after reopening`() {
        dialog.requestExit()
        clock.advance(400)
        assertTrue(dialog.cancel())

        clock.advance(100)
        assertTrue(dialog.requestExit())
        clock.advance(399)
        assertFalse(dialog.cancel())
        clock.advance(1)
        assertTrue(dialog.cancel())
    }

    @Test
    fun `a custom guard duration is honored`() {
        val quick = ExitDialogController(clock, guardMs = 50)
        quick.requestExit()
        clock.advance(49)
        assertFalse(quick.cancel())
        clock.advance(1)
        assertTrue(quick.cancel())
    }

    // ---------------------------------------------------------------- Annuler et Quitter

    @Test
    fun `confirm returns true and closes the dialog`() {
        dialog.requestExit()
        clock.advance(ExitDialogController.GUARD_MS)

        assertTrue(dialog.confirm())
        assertFalse(dialog.visible)
        assertFalse("déjà fermée : un second confirm ne quitte pas deux fois", dialog.confirm())
    }

    @Test
    fun `cancel closes the dialog and keeps the app running`() {
        dialog.requestExit()
        clock.advance(ExitDialogController.GUARD_MS)

        assertTrue(dialog.cancel())
        assertFalse(dialog.visible)
        assertFalse(dialog.confirm())
    }

    @Test
    fun `cancel and confirm without an open dialog return false`() {
        clock.advance(10_000)
        assertFalse(dialog.cancel())
        assertFalse(dialog.confirm())
        assertFalse(dialog.visible)
    }

    @Test
    fun `the dialog can be reopened after being cancelled`() {
        dialog.requestExit()
        clock.advance(400)
        dialog.cancel()
        assertTrue(dialog.requestExit())
        assertTrue(dialog.visible)
    }

    // ---------------------------------------------------------------- Touches

    @Test
    fun `back key is handled`() {
        assertTrue(ExitDialogController.handlesKey(4))
    }

    @Test
    fun `home key is never intercepted`() {
        assertFalse(ExitDialogController.handlesKey(3))
    }

    @Test
    fun `menu key is not handled`() {
        assertFalse(ExitDialogController.handlesKey(82))
    }

    @Test
    fun `no other key is handled`() {
        for (keyCode in listOf(0, 19, 20, 21, 22, 23, 66, 85, 86, 87, 88, 89, 90, 126, 127, -1, 4_000)) {
            assertFalse("touche $keyCode", ExitDialogController.handlesKey(keyCode))
        }
    }
}
