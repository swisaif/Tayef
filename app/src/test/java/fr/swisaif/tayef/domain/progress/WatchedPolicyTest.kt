package fr.swisaif.tayef.domain.progress

import fr.swisaif.tayef.testutil.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Seuils « regardé » et « commencé » (D14) : défaut 92 %, bornes 80 à 99, minimum de démarrage 30 s,
 * durée inconnue ⇒ jamais « regardé » par le seuil, fin de lecture ⇒ toujours « regardé ».
 */
class WatchedPolicyTest {

    private val policy = WatchedPolicy()

    private fun record(positionMs: Long, durationMs: Long, completed: Boolean = false): ProgressRecord =
        Fixtures.progressRecord(positionMs = positionMs, durationMs = durationMs, completed = completed)

    // ---------------------------------------------------------------- Seuil et bornes

    @Test
    fun `default threshold is 92 percent`() {
        assertEquals(92, WatchedPolicy().thresholdPercent)
        assertEquals(92, WatchedPolicy.DEFAULT_THRESHOLD_PERCENT)
    }

    @Test
    fun `threshold bounds are 80 and 99`() {
        assertEquals(80, WatchedPolicy.MIN_THRESHOLD_PERCENT)
        assertEquals(99, WatchedPolicy.MAX_THRESHOLD_PERCENT)
    }

    @Test
    fun `threshold below the lower bound is raised to 80`() {
        assertEquals(80, WatchedPolicy(79).thresholdPercent)
        assertEquals(80, WatchedPolicy(50).thresholdPercent)
        assertEquals(80, WatchedPolicy(0).thresholdPercent)
        assertEquals(80, WatchedPolicy(-10).thresholdPercent)
        assertEquals(80, WatchedPolicy(Int.MIN_VALUE).thresholdPercent)
    }

    @Test
    fun `threshold above the upper bound is lowered to 99`() {
        assertEquals(99, WatchedPolicy(100).thresholdPercent)
        assertEquals(99, WatchedPolicy(150).thresholdPercent)
        assertEquals(99, WatchedPolicy(Int.MAX_VALUE).thresholdPercent)
    }

    @Test
    fun `threshold inside the bounds is kept`() {
        assertEquals(80, WatchedPolicy(80).thresholdPercent)
        assertEquals(85, WatchedPolicy(85).thresholdPercent)
        assertEquals(92, WatchedPolicy(92).thresholdPercent)
        assertEquals(99, WatchedPolicy(99).thresholdPercent)
    }

    @Test
    fun `clampPercent applies the same bounds`() {
        assertEquals(80, WatchedPolicy.clampPercent(1))
        assertEquals(90, WatchedPolicy.clampPercent(90))
        assertEquals(99, WatchedPolicy.clampPercent(1_000))
    }

    // ---------------------------------------------------------------- Juste en dessous / égal / au-dessus

    @Test
    fun `just below the threshold is not watched`() {
        // 92 % de 100 s = 92 000 ms.
        assertFalse(policy.isReachedByPosition(91_999, 100_000))
        assertEquals(WatchStatus.STARTED, policy.status(record(91_999, 100_000)))
    }

    @Test
    fun `exactly at the threshold is watched`() {
        assertTrue(policy.isReachedByPosition(92_000, 100_000))
        assertEquals(WatchStatus.WATCHED, policy.status(record(92_000, 100_000)))
    }

    @Test
    fun `above the threshold is watched`() {
        assertTrue(policy.isReachedByPosition(92_001, 100_000))
        assertEquals(WatchStatus.WATCHED, policy.status(record(92_001, 100_000)))
        assertEquals(WatchStatus.WATCHED, policy.status(record(100_000, 100_000)))
    }

    @Test
    fun `threshold boundary on a two hour movie`() {
        // 92 % de 7 200 000 ms = 6 624 000 ms.
        assertEquals(WatchStatus.STARTED, policy.status(record(6_623_999, 7_200_000)))
        assertEquals(WatchStatus.WATCHED, policy.status(record(6_624_000, 7_200_000)))
    }

    @Test
    fun `threshold comparison does not round a position that is one millisecond short`() {
        // 92 % de 7 000 001 ms = 6 440 000,92 ms : la première position entière atteinte est 6 440 001.
        assertFalse(policy.isReachedByPosition(6_440_000, 7_000_001))
        assertTrue(policy.isReachedByPosition(6_440_001, 7_000_001))
    }

    @Test
    fun `lower bound threshold of 80 percent moves the watched boundary`() {
        val p80 = WatchedPolicy(80)
        assertEquals(WatchStatus.STARTED, p80.status(record(799_999, 1_000_000)))
        assertEquals(WatchStatus.WATCHED, p80.status(record(800_000, 1_000_000)))
        // Avec le seuil par défaut, la même position n'est pas « regardée ».
        assertEquals(WatchStatus.STARTED, policy.status(record(800_000, 1_000_000)))
    }

    @Test
    fun `upper bound threshold of 99 percent moves the watched boundary`() {
        val p99 = WatchedPolicy(99)
        assertEquals(WatchStatus.STARTED, p99.status(record(989_999, 1_000_000)))
        assertEquals(WatchStatus.WATCHED, p99.status(record(990_000, 1_000_000)))
        // Avec le seuil par défaut, 95 % est déjà « regardé » ; pas avec 99 %.
        assertEquals(WatchStatus.WATCHED, policy.status(record(950_000, 1_000_000)))
        assertEquals(WatchStatus.STARTED, p99.status(record(950_000, 1_000_000)))
    }

