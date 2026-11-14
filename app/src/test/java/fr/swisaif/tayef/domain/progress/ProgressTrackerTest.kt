package fr.swisaif.tayef.domain.progress

import fr.swisaif.tayef.testutil.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Suivi de progression (D14) : quand écrire, et surtout quand ne PAS écrire.
 * Horloge factice mutable, destination collectant les enregistrements : aucune attente réelle.
 */
class ProgressTrackerTest {

    private val clock = FakeClock(START_MS)
    private val written = mutableListOf<ProgressRecord>()

    /** Seuil « regardé » courant, modifiable pour vérifier que le lambda est relu à chaque écriture. */
    private var thresholdPercent = 92

    private val tracker = ProgressTracker(
        sink = { written += it },
        watchedPolicy = { WatchedPolicy(thresholdPercent) },
        clock = clock,
    )

    private val movie = ProgressTarget(sourceId = "source-a", type = ProgressType.MOVIE, contentId = "movie-1")

    private fun point(positionMs: Long, durationMs: Long = DURATION_MS, playing: Boolean = true) =
        PlaybackPoint(positionMs, durationMs, playing)

    private fun positions(): List<Long> = written.map { it.positionMs }

    // ---------------------------------------------------------------- Rien avant la première lecture

    @Test
    fun `nothing is written while playback has never started`() {
        tracker.begin(movie)

        // Chargement ou erreur : le lecteur n'a jamais joué (isPlaying toujours faux).
        tracker.onProgress(point(0, playing = false))
        clock.advance(60_000)
        tracker.onProgress(point(0, playing = false))
        tracker.onPaused(point(40_000, playing = false))
        tracker.onSeekSettled(point(40_000, playing = false))
        tracker.onEnded(point(DURATION_MS, playing = false))
        tracker.flush(point(40_000, playing = false))

        assertTrue("aucune écriture sans lecture effective", written.isEmpty())

        // Contrôle positif : exactement la même sortie écrit dès qu'une lecture effective a eu lieu.
        tracker.onProgress(point(40_000, playing = true))
        tracker.flush(point(40_000, playing = false))
        assertEquals(listOf(40_000L), positions())
    }

    @Test
    fun `flush and pause before any playback write nothing even with a valid position`() {
        tracker.begin(movie)
        tracker.flush(point(50_000, playing = false))
        tracker.onPaused(point(50_000, playing = false))
        assertTrue(written.isEmpty())
    }

    @Test
    fun `first effective playback arms the tracking without writing`() {
        tracker.begin(movie)
        tracker.onProgress(point(0, playing = true))
        assertTrue(written.isEmpty())
    }

    @Test
    fun `playing ticks while not playing never arm the tracking`() {
        tracker.begin(movie)
        repeat(30) {
            clock.advance(1_000)
            tracker.onProgress(point(it * 1_000L, playing = false))
        }
        tracker.flush(point(29_000, playing = false))
        assertTrue(written.isEmpty())
    }

    // ---------------------------------------------------------------- Écriture périodique

    @Test
    fun `periodic write happens every 10 seconds of effective playback and not before`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        assertTrue(written.isEmpty())

        clock.advance(9_999)
        tracker.onProgress(point(9_999))
        assertTrue("à 9,999 s : trop tôt", written.isEmpty())

        clock.advance(1)
        tracker.onProgress(point(10_000))
        assertEquals(listOf(10_000L), positions())

        clock.advance(9_999)
        tracker.onProgress(point(19_999))
        assertEquals("pas de deuxième écriture avant 10 s", listOf(10_000L), positions())

