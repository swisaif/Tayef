package fr.swisaif.tayef.domain.session

import fr.swisaif.tayef.testutil.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Règle d'absence longue (D19) : 1 h 59 min 59 s ⇒ la session continue ; exactement 2 h 00 min 00 s ⇒ Accueil.
 * Horloge factice : aucune attente réelle.
 */
class SessionPolicyTest {

    private val clock = FakeClock(NOW)
    private val policy = SessionPolicy(clock)

    private fun snapshot(savedAtMs: Long, exitConfirmed: Boolean = false) = SessionSnapshot(
        savedAtMs = savedAtMs,
        exitConfirmed = exitConfirmed,
        sourceId = "source-a",
        section = "MOVIES",
        path = listOf("12"),
    )

    // ---------------------------------------------------------------- Constante

    @Test
    fun `long absence threshold is exactly two hours`() {
        assertEquals(7_200_000L, SessionPolicy.LONG_ABSENCE_MS)
        assertEquals(TWO_HOURS, policy.longAbsenceMs)
    }

    // ---------------------------------------------------------------- isLongAbsence

    @Test
    fun `1 h 59 min 59 s is not a long absence`() {
        assertFalse(policy.isLongAbsence(NOW - (TWO_HOURS - 1_000)))
    }

    @Test
    fun `one millisecond below two hours is not a long absence`() {
        assertFalse(policy.isLongAbsence(NOW - (TWO_HOURS - 1)))
    }

    @Test
    fun `exactly 2 h 00 min 00 s is a long absence`() {
        assertTrue(policy.isLongAbsence(NOW - TWO_HOURS))
    }

    @Test
    fun `one millisecond above two hours is a long absence`() {
        assertTrue(policy.isLongAbsence(NOW - (TWO_HOURS + 1)))
    }

    @Test
    fun `a very long absence is a long absence`() {
        assertTrue(policy.isLongAbsence(NOW - 30 * 24 * 3_600_000L))
    }

    @Test
    fun `no time elapsed is not a long absence`() {
        assertFalse(policy.isLongAbsence(NOW))
        assertFalse(policy.isLongAbsence(NOW - 1))
    }

    @Test
    fun `a clock moved backwards (future timestamp) is a long absence`() {
        assertTrue(policy.isLongAbsence(NOW + 1))
        assertTrue(policy.isLongAbsence(NOW + 3_600_000))
    }

    @Test
    fun `a missing, zero or negative timestamp is a long absence`() {
        assertTrue(policy.isLongAbsence(null))
        assertTrue(policy.isLongAbsence(0L))
        assertTrue(policy.isLongAbsence(-1L))
        assertTrue(policy.isLongAbsence(Long.MIN_VALUE))
    }

    @Test
    fun `random gaps follow the two hour rule exactly`() {
        val random = kotlin.random.Random(71)
        repeat(20_000) {
            val gap = random.nextLong(-3_600_000, 4 * 3_600_000) // négatif : horodatage dans le futur
            val stop = NOW - gap
            val expectedLong = gap < 0 || gap >= TWO_HOURS
            assertEquals("écart=$gap ms", expectedLong, policy.isLongAbsence(stop))
            assertEquals(
                "écart=$gap ms",
                if (expectedLong) StartDecision.Fresh(FreshReason.LONG_ABSENCE) else StartDecision.Continue,
                policy.decideForeground(stop),
            )
        }
    }

    @Test
    fun `the threshold follows the clock, not the wall time of the test`() {
        val stop = NOW
        clock.now = NOW + TWO_HOURS - 1
        assertFalse(policy.isLongAbsence(stop))
        clock.now = NOW + TWO_HOURS
        assertTrue(policy.isLongAbsence(stop))
    }

    @Test
    fun `a custom threshold is honored`() {
        val short = SessionPolicy(clock, longAbsenceMs = 1_000)
        assertFalse(short.isLongAbsence(NOW - 999))
        assertTrue(short.isLongAbsence(NOW - 1_000))
    }

    // ---------------------------------------------------------------- decideColdStart

    @Test
    fun `no snapshot is a first launch`() {
        assertEquals(StartDecision.Fresh(FreshReason.FIRST_LAUNCH), policy.decideColdStart(null))
    }

    @Test
    fun `confirmed exit starts fresh even after a very short absence`() {
        val decision = policy.decideColdStart(snapshot(NOW - 1_000, exitConfirmed = true))
        assertEquals(StartDecision.Fresh(FreshReason.EXIT_CONFIRMED), decision)
    }

    @Test
    fun `confirmed exit takes precedence over the long absence reason`() {
        val decision = policy.decideColdStart(snapshot(NOW - 3 * 3_600_000L, exitConfirmed = true))
        assertEquals(StartDecision.Fresh(FreshReason.EXIT_CONFIRMED), decision)
    }

    @Test
    fun `a snapshot of 1 h 59 min 59 s is restored`() {
        val saved = snapshot(NOW - (TWO_HOURS - 1_000))
        val decision = policy.decideColdStart(saved)
        assertTrue(decision is StartDecision.Restore)
        assertSame(saved, (decision as StartDecision.Restore).snapshot)
    }

