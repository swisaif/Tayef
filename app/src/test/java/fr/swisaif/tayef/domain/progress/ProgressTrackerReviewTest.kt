package fr.swisaif.tayef.domain.progress

import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.SplitClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Corrections issues de la revue : fin de lecture à durée inconnue, durée annoncée par la source, et écritures
 * périodiques mesurées sur le temps écoulé monotone (maître 3.14).
 */
class ProgressTrackerReviewTest {

    private val written = mutableListOf<ProgressRecord>()
    private val target = ProgressTarget("source-a", ProgressType.MOVIE, "m1")

    private fun tracker(clock: fr.swisaif.tayef.domain.Clock, intervalMs: Long = ProgressTracker.PERIODIC_INTERVAL_MS) =
        ProgressTracker({ written += it }, { WatchedPolicy() }, clock, intervalMs)

    // ---------------------------------------------------------------- Fin de lecture à durée inconnue

    @Test
    fun `the end of a playback with an unknown duration stays watched after the exit flush`() {
        val tracker = tracker(FakeClock())
        tracker.begin(target)
        tracker.onProgress(PlaybackPoint(5_000, 0, true))
        tracker.onEnded(PlaybackPoint(5_000, 0, false))
        tracker.flush(PlaybackPoint(5_000, 0, false))

        assertEquals("aucune écriture de sortie identique", 1, written.size)
        assertTrue(written.single().completed)
    }

    @Test
    fun `a later flush at another position keeps the watched status when the duration is unknown`() {
        val tracker = tracker(FakeClock())
        tracker.begin(target)
        tracker.onProgress(PlaybackPoint(5_000, 0, true))
        tracker.onEnded(PlaybackPoint(5_000, 0, false))
        tracker.flush(PlaybackPoint(2_000, 0, false))

        assertEquals(2, written.size)
        assertTrue("regardé conservé", written.last().completed)
        assertEquals(2_000, written.last().positionMs)
    }

    @Test
    fun `a new content starts without the previous end`() {
        val tracker = tracker(FakeClock())
        tracker.begin(target)
        tracker.onProgress(PlaybackPoint(5_000, 0, true))
        tracker.onEnded(PlaybackPoint(5_000, 0, false))

        tracker.begin(ProgressTarget("source-a", ProgressType.MOVIE, "m2"))
        tracker.onProgress(PlaybackPoint(1_000, 0, true))
        tracker.flush(PlaybackPoint(1_000, 0, false))

        assertEquals("m2", written.last().contentId)
        assertFalse("le nouveau contenu n'est pas regardé", written.last().completed)
    }

    @Test
    fun `with a known duration a seek back after the end is not forced to watched`() {
        val tracker = tracker(FakeClock())
        tracker.begin(target)
        tracker.onProgress(PlaybackPoint(10_000, 100_000, true))
        tracker.onEnded(PlaybackPoint(100_000, 100_000, false))
        tracker.onSeekSettled(PlaybackPoint(10_000, 100_000, true))

        assertTrue(written.first().completed)
        assertFalse("règle du seuil inchangée quand la durée est connue", written.last().completed)
    }

    // ---------------------------------------------------------------- Durée annoncée par la source

    @Test
    fun `the source duration is used when the player does not know it`() {
        val tracker = tracker(FakeClock())
        tracker.begin(target.copy(durationHintMs = 100_000))
        tracker.onProgress(PlaybackPoint(1_000, 0, true))
        tracker.onPaused(PlaybackPoint(95_000, 0, false))

        val record = written.single()
        assertEquals(100_000, record.durationMs)
        assertTrue("95 % de la durée annoncée", record.completed)
    }

    @Test
    fun `the player duration wins over the source hint`() {
        val tracker = tracker(FakeClock())
        tracker.begin(target.copy(durationHintMs = 100_000))
        tracker.onProgress(PlaybackPoint(1_000, 200_000, true))
        tracker.onPaused(PlaybackPoint(150_000, 200_000, false))

        val record = written.single()
        assertEquals(200_000, record.durationMs)
        assertFalse(record.completed)
    }

    @Test
    fun `the end of a playback with only the source hint writes the hinted duration`() {
        val tracker = tracker(FakeClock())
        tracker.begin(target.copy(durationHintMs = 100_000))
        tracker.onProgress(PlaybackPoint(1_000, 0, true))
        tracker.onEnded(PlaybackPoint(1_000, 0, false))

        val record = written.single()
        assertEquals("position = durée annoncée", 100_000, record.positionMs)
        assertTrue(record.completed)
    }

    // ---------------------------------------------------------------- Horloge monotone

    @Test
    fun `periodic writes follow the elapsed time when the wall clock goes backwards`() {
        val clock = SplitClock()
        val tracker = tracker(clock, intervalMs = 10_000)
        tracker.begin(target)
        tracker.onProgress(PlaybackPoint(0, 6_000_000, true)) // arme

        clock.wall -= 3_600_000 // heure murale reculée d'une heure
        clock.elapsed += 10_000
        tracker.onProgress(PlaybackPoint(10_000, 6_000_000, true))

        assertEquals("écriture malgré l'horloge reculée", 1, written.size)
        assertEquals("horodatage en heure murale", clock.wall, written.single().updatedAt)
    }

    @Test
    fun `periodic writes do not fire early when the wall clock jumps forward`() {
        val clock = SplitClock()
        val tracker = tracker(clock, intervalMs = 10_000)
        tracker.begin(target)
        tracker.onProgress(PlaybackPoint(0, 6_000_000, true))

        clock.wall += 3_600_000
        clock.elapsed += 1_000
        tracker.onProgress(PlaybackPoint(1_000, 6_000_000, true))

        assertTrue("pas d'écriture avant 10 s de lecture", written.isEmpty())
    }
}
