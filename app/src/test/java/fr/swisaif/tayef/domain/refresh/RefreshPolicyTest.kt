package fr.swisaif.tayef.domain.refresh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Âge maximal du catalogue local (D17, ticket #54) : Room d'abord, une section n'est retéléchargée qu'au-delà de 2 h ;
 * seules les demandes explicites de l'utilisateur (« Réessayer », rechargement complet) l'ignorent.
 */
class RefreshPolicyTest {

    private val policy = RefreshPolicy()
    private val now = 1_700_000_000_000L
    private val twoHours = 2L * 60 * 60 * 1000

    @Test
    fun `default maximum age is two hours`() {
        assertEquals(twoHours, RefreshPolicy.MAX_AGE_MS)
        assertEquals(twoHours, policy.maxAgeMs)
    }

    @Test
    fun `only user retry and full reload are forced`() {
        assertTrue(RefreshReason.USER_RETRY.forced)
        assertTrue(RefreshReason.FULL_RELOAD.forced)
        assertFalse(RefreshReason.COLD_START.forced)
        assertFalse(RefreshReason.LONG_ABSENCE.forced)
        assertFalse(RefreshReason.FOREGROUND.forced)
    }

    @Test
    fun `a section that never succeeded is always due`() {
        for (reason in RefreshReason.entries) assertTrue("$reason", policy.isDue(reason, lastSuccessAtMs = null, nowMs = now))
    }

    @Test
    fun `a catalog younger than two hours is not due at start, after an absence or in the foreground`() {
        for (reason in listOf(RefreshReason.COLD_START, RefreshReason.LONG_ABSENCE, RefreshReason.FOREGROUND)) {
            assertFalse("$reason juste après", policy.isDue(reason, now, now))
            assertFalse("$reason 1 h 59", policy.isDue(reason, now - twoHours + 1, now))
        }
    }

    @Test
    fun `a catalog two hours old or more is due`() {
        for (reason in listOf(RefreshReason.COLD_START, RefreshReason.LONG_ABSENCE, RefreshReason.FOREGROUND)) {
            assertTrue("$reason 2 h", policy.isDue(reason, now - twoHours, now))
            assertTrue("$reason 1 jour", policy.isDue(reason, now - 24 * twoHours, now))
        }
    }

    @Test
    fun `a success stamped in the future is due again`() {
        // Horloge reculée : on préfère actualiser plutôt que de bloquer l'actualisation.
        assertTrue(policy.isDue(RefreshReason.FOREGROUND, now + 1, now))
        assertTrue(policy.isDue(RefreshReason.COLD_START, now + 3_600_000, now))
    }

    @Test
    fun `forced reasons ignore the maximum age`() {
        for (reason in listOf(RefreshReason.USER_RETRY, RefreshReason.FULL_RELOAD)) {
            assertTrue("$reason juste après un succès", policy.isDue(reason, now, now))
            assertTrue("$reason 1 s après un succès", policy.isDue(reason, now - 1_000, now))
        }
    }

    @Test
    fun `a custom maximum age is honored`() {
        val short = RefreshPolicy(maxAgeMs = 10_000)
        assertFalse(short.isDue(RefreshReason.FOREGROUND, now - 9_999, now))
        assertTrue(short.isDue(RefreshReason.FOREGROUND, now - 10_000, now))
    }
}
