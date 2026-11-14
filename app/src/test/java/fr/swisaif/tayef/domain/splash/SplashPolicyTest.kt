package fr.swisaif.tayef.domain.splash

import fr.swisaif.tayef.domain.session.FreshReason
import fr.swisaif.tayef.domain.session.ScrollPosition
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.StartDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Règle d'affichage de l'introduction : seuls un nouveau démarrage sans état restaurable et un rechargement complet
 * explicite l'affichent. Tout le reste (retour d'arrière-plan, restauration, actualisation automatique, navigation,
 * recréation, nouvelle tentative réseau) est vérifié un par un.
 */
class SplashPolicyTest {

    private val restore = StartDecision.Restore(SessionSnapshot(savedAtMs = 1L, section = "MOVIES", scroll = listOf(ScrollPosition(0, 1, 0))))

    @Test
    fun `first launch shows the intro`() {
        val decision = StartDecision.Fresh(FreshReason.FIRST_LAUNCH)
        assertEquals(SplashReason.COLD_START, SplashPolicy.reasonFor(SplashTrigger.COLD_START, decision))
    }

    @Test
    fun `a new start after a confirmed exit shows the intro`() {
        val decision = StartDecision.Fresh(FreshReason.EXIT_CONFIRMED)
        assertEquals(SplashReason.COLD_START, SplashPolicy.reasonFor(SplashTrigger.COLD_START, decision))
    }

    @Test
    fun `a cold start whose saved state is too old shows the intro`() {
        val decision = StartDecision.Fresh(FreshReason.LONG_ABSENCE)
        assertEquals(SplashReason.COLD_START, SplashPolicy.reasonFor(SplashTrigger.COLD_START, decision))
    }

    @Test
    fun `restoring the state after the process was destroyed never shows the intro`() {
        assertNull(SplashPolicy.reasonFor(SplashTrigger.COLD_START, restore))
        assertNull(SplashPolicy.reasonFor(SplashTrigger.STATE_RESTORE, restore))
    }

    @Test
    fun `a live process continuing never shows the intro`() {
        assertNull(SplashPolicy.reasonFor(SplashTrigger.COLD_START, StartDecision.Continue))
    }

    @Test
    fun `an unknown decision never shows the intro`() {
        assertNull(SplashPolicy.reasonFor(SplashTrigger.COLD_START, null))
    }

    @Test
    fun `an explicit full reload shows the intro`() {
        assertEquals(SplashReason.FULL_RELOAD, SplashPolicy.reasonFor(SplashTrigger.FULL_RELOAD))
    }

    @Test
    fun `no other trigger shows the intro, whatever the start decision`() {
        val decisions = listOf(
            null,
            StartDecision.Continue,
            restore,
            StartDecision.Fresh(FreshReason.FIRST_LAUNCH),
            StartDecision.Fresh(FreshReason.EXIT_CONFIRMED),
            StartDecision.Fresh(FreshReason.LONG_ABSENCE),
        )
        val silent = SplashTrigger.entries - SplashTrigger.COLD_START - SplashTrigger.FULL_RELOAD
        assertEquals(
            listOf(
                SplashTrigger.BACKGROUND_RETURN, SplashTrigger.STATE_RESTORE, SplashTrigger.AUTO_REFRESH,
                SplashTrigger.NAVIGATION, SplashTrigger.RECREATION, SplashTrigger.NETWORK_RETRY,
            ),
            silent,
        )
        for (trigger in silent) {
            for (decision in decisions) {
                assertNull("$trigger / $decision", SplashPolicy.reasonFor(trigger, decision))
            }
        }
    }

    @Test
    fun `a background return after a long absence resets to Home but still shows no intro`() {
        // Retour au premier plan ≥ 2 h : décision Fresh(LONG_ABSENCE) (Accueil + actualisation forcée), sans introduction.
        val decision = StartDecision.Fresh(FreshReason.LONG_ABSENCE)
        assertNull(SplashPolicy.reasonFor(SplashTrigger.BACKGROUND_RETURN, decision))
    }
}
