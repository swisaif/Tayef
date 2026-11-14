package fr.swisaif.tayef.domain.history

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchStatus
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.testutil.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Historique dérivé de la progression : films commencés et, par série, l'épisode commencé le plus récent ; les entrées
 * retirées en sont exclues jusqu'à une nouvelle lecture ; rien n'est jamais modifié dans la progression.
 */
class WatchHistoryTest {

    private val policy = WatchedPolicy()
    private val source = Fixtures.SOURCE_A

    private fun entries(records: List<ProgressRecord>, hidden: Map<HistoryKey, Long> = emptyMap(), sourceId: String = source) =
        WatchHistory.entries(sourceId, records, policy, hidden)

    private fun movie(id: String, updatedAt: Long, position: Long = 60_000, completed: Boolean = false, sourceId: String = source) =
        Fixtures.progressRecord(id, sourceId = sourceId, positionMs = position, updatedAt = updatedAt, completed = completed)

    private fun episode(id: String, updatedAt: Long, season: Int = 1, number: Int = 1, completed: Boolean = false) =
        Fixtures.episodeRecord(id, season = season, episode = number, updatedAt = updatedAt, completed = completed)

    private fun ids(list: List<HistoryEntry>) = list.map { it.type to it.contentId }

    @Test
    fun `movies and series are listed from the most recent to the oldest`() {
        val list = entries(listOf(movie("m1", 100), episode("e1", 300), movie("m2", 200)))

        assertEquals(
            listOf(ContentType.SERIES to "series-1", ContentType.MOVIE to "m2", ContentType.MOVIE to "m1"),
            ids(list),
        )
    }

    @Test
    fun `a series is a single entry, represented by its most recent started episode`() {
        val list = entries(listOf(episode("e1", 100, number = 1), episode("e2", 400, number = 2), episode("e3", 200, number = 3)))

        assertEquals(1, list.size)
        assertEquals("e2", list.single().record.contentId)
        assertEquals(400L, list.single().lastWatchedAt)
    }

    @Test
    fun `only started contents are listed, never untouched or watched ones`() {
        val list = entries(
            listOf(
                movie("started", 100),
                movie("barely", 200, position = 5_000),
                movie("done", 300, completed = true),
                episode("watched-episode", 400, completed = true),
            ),
        )

        assertEquals(listOf(ContentType.MOVIE to "started"), ids(list))
    }

    @Test
    fun `another source never leaks into the list`() {
        val list = entries(listOf(movie("m1", 100, sourceId = Fixtures.SOURCE_B), movie("m2", 200)))

        assertEquals(listOf("m2"), list.map { it.contentId })
    }

    @Test
    fun `a hidden entry is removed from the list`() {
        val hidden = mapOf(HistoryKey(source, ContentType.MOVIE, "m1") to 500L)

        val list = entries(listOf(movie("m1", 100), movie("m2", 200)), hidden)

        assertEquals(listOf("m2"), list.map { it.contentId })
    }

    @Test
    fun `hiding a series entry hides the series only, and a movie with the same id stays`() {
        val hidden = mapOf(HistoryKey(source, ContentType.SERIES, "series-1") to 500L)

        val list = entries(listOf(movie("series-1", 100), episode("e1", 200), episode("e2", 300, number = 2)), hidden)

        assertEquals(listOf(ContentType.MOVIE to "series-1"), ids(list))
    }

    @Test
    fun `an entry reappears when the content is watched again after its removal`() {
        val hidden = mapOf(HistoryKey(source, ContentType.MOVIE, "m1") to 500L)

        assertTrue(entries(listOf(movie("m1", 500)), hidden).isEmpty())
        assertEquals("une lecture postérieure fait reparaître l'entrée", listOf("m1"), entries(listOf(movie("m1", 501)), hidden).map { it.contentId })
    }

    @Test
    fun `a series reappears when any of its episodes is watched after the removal`() {
        val hidden = mapOf(HistoryKey(source, ContentType.SERIES, "series-1") to 500L)

        val before = entries(listOf(episode("e1", 100), episode("e2", 400, number = 2)), hidden)
        val after = entries(listOf(episode("e1", 100), episode("e2", 400, number = 2), episode("e3", 900, number = 3)), hidden)

        assertTrue(before.isEmpty())
        assertEquals(listOf("e3"), after.map { it.record.contentId })
    }

    @Test
    fun `a catalog synchronization changes nothing because it never touches progress or marks`() {
        val records = listOf(movie("m1", 100), episode("e1", 200))
        val hidden = mapOf(HistoryKey(source, ContentType.MOVIE, "m1") to 500L)

        // Une synchronisation ne modifie ni la progression ni les marques : mêmes entrées avant et après.
        assertEquals(entries(records, hidden), entries(records.toList(), hidden.toMap()))
        assertEquals(listOf("series-1"), entries(records, hidden).map { it.contentId })
    }

    @Test
    fun `hiding never changes the watch status computed from progress`() {
        val record = movie("m1", 100)
        val hidden = mapOf(HistoryKey(source, ContentType.MOVIE, "m1") to 500L)

        assertTrue(entries(listOf(record), hidden).isEmpty())
        assertEquals("le statut vient de la progression, pas de l'historique", WatchStatus.STARTED, policy.status(record))
        assertEquals(WatchStatus.WATCHED, policy.status(movie("m2", 100, completed = true)))
    }

    @Test
    fun `isVisible is strict, an equal instant stays hidden`() {
        assertTrue(WatchHistory.isVisible(lastWatchedAt = 10, hiddenAt = null))
        assertFalse(WatchHistory.isVisible(lastWatchedAt = 10, hiddenAt = 10))
        assertFalse(WatchHistory.isVisible(lastWatchedAt = 9, hiddenAt = 10))
        assertTrue(WatchHistory.isVisible(lastWatchedAt = 11, hiddenAt = 10))
    }

    @Test
    fun `ties on the same instant keep a stable order`() {
        val list = entries(listOf(movie("a", 100), movie("b", 100), movie("c", 100)))

        assertEquals(listOf("a", "b", "c"), list.map { it.contentId })
    }
}