        clock.advance(1)
        tracker.onProgress(point(20_000))
        assertEquals(listOf(10_000L, 20_000L), positions())
    }

    @Test
    fun `periodic ticks while paused or buffering do not write`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        clock.advance(60_000)
        tracker.onProgress(point(30_000, playing = false))
        assertTrue(written.isEmpty())
    }

    @Test
    fun `periodic write interval counts from the last write, including a pause write`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        clock.advance(4_000)
        tracker.onPaused(point(4_000, playing = false))
        assertEquals(listOf(4_000L), positions())

        clock.advance(9_999)
        tracker.onProgress(point(13_999))
        assertEquals("moins de 10 s depuis l'écriture de pause", listOf(4_000L), positions())

        clock.advance(1)
        tracker.onProgress(point(14_000))
        assertEquals(listOf(4_000L, 14_000L), positions())
    }

    @Test
    fun `resuming after a long pause does not rewrite the same position and restarts the interval`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        clock.advance(5_000)
        tracker.onPaused(point(40_000, playing = false))
        assertEquals(listOf(40_000L), positions())

        // Reprise après une longue pause : même position, aucune écriture identique.
        clock.advance(60_000)
        tracker.onProgress(point(40_000))
        assertEquals(listOf(40_000L), positions())

        // L'intervalle repart de la reprise.
        clock.advance(9_999)
        tracker.onProgress(point(49_999))
        assertEquals(listOf(40_000L), positions())
        clock.advance(1)
        tracker.onProgress(point(50_000))
        assertEquals(listOf(40_000L, 50_000L), positions())
    }

    // ---------------------------------------------------------------- Pause, déplacement, sortie

    @Test
    fun `pause writes immediately the current position`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        clock.advance(1_000)
        tracker.onPaused(point(45_000, playing = false))

        assertEquals(1, written.size)
        assertEquals(45_000L, written.single().positionMs)
        assertEquals(DURATION_MS, written.single().durationMs)
        assertFalse(written.single().completed)
    }

    @Test
    fun `settled seek writes immediately the new position`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        clock.advance(2_000)
        tracker.onSeekSettled(point(70_000))

        assertEquals(listOf(70_000L), positions())
    }

    @Test
    fun `flush writes on player exit, background and episode change`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        clock.advance(3_000)
        tracker.flush(point(33_000, playing = true))

        assertEquals(listOf(33_000L), positions())
    }

    // ---------------------------------------------------------------- Fin de lecture

    @Test
    fun `end of playback writes completed with the position set to the duration`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        clock.advance(5_000)
        tracker.onEnded(point(50_000, playing = false))

        val record = written.single()
        assertTrue(record.completed)
        assertEquals(DURATION_MS, record.positionMs)
        assertEquals(DURATION_MS, record.durationMs)
    }

    @Test
    fun `end of playback uses the duration hint when the player duration is unknown`() {
        tracker.begin(movie.copy(durationHintMs = 90_000))
        tracker.onProgress(point(0, durationMs = 0))
        tracker.onEnded(point(10_000, durationMs = 0, playing = false))

        val record = written.single()
        assertTrue(record.completed)
        assertEquals(90_000L, record.positionMs)
        assertEquals(90_000L, record.durationMs)
    }

    @Test
    fun `end of playback without any known duration is still completed`() {
        tracker.begin(movie)
        tracker.onProgress(point(0, durationMs = 0))
        tracker.onEnded(point(30_000, durationMs = 0, playing = false))

        val record = written.single()
        assertTrue("la fin de lecture vaut toujours « regardé »", record.completed)
        assertEquals(30_000L, record.positionMs)
        assertEquals(0L, record.durationMs)
    }

    @Test
    fun `end of playback after reaching the end position does not write a duplicate on flush`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        tracker.onEnded(point(DURATION_MS, playing = false))
        tracker.flush(point(DURATION_MS, playing = false))
        assertEquals(1, written.size)
    }

    @Test
    fun `reaching the threshold marks completed without moving the position to the duration`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        tracker.flush(point(DURATION_MS * 95 / 100, playing = false))

        val record = written.single()
        assertTrue(record.completed)
        assertEquals(DURATION_MS * 95 / 100, record.positionMs)
    }

    // ---------------------------------------------------------------- Position 0

    @Test
    fun `position zero never overwrites a valid position`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        tracker.onPaused(point(40_000, playing = false))
        assertEquals(listOf(40_000L), positions())

        tracker.flush(point(0, playing = false))
        tracker.onSeekSettled(point(0))
        tracker.onPaused(point(0, playing = false))
        tracker.flush(point(-500, playing = false))

        assertEquals("aucune écriture à la position 0 ou négative", listOf(40_000L), positions())

        // Contrôle positif : une position valide suivante s'écrit.
        tracker.flush(point(41_000, playing = false))
        assertEquals(listOf(40_000L, 41_000L), positions())
    }

    @Test
    fun `position zero at the first write opportunity writes nothing`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        clock.advance(10_000)
        tracker.onProgress(point(0))
        tracker.flush(point(0, playing = false))
        assertTrue(written.isEmpty())
    }

    @Test
    fun `end of playback with a known duration writes even if the reported position is zero`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        tracker.onEnded(point(0, playing = false))

        val record = written.single()
        assertTrue(record.completed)
        assertEquals(DURATION_MS, record.positionMs)
    }

    // ---------------------------------------------------------------- Pas d'écriture identique

    @Test
    fun `identical consecutive records are not written twice`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        tracker.onPaused(point(40_000, playing = false))
        tracker.flush(point(40_000, playing = false))
        tracker.onSeekSettled(point(40_000))
        assertEquals(listOf(40_000L), positions())

        tracker.flush(point(40_001, playing = false))
        assertEquals(listOf(40_000L, 40_001L), positions())
    }

    @Test
    fun `same position is written again when completion changes`() {
        thresholdPercent = 99
        tracker.begin(movie)
        tracker.onProgress(point(0))
        tracker.flush(point(DURATION_MS * 95 / 100, playing = false))
        assertFalse(written.last().completed)

        // Même position, mais le seuil passe à 92 % : le statut change, donc nouvel enregistrement.
        thresholdPercent = 92
        tracker.flush(point(DURATION_MS * 95 / 100, playing = false))
        assertEquals(2, written.size)
        assertTrue(written.last().completed)
        assertEquals(written[0].positionMs, written[1].positionMs)
    }

    // ---------------------------------------------------------------- LIVE et changement de contenu

    @Test
    fun `null target disables everything for LIVE`() {
        tracker.begin(null)
        tracker.onProgress(point(5_000))
        clock.advance(60_000)
        tracker.onProgress(point(65_000))
        tracker.onPaused(point(65_000, playing = false))
        tracker.onSeekSettled(point(65_000))
        tracker.flush(point(65_000, playing = false))
        tracker.onEnded(point(65_000, playing = false))
        assertTrue(written.isEmpty())
    }

    @Test
    fun `switching to a null target stops writing`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        tracker.flush(point(40_000, playing = false))
        assertEquals(1, written.size)

        tracker.begin(null)
        tracker.onProgress(point(5_000))
        clock.advance(60_000)
        tracker.onProgress(point(65_000))
        tracker.flush(point(65_000, playing = false))
        tracker.onEnded(point(65_000, playing = false))
        assertEquals("aucune écriture après begin(null)", 1, written.size)
    }

    @Test
    fun `a new target resets the started flag and requires a new effective playback`() {
        val episode1 = ProgressTarget("source-a", ProgressType.EPISODE, "ep-1", "series-1", 1, 1)
        val episode2 = ProgressTarget("source-a", ProgressType.EPISODE, "ep-2", "series-1", 1, 2)

        tracker.begin(episode1)
        tracker.onProgress(point(0))
        tracker.flush(point(50_000, playing = false))
        assertEquals(listOf("ep-1"), written.map { it.contentId })

        // Changement d'épisode : flush de l'ancien puis begin du nouveau.
        tracker.begin(episode2)
        tracker.flush(point(50_000, playing = false))
        tracker.onPaused(point(50_000, playing = false))
        tracker.onEnded(point(DURATION_MS, playing = false))
        assertEquals("pas d'écriture avant la lecture du nouvel épisode", listOf("ep-1"), written.map { it.contentId })

        tracker.onProgress(point(0))
        tracker.flush(point(50_000, playing = false))
        assertEquals(
            "même position que l'épisode précédent : elle s'écrit pour le nouvel épisode",
            listOf("ep-1", "ep-2"),
            written.map { it.contentId },
        )
    }

    // ---------------------------------------------------------------- Contenu de l'enregistrement

    @Test
    fun `record carries identity, series info, duration and the write time`() {
        val episode = ProgressTarget(
            sourceId = "source-a",
            type = ProgressType.EPISODE,
            contentId = "ep-42",
            seriesId = "series-7",
            season = 2,
            episode = 5,
        )
        tracker.begin(episode)
        tracker.onProgress(point(0))
        clock.advance(7_000)
        tracker.onPaused(point(61_000, durationMs = 2_700_000, playing = false))

        assertEquals(
            ProgressRecord(
                sourceId = "source-a",
                type = ProgressType.EPISODE,
                contentId = "ep-42",
                seriesId = "series-7",
                season = 2,
                episode = 5,
                positionMs = 61_000,
                durationMs = 2_700_000,
                completed = false,
                updatedAt = START_MS + 7_000,
            ),
            written.single(),
        )
    }

    @Test
    fun `movie record has no series information`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))
        tracker.flush(point(40_000, playing = false))

        val record = written.single()
        assertEquals("source-a", record.sourceId)
        assertEquals(ProgressType.MOVIE, record.type)
        assertEquals("movie-1", record.contentId)
        assertEquals(null, record.seriesId)
        assertEquals(null, record.season)
        assertEquals(null, record.episode)
    }

    // ---------------------------------------------------------------- Durée inconnue

    @Test
    fun `unknown player duration falls back to the duration hint`() {
        tracker.begin(movie.copy(durationHintMs = 120_000))
        tracker.onProgress(point(0, durationMs = 0))
        tracker.flush(point(60_000, durationMs = 0, playing = false))

        val record = written.single()
        assertEquals(120_000L, record.durationMs)
        assertFalse(record.completed)
    }

    @Test
    fun `duration hint is used to decide completion`() {
        tracker.begin(movie.copy(durationHintMs = 120_000))
        tracker.onProgress(point(0, durationMs = 0))
        // 111 000 / 120 000 = 92,5 % : seuil atteint grâce à la durée indicative.
        tracker.flush(point(111_000, durationMs = 0, playing = false))
        assertTrue(written.single().completed)
    }

    @Test
    fun `known player duration wins over the duration hint`() {
        tracker.begin(movie.copy(durationHintMs = 120_000))
        tracker.onProgress(point(0, durationMs = 100_000))
        tracker.flush(point(50_000, durationMs = 100_000, playing = false))
        assertEquals(100_000L, written.single().durationMs)
    }

    @Test
    fun `unset player duration (negative sentinel) is treated as unknown`() {
        val timeUnset = -9_223_372_036_854_775_807L // androidx.media3.common.C.TIME_UNSET
        tracker.begin(movie.copy(durationHintMs = 120_000))
        tracker.onProgress(point(0, durationMs = timeUnset))
        tracker.flush(point(60_000, durationMs = timeUnset, playing = false))
        assertEquals(120_000L, written.single().durationMs)
    }

    @Test
    fun `without any duration the record has a zero duration and is not completed by flush`() {
        tracker.begin(movie)
        tracker.onProgress(point(0, durationMs = 0))
        tracker.flush(point(3_600_000, durationMs = 0, playing = false))

        val record = written.single()
        assertEquals(0L, record.durationMs)
        assertFalse(record.completed)
        assertEquals(3_600_000L, record.positionMs)
    }

    // ---------------------------------------------------------------- Seuil configurable

    @Test
    fun `watched threshold lambda is read at each write`() {
        tracker.begin(movie)
        tracker.onProgress(point(0))

        thresholdPercent = 92
        tracker.flush(point(DURATION_MS * 85 / 100, playing = false))
        assertFalse("85 % n'atteint pas 92 %", written.last().completed)

        thresholdPercent = 80
        tracker.flush(point(DURATION_MS * 85 / 100 + 1_000, playing = false))
        assertTrue("85 % atteint un seuil de 80 %", written.last().completed)
    }

    @Test
    fun `out of range threshold is clamped by the policy`() {
        thresholdPercent = 50 // ramené à 80 %
        tracker.begin(movie)
        tracker.onProgress(point(0))
        tracker.flush(point(DURATION_MS * 79 / 100, playing = false))
        assertFalse(written.last().completed)
        tracker.flush(point(DURATION_MS * 80 / 100, playing = false))
        assertTrue(written.last().completed)
    }

    private companion object {
        const val START_MS = 1_000_000L
        const val DURATION_MS = 100_000L
    }
}
