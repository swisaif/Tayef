package fr.swisaif.tayef.domain.refresh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Anti-rebond de l'actualisation (D17) : 60 s par section après un succès ; les demandes forcées (démarrage à froid,
 * « Réessayer », absence longue) l'ignorent.
 */
class RefreshPolicyTest {

    private val policy = RefreshPolicy()
    private val now = 1_700_000_000_000L

    @Test
    fun `default minimum interval is 60 seconds`() {
        assertEquals(60_000L, RefreshPolicy.MIN_FOREGROUND_INTERVAL_MS)
        assertEquals(60_000L, policy.minForegroundIntervalMs)
    }

    @Test
    fun `only cold start, user retry and long absence are forced`() {
        assertTrue(RefreshReason.COLD_START.forced)
        assertTrue(RefreshReason.USER_RETRY.forced)
        assertTrue(RefreshReason.LONG_ABSENCE.forced)
        assertFalse(RefreshReason.FOREGROUND.forced)
    }

    @Test
    fun `a foreground request is due when the section never succeeded`() {
        assertTrue(policy.isDue(RefreshReason.FOREGROUND, lastSuccessAtMs = null, nowMs = now))
    }

    @Test
    fun `a foreground request 59 seconds after a success is not due`() {
        assertFalse(policy.isDue(RefreshReason.FOREGROUND, now - 59_000, now))
        assertFalse(policy.isDue(RefreshReason.FOREGROUND, now - 59_999, now))
    }

    @Test
    fun `a foreground request exactly 60 seconds after a success is due`() {
        assertTrue(policy.isDue(RefreshReason.FOREGROUND, now - 60_000, now))
        assertTrue(policy.isDue(RefreshReason.FOREGROUND, now - 60_001, now))
        assertTrue(policy.isDue(RefreshReason.FOREGROUND, now - 3_600_000, now))
    }

    @Test
    fun `a foreground request right after a success is not due`() {
        assertFalse(policy.isDue(RefreshReason.FOREGROUND, now, now))
        assertFalse(policy.isDue(RefreshReason.FOREGROUND, now - 1, now))
    }

    @Test
    fun `a success stamped in the future is due again`() {
        // Horloge reculée : on préfère actualiser plutôt que de bloquer l'actualisation.
        assertTrue(policy.isDue(RefreshReason.FOREGROUND, now + 1, now))
        assertTrue(policy.isDue(RefreshReason.FOREGROUND, now + 3_600_000, now))
    }

    @Test
    fun `forced reasons ignore the debounce`() {
        for (reason in listOf(RefreshReason.COLD_START, RefreshReason.USER_RETRY, RefreshReason.LONG_ABSENCE)) {
            assertTrue("$reason juste après un succès", policy.isDue(reason, now, now))
            assertTrue("$reason 1 s après un succès", policy.isDue(reason, now - 1_000, now))
            assertTrue("$reason sans succès précédent", policy.isDue(reason, null, now))
        }
    }

    @Test
    fun `a custom interval is honored`() {
        val short = RefreshPolicy(minForegroundIntervalMs = 10_000)
        assertFalse(short.isDue(RefreshReason.FOREGROUND, now - 9_999, now))
        assertTrue(short.isDue(RefreshReason.FOREGROUND, now - 10_000, now))
    }
}
