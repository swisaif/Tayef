package fr.swisaif.tayef.domain.session

import fr.swisaif.tayef.testutil.SplitClock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La garde de 400 ms de la fenêtre « Quitter Tayef ? » se mesure sur le temps écoulé monotone : un changement d'heure
 * de l'appareil (synchronisation réseau, horloge reculée) ne doit ni geler la fenêtre ni retirer sa protection.
 */
class ExitDialogMonotonicTest {

    @Test
    fun `a wall clock moved backwards does not freeze the dialog`() {
        val clock = SplitClock()
        val controller = ExitDialogController(clock)
        assertTrue(controller.requestExit())

        clock.wall -= 3_600_000
        clock.elapsed += 500

        assertTrue("Annuler fonctionne après 500 ms écoulées", controller.cancel())
        assertFalse(controller.visible)
    }

    @Test
    fun `a wall clock jumping forward does not remove the protection`() {
        val clock = SplitClock()
        val controller = ExitDialogController(clock)
        assertTrue(controller.requestExit())

        clock.wall += 3_600_000
        clock.elapsed += 100

        assertFalse("toujours dans la garde de 400 ms", controller.cancel())
        assertFalse("Quitter aussi", controller.confirm())
        assertTrue(controller.visible)
    }

    @Test
    fun `the guard ends exactly after 400 ms of elapsed time`() {
        val clock = SplitClock()
        val controller = ExitDialogController(clock)
        controller.requestExit()

        clock.elapsed += 399
        assertFalse(controller.confirm())
        clock.elapsed += 1
        assertTrue(controller.confirm())
    }
}