    // ---------------------------------------------------------------- Redémarrage de l'appareil (ticket #56)

    @Test
    fun `a recent snapshot written during the same boot is restored`() {
        val saved = snapshot(NOW - 60_000).copy(bootId = 7)
        assertTrue(policy.decideColdStart(saved, currentBootId = 7) is StartDecision.Restore)
    }

    @Test
    fun `a recent snapshot written before a reboot starts fresh like a first opening`() {
        val saved = snapshot(NOW - 60_000).copy(bootId = 7)
        assertEquals(StartDecision.Fresh(FreshReason.DEVICE_REBOOT), policy.decideColdStart(saved, currentBootId = 8))
    }

    @Test
    fun `a snapshot without boot id starts fresh when the device knows its boot`() {
        // Ancien instantané (avant le ticket #56) : prudence, on ouvre sur l'Accueil.
        assertEquals(
            StartDecision.Fresh(FreshReason.DEVICE_REBOOT),
            policy.decideColdStart(snapshot(NOW - 60_000), currentBootId = 8),
        )
    }

    @Test
    fun `an unknown current boot keeps the two hour rule alone`() {
        val saved = snapshot(NOW - 60_000).copy(bootId = 7)
        assertTrue(policy.decideColdStart(saved, currentBootId = null) is StartDecision.Restore)
    }

    @Test
    fun `a confirmed exit keeps its reason even after a reboot`() {
        val saved = snapshot(NOW - 60_000).copy(bootId = 7, exitConfirmed = true)
        assertEquals(StartDecision.Fresh(FreshReason.EXIT_CONFIRMED), policy.decideColdStart(saved, currentBootId = 8))
    }

    @Test
    fun `a snapshot of exactly two hours starts fresh with the long absence reason`() {
        assertEquals(
            StartDecision.Fresh(FreshReason.LONG_ABSENCE),
            policy.decideColdStart(snapshot(NOW - TWO_HOURS)),
        )
    }

    @Test
    fun `the two hour rule beats restoration after a process death`() {
        // Processus détruit, instantané valide mais vieux de 5 h : jamais de restauration.
        assertEquals(
            StartDecision.Fresh(FreshReason.LONG_ABSENCE),
            policy.decideColdStart(snapshot(NOW - 5 * 3_600_000L)),
        )
    }

    @Test
    fun `a snapshot without a valid timestamp starts fresh`() {
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), policy.decideColdStart(snapshot(0)))
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), policy.decideColdStart(snapshot(-5)))
    }

    @Test
    fun `a snapshot stamped in the future starts fresh`() {
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), policy.decideColdStart(snapshot(NOW + 60_000)))
    }

    // ---------------------------------------------------------------- forceRefresh

    @Test
    fun `fresh and restore force a refresh, continue does not`() {
        assertTrue(StartDecision.Fresh(FreshReason.FIRST_LAUNCH).forceRefresh)
        assertTrue(StartDecision.Fresh(FreshReason.EXIT_CONFIRMED).forceRefresh)
        assertTrue(StartDecision.Fresh(FreshReason.LONG_ABSENCE).forceRefresh)
        assertTrue(StartDecision.Restore(snapshot(NOW)).forceRefresh)
        assertFalse(StartDecision.Continue.forceRefresh)
    }

    @Test
    fun `every cold start decision forces a refresh`() {
        val cases = listOf(
            null,
            snapshot(NOW - 1_000, exitConfirmed = true),
            snapshot(NOW - TWO_HOURS),
            snapshot(NOW - 1_000),
        )
        for (case in cases) {
            assertTrue("démarrage à froid : actualisation forcée", policy.decideColdStart(case).forceRefresh)
        }
    }

    // ---------------------------------------------------------------- decideForeground

    @Test
    fun `foreground within two hours continues the session without a forced refresh`() {
        val decision = policy.decideForeground(NOW - (TWO_HOURS - 1_000))
        assertEquals(StartDecision.Continue, decision)
        assertFalse(decision.forceRefresh)
    }

    @Test
    fun `foreground after exactly two hours starts fresh`() {
        val decision = policy.decideForeground(NOW - TWO_HOURS)
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), decision)
        assertTrue(decision.forceRefresh)
    }

    @Test
    fun `foreground without a known stop time starts fresh`() {
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), policy.decideForeground(null))
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), policy.decideForeground(0L))
    }

    @Test
    fun `foreground with a stop time in the future starts fresh`() {
        assertEquals(StartDecision.Fresh(FreshReason.LONG_ABSENCE), policy.decideForeground(NOW + 1))
    }

    @Test
    fun `foreground never restores a snapshot`() {
        for (stop in listOf(NOW - 1_000, NOW - TWO_HOURS, null)) {
            assertFalse(policy.decideForeground(stop) is StartDecision.Restore)
        }
    }

    private companion object {
        const val NOW = FakeClock.DEFAULT_START_MS
        const val TWO_HOURS = 2L * 60 * 60 * 1000
    }
}