    @Test
    fun `out of range threshold behaves like the clamped bound`() {
        // 50 % est ramené à 80 % : 790 000 / 1 000 000 n'est donc pas « regardé ».
        assertEquals(WatchStatus.STARTED, WatchedPolicy(50).status(record(790_000, 1_000_000)))
        assertEquals(WatchStatus.WATCHED, WatchedPolicy(50).status(record(800_000, 1_000_000)))
        // 100 % est ramené à 99 % : 990 000 / 1 000 000 est « regardé ».
        assertEquals(WatchStatus.WATCHED, WatchedPolicy(100).status(record(990_000, 1_000_000)))
    }

    // ---------------------------------------------------------------- Minimum de démarrage

    @Test
    fun `position below 30 seconds means never started`() {
        assertEquals(WatchStatus.NOT_STARTED, policy.status(record(0, 7_200_000)))
        assertEquals(WatchStatus.NOT_STARTED, policy.status(record(1, 7_200_000)))
        assertEquals(WatchStatus.NOT_STARTED, policy.status(record(29_999, 7_200_000)))
    }

    @Test
    fun `position of at least 30 seconds below the threshold means started`() {
        assertEquals(WatchStatus.STARTED, policy.status(record(30_000, 7_200_000)))
        assertEquals(WatchStatus.STARTED, policy.status(record(30_001, 7_200_000)))
        assertEquals(WatchStatus.STARTED, policy.status(record(3_600_000, 7_200_000)))
    }

    @Test
    fun `negative position is never started`() {
        assertEquals(WatchStatus.NOT_STARTED, policy.status(record(-1, 7_200_000)))
    }

    @Test
    fun `no record means never started`() {
        assertEquals(WatchStatus.NOT_STARTED, policy.status(null))
    }

    @Test
    fun `a very short content that reaches the threshold is watched even below 30 seconds`() {
        // 19 s sur 20 s = 95 % : le seuil prime sur le minimum de démarrage.
        assertEquals(WatchStatus.WATCHED, policy.status(record(19_000, 20_000)))
        // 10 s sur 20 s : sous le seuil et sous les 30 s, jamais commencé.
        assertEquals(WatchStatus.NOT_STARTED, policy.status(record(10_000, 20_000)))
    }

    // ---------------------------------------------------------------- Durée inconnue

    @Test
    fun `unknown duration is never watched by the threshold`() {
        assertFalse(policy.isReachedByPosition(10_000_000, 0))
        assertFalse(policy.isReachedByPosition(10_000_000, -1))
        // Une longue position sans durée connue : commencé, jamais regardé.
        assertEquals(WatchStatus.STARTED, policy.status(record(36_000_000, 0)))
        assertEquals(WatchStatus.STARTED, policy.status(record(36_000_000, -5)))
    }

    @Test
    fun `unknown duration with a short position is never started`() {
        assertEquals(WatchStatus.NOT_STARTED, policy.status(record(10_000, 0)))
    }

    @Test
    fun `playback end marks watched even when the duration is unknown`() {
        assertEquals(WatchStatus.WATCHED, policy.status(record(0, 0, completed = true)))
        assertEquals(WatchStatus.WATCHED, policy.status(record(36_000_000, 0, completed = true)))
    }

    @Test
    fun `completed flag wins over a low position`() {
        assertEquals(WatchStatus.WATCHED, policy.status(record(1_000, 7_200_000, completed = true)))
    }

    // ---------------------------------------------------------------- completionOf

    @Test
    fun `completionOf is always true when playback ended`() {
        assertTrue(policy.completionOf(0, 0, ended = true))
        assertTrue(policy.completionOf(5_000, 100_000, ended = true))
        assertTrue(policy.completionOf(100_000, 100_000, ended = true))
        assertTrue(policy.completionOf(10_000, -1, ended = true))
    }

    @Test
    fun `completionOf follows the threshold when playback did not end`() {
        assertFalse(policy.completionOf(91_999, 100_000, ended = false))
        assertTrue(policy.completionOf(92_000, 100_000, ended = false))
        assertTrue(policy.completionOf(100_000, 100_000, ended = false))
    }

    @Test
    fun `completionOf is false without a known duration unless playback ended`() {
        assertFalse(policy.completionOf(10_000_000, 0, ended = false))
        assertFalse(policy.completionOf(10_000_000, -1, ended = false))
        assertTrue(policy.completionOf(10_000_000, 0, ended = true))
    }

    @Test
    fun `completionOf uses the configured threshold`() {
        assertFalse(WatchedPolicy(99).completionOf(95_000, 100_000, ended = false))
        assertTrue(WatchedPolicy(80).completionOf(80_000, 100_000, ended = false))
    }

    // ---------------------------------------------------------------- fraction

    @Test
    fun `fraction is zero without a record or without a known duration`() {
        assertEquals(0f, policy.fraction(null), 0f)
        assertEquals(0f, policy.fraction(record(50_000, 0)), 0f)
        assertEquals(0f, policy.fraction(record(50_000, -1)), 0f)
    }

    @Test
    fun `fraction is position over duration`() {
        assertEquals(0.25f, policy.fraction(record(25_000, 100_000)), 1e-6f)
        assertEquals(0.5f, policy.fraction(record(3_600_000, 7_200_000)), 1e-6f)
        assertEquals(0f, policy.fraction(record(0, 100_000)), 0f)
        assertEquals(1f, policy.fraction(record(100_000, 100_000)), 1e-6f)
    }

    @Test
    fun `fraction is clamped between 0 and 1`() {
        assertEquals(1f, policy.fraction(record(150_000, 100_000)), 0f)
        assertEquals(0f, policy.fraction(record(-5_000, 100_000)), 0f)
    }
}
