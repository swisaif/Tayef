package fr.swisaif.tayef.domain.progress

import fr.swisaif.tayef.testutil.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Invariants de [ProgressTracker] sur des séquences d'événements ALÉATOIRES (300 graines × 250 événements) :
 * jamais d'écriture sans lecture effective, jamais pour un autre contenu que le courant, jamais en LIVE, jamais deux
 * enregistrements identiques de suite, jamais de position nulle, horodatage = heure de l'écriture, fin de lecture ⇒
 * terminé à la durée, « terminé » cohérent avec le seuil. Plus un test déterministe de cadence : 1 écriture / 10 s.
 */
class ProgressTrackerInvariantsTest {

    private val durationMs = 600_000L

    private class Written(val record: ProgressRecord, val clockAtWrite: Long, val event: String)

    @Test
    fun `random event sequences respect every write invariant`() {
        var totalWrites = 0
        for (seed in 1..300) {
            val random = Random(seed)
            val clock = FakeClock(1_000_000)
            val written = mutableListOf<Written>()
            var currentEvent = "début"
            val tracker = ProgressTracker({ written += Written(it, clock.now, currentEvent) }, { WatchedPolicy() }, clock)

            var target: ProgressTarget? = null
            var playedSinceBegin = false
            var position = 0L
            var previousForTarget: ProgressRecord? = null
            var checked = 0

            repeat(250) {
                clock.advance(random.nextLong(0, 4_000))
                val playing = random.nextBoolean()
                when (random.nextInt(10)) {
                    0 -> {
                        currentEvent = "begin"
                        target = if (random.nextInt(5) == 0) null else {
                            ProgressTarget("source-a", ProgressType.MOVIE, "m${random.nextInt(3)}", durationHintMs = 0)
                        }
                        tracker.begin(target)
                        playedSinceBegin = false
                        previousForTarget = null
                    }
                    1, 2, 3, 4 -> {
                        currentEvent = "onProgress"
                        position += random.nextLong(0, 3_000)
                        if (target != null && playing) playedSinceBegin = true
                        tracker.onProgress(PlaybackPoint(position, durationMs, playing))
                    }
                    5 -> {
                        currentEvent = "onPaused"
                        tracker.onPaused(PlaybackPoint(position, durationMs, false))
                    }
                    6 -> {
                        currentEvent = "onSeekSettled"
                        position = random.nextLong(0, durationMs)
                        tracker.onSeekSettled(PlaybackPoint(position, durationMs, playing))
                    }
                    7 -> {
                        currentEvent = "flush"
                        val reported = if (random.nextInt(8) == 0) 0L else position
                        tracker.flush(PlaybackPoint(reported, durationMs, playing))
                    }
                    8 -> {
                        currentEvent = "onEnded"
                        tracker.onEnded(PlaybackPoint(position, durationMs, false))
                    }
                    else -> {
                        currentEvent = "onProgress(position 0)"
                        position = 0
                        tracker.onProgress(PlaybackPoint(0, durationMs, false))
                    }
                }

                while (checked < written.size) {
                    val w = written[checked++]
                    val r = w.record
                    val where = "graine=$seed événement=${w.event} enregistrement=$r"
                    val current = target
                    assertTrue("écriture en LIVE ou sans cible : $where", current != null)
                    assertTrue("écriture sans lecture effective : $where", playedSinceBegin)
                    assertEquals("autre contenu : $where", current!!.key, r.key)
                    assertTrue("position nulle : $where", r.positionMs > 0)
                    assertEquals("durée : $where", durationMs, r.durationMs)
                    assertEquals("horodatage : $where", w.clockAtWrite, r.updatedAt)
                    previousForTarget?.let {
                        assertTrue(
                            "enregistrement identique de suite : $where",
                            !(it.positionMs == r.positionMs && it.completed == r.completed),
                        )
                    }
                    if (w.event == "onEnded") {
                        assertTrue("fin de lecture non terminée : $where", r.completed)
                        assertEquals("fin de lecture : position = durée : $where", durationMs, r.positionMs)
                    }
                    val reached = r.positionMs * 100 >= durationMs * WatchedPolicy.DEFAULT_THRESHOLD_PERCENT
                    if (w.event != "onEnded") assertEquals("terminé ⇔ seuil atteint : $where", reached, r.completed)
                    previousForTarget = r
                    totalWrites++
                }
            }
        }
        assertTrue("assez d'écritures exercées : $totalWrites", totalWrites > 3_000)
    }

    @Test
    fun `regular playback writes exactly once every 10 seconds`() {
        val clock = FakeClock(5_000_000)
        val written = mutableListOf<ProgressRecord>()
        val tracker = ProgressTracker({ written += it }, { WatchedPolicy() }, clock)
        tracker.begin(ProgressTarget("source-a", ProgressType.MOVIE, "m1"))

        tracker.onProgress(PlaybackPoint(0, 6_000_000, true)) // arme
        for (second in 1..100) {
            clock.advance(1_000)
            tracker.onProgress(PlaybackPoint(second * 1_000L, 6_000_000, true))
        }

        assertEquals((1..10).map { it * 10_000L }, written.map { it.positionMs })
        assertEquals((1..10).map { 5_000_000L + it * 10_000L }, written.map { it.updatedAt })
    }

    @Test
    fun `regular playback with a coarse tick still writes at most once per tick and never early`() {
        val clock = FakeClock(0)
        val writes = mutableListOf<Long>()
        val tracker = ProgressTracker({ writes += clock.now }, { WatchedPolicy() }, clock)
        tracker.begin(ProgressTarget("source-a", ProgressType.MOVIE, "m1"))
        tracker.onProgress(PlaybackPoint(0, 6_000_000, true))
        var position = 0L
        repeat(60) {
            clock.advance(3_000) // ticks de 3 s : écriture au premier tick ≥ 10 s depuis la précédente
            position += 3_000
            tracker.onProgress(PlaybackPoint(position, 6_000_000, true))
        }
        // Écritures aux instants 12 s, 24 s, 36 s… (premiers multiples de 3 s ≥ 10 s après la précédente).
        assertTrue(writes.isNotEmpty())
        writes.zipWithNext().forEach { (a, b) -> assertTrue("intervalle ${b - a}", b - a >= 10_000) }
        assertEquals(12_000L, writes.first())
    }
}
