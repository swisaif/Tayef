package fr.swisaif.tayef.domain.history

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.watchnext.WatchNextRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * « Continuer à regarder » lance la lecture directement (ticket #57) : film à sa position, épisode commencé à sa
 * position, épisode suivant depuis le début. Entrées construites par [WatchHistory] à partir de progressions fictives.
 */
class HistoryResumeTest {

    private val policy = WatchedPolicy()
    private val source = "fixture_source"
    private val minute = 60_000L

    private fun movie(id: String, position: Long, duration: Long = 100 * minute) = ProgressRecord(
        sourceId = source, type = ProgressType.MOVIE, contentId = id, positionMs = position, durationMs = duration,
        updatedAt = 10L, title = "Film fictif", extension = "mkv",
    )

    private fun episode(id: String, season: Int, number: Int, position: Long, next: EpisodeRef? = null, updatedAt: Long = 10L) =
        ProgressRecord(
            sourceId = source, type = ProgressType.EPISODE, contentId = id, seriesId = "s1", season = season, episode = number,
            positionMs = position, durationMs = 40 * minute, updatedAt = updatedAt, title = "Série fictive", next = next,
        )

    private fun entryOf(vararg records: ProgressRecord): HistoryEntry = WatchHistory.entries(source, records.toList(), policy).single()

    @Test
    fun `a started movie plays at its saved position`() {
        val entry = entryOf(movie("m1", position = 25 * minute))

        val play = HistoryResume.of(entry, "Film fictif", policy)!!

        assertEquals(WatchNextRef(source, ProgressType.MOVIE, "m1"), play.ref)
        assertEquals(25 * minute, play.startPositionMs)
        assertEquals("mkv", play.record?.extension)
        assertEquals("Film fictif", play.title)
    }

    @Test
    fun `a started episode plays at its saved position, inside its series`() {
        val entry = entryOf(episode("e3", season = 1, number = 3, position = 12 * minute))

        val play = HistoryResume.of(entry, "Série fictive", policy)!!

        assertEquals(WatchNextRef(source, ProgressType.EPISODE, "e3", seriesId = "s1", season = 1, episode = 3), play.ref)
        assertEquals(12 * minute, play.startPositionMs)
    }

    @Test
    fun `a finished episode plays the next episode from the beginning`() {
        val finished = episode("e3", season = 1, number = 3, position = 40 * minute, next = EpisodeRef("e4", 1, 4))
        val entry = entryOf(finished)
        assertEquals(ContentType.SERIES, entry.type)

        val play = HistoryResume.of(entry, "Série fictive", policy)!!

        assertEquals(WatchNextRef(source, ProgressType.EPISODE, "e4", seriesId = "s1", season = 1, episode = 4), play.ref)
        assertEquals(0L, play.startPositionMs)
        assertNull("la progression de l'épisode terminé n'est pas celle du suivant", play.record)
    }

    @Test
    fun `the next episode already started resumes at its own position`() {
        val finished = episode("e3", 1, 3, position = 40 * minute, next = EpisodeRef("e4", 1, 4), updatedAt = 20L)
        val started = episode("e4", 1, 4, position = 5 * minute, updatedAt = 10L)

        val play = HistoryResume.of(entryOf(finished, started), "Série fictive", policy)!!

        assertEquals("e4", play.ref.contentId)
        assertEquals(5 * minute, play.startPositionMs)
    }
}
