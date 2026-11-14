package fr.swisaif.tayef.domain.progress

import fr.swisaif.tayef.testutil.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Frontière « regardé » de [WatchedPolicy] dérivée INDÉPENDAMMENT par arithmétique entière (plafond de
 * `durée × seuil / 100`) puis comparée à la politique, pour des milliers de durées et tous les seuils de 80 à 99.
 */
class WatchedPolicyBoundaryTest {

    private fun ceilBoundary(durationMs: Long, percent: Int): Long = (durationMs * percent + 99) / 100

    @Test
    fun `the first position reaching the threshold is exactly the ceiling of duration times percent over 100`() {
        val random = Random(61)
        repeat(20_000) {
            val percent = random.nextInt(80, 100)
            val duration = random.nextLong(1, 86_400_000L)
            val policy = WatchedPolicy(percent)
            val boundary = ceilBoundary(duration, percent)

            assertTrue("durée=$duration seuil=$percent position=$boundary", policy.isReachedByPosition(boundary, duration))
            assertFalse("durée=$duration seuil=$percent position=${boundary - 1}", policy.isReachedByPosition(boundary - 1, duration))
            assertTrue(policy.isReachedByPosition(boundary + 1, duration))
        }
    }

    @Test
    fun `the status flips to watched exactly at the boundary and to started at 30 seconds`() {
        val random = Random(62)
        repeat(10_000) {
            val percent = random.nextInt(80, 100)
            val duration = random.nextLong(120_000, 86_400_000L) // au moins 2 min : la frontière dépasse 30 s
            val policy = WatchedPolicy(percent)
            val boundary = ceilBoundary(duration, percent)

            fun status(position: Long) = policy.status(Fixtures.progressRecord(positionMs = position, durationMs = duration))
            assertEquals(WatchStatus.WATCHED, status(boundary))
            assertEquals(WatchStatus.STARTED, status(boundary - 1))
            assertEquals(WatchStatus.STARTED, status(WatchedPolicy.STARTED_MIN_POSITION_MS))
            assertEquals(WatchStatus.NOT_STARTED, status(WatchedPolicy.STARTED_MIN_POSITION_MS - 1))
            assertEquals(WatchStatus.NOT_STARTED, status(0))
        }
    }

    @Test
    fun `reaching the threshold is monotonic in the position`() {
        val random = Random(63)
        repeat(5_000) {
            val policy = WatchedPolicy(random.nextInt(80, 100))
            val duration = random.nextLong(1, 20_000_000L)
            val a = random.nextLong(0, duration * 2)
            val b = a + random.nextLong(0, duration)
            if (policy.isReachedByPosition(a, duration)) assertTrue(policy.isReachedByPosition(b, duration))
        }
    }

    @Test
    fun `a higher threshold never marks watched what a lower threshold does not`() {
        val random = Random(64)
        repeat(5_000) {
            val duration = random.nextLong(1, 20_000_000L)
            val position = random.nextLong(0, duration * 2)
            val low = random.nextInt(80, 99)
            val high = random.nextInt(low, 100)
            if (WatchedPolicy(high).isReachedByPosition(position, duration)) {
                assertTrue(WatchedPolicy(low).isReachedByPosition(position, duration))
            }
        }
    }

    @Test
    fun `fraction is always within 0 and 1 and matches position over duration`() {
        val random = Random(65)
        val policy = WatchedPolicy()
        repeat(5_000) {
            val duration = random.nextLong(1, 20_000_000L)
            val position = random.nextLong(-1_000_000L, duration * 2)
            val fraction = policy.fraction(Fixtures.progressRecord(positionMs = position, durationMs = duration))
            assertTrue("fraction=$fraction", fraction in 0f..1f)
            val ideal = (position.toDouble() / duration).coerceIn(0.0, 1.0)
            assertEquals(ideal, fraction.toDouble(), 1e-6)
        }
    }
}
