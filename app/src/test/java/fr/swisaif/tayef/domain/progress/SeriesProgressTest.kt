package fr.swisaif.tayef.domain.progress

import fr.swisaif.tayef.testutil.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Dérivations propres aux séries (D14) : épisode à reprendre et statut « série terminée ».
 * Seuils : un épisode est « commencé » à partir de 30 s, « regardé » à 92 % de sa durée (3 000 000 ms ici).
 */
class SeriesProgressTest {

    private val policy = WatchedPolicy()
    private val source = Fixtures.SOURCE_A

    private val s1e1 = EpisodeRef("e11", season = 1, number = 1)
    private val s1e2 = EpisodeRef("e12", season = 1, number = 2)
    private val s1e3 = EpisodeRef("e13", season = 1, number = 3)
    private val s2e1 = EpisodeRef("e21", season = 2, number = 1)
    private val s2e2 = EpisodeRef("e22", season = 2, number = 2)
    private val all = listOf(s1e1, s1e2, s1e3, s2e1, s2e2)

    private fun started(id: String, updatedAt: Long, sourceId: String = source) =
        Fixtures.episodeRecord(id, positionMs = 600_000, updatedAt = updatedAt, sourceId = sourceId)

    private fun watched(id: String, updatedAt: Long, sourceId: String = source) =
        Fixtures.episodeRecord(id, positionMs = 3_000_000, completed = true, updatedAt = updatedAt, sourceId = sourceId)

    private fun barelyOpened(id: String, updatedAt: Long) =
        Fixtures.episodeRecord(id, positionMs = 10_000, updatedAt = updatedAt)

    private fun map(vararg records: ProgressRecord): Map<ProgressKey, ProgressRecord> = records.associateBy { it.key }

    private fun candidate(
        records: Map<ProgressKey, ProgressRecord>,
        episodes: List<EpisodeRef> = all,
        sourceId: String = source,
    ) = SeriesProgress.resumeCandidate(sourceId, episodes, records, policy)

    // ---------------------------------------------------------------- resumeCandidate

    @Test
    fun `nothing read gives no candidate`() {
        assertNull(candidate(emptyMap()))
    }

    @Test
    fun `an episode opened for less than 30 seconds is not a candidate`() {
        assertNull(candidate(map(barelyOpened("e11", 10))))
    }

    @Test
    fun `single started episode is the candidate`() {
        assertEquals(s1e2, candidate(map(started("e12", 10))))
    }

    @Test
    fun `most recent started episode wins by updatedAt, not by order`() {
        val records = map(started("e12", updatedAt = 100), started("e21", updatedAt = 300), started("e13", updatedAt = 200))
        assertEquals(s2e1, candidate(records))
    }

    @Test
    fun `a started episode wins over a more recently watched one`() {
        val records = map(watched("e11", updatedAt = 900), started("e12", updatedAt = 100))
        assertEquals(s1e2, candidate(records))
    }

    @Test
    fun `without a started episode the candidate follows the last watched one`() {
        val records = map(watched("e11", updatedAt = 100), watched("e12", updatedAt = 200))
        assertEquals(s1e3, candidate(records))
    }

    @Test
    fun `the last watched episode is the most recently read, not the highest numbered`() {
        // e13 a été regardé en premier, e11 en dernier : on reprend après e11, donc e12.
        val records = map(watched("e13", updatedAt = 100), watched("e11", updatedAt = 500))
        assertEquals(s1e2, candidate(records))
    }

    @Test
    fun `candidate skips episodes already watched after the last watched one`() {
        val records = map(
            watched("e11", updatedAt = 500),
            watched("e12", updatedAt = 100),
            watched("e13", updatedAt = 200),
        )
        // Dernier lu = e11 ; e12 et e13 sont déjà regardés : on passe à la saison 2.
        assertEquals(s2e1, candidate(records))
    }

    @Test
    fun `candidate crosses the season boundary`() {
        val records = map(watched("e13", updatedAt = 100))
        assertEquals(s2e1, candidate(records))
    }

    @Test
    fun `no candidate when everything is watched`() {
        val records = all.mapIndexed { index, e -> watched(e.contentId, updatedAt = index + 1L) }
        assertNull(candidate(records.associateBy { it.key }))
    }

    @Test
    fun `no candidate when the last watched episode is the final one`() {
        assertNull(candidate(map(watched("e22", updatedAt = 100))))
    }

    @Test
    fun `episodes given out of order are sorted by season then number`() {
        val shuffled = listOf(s2e2, s1e3, s2e1, s1e1, s1e2)
        // Dernier regardé : S1É2 ; l'épisode suivant dans l'ordre de lecture est S1É3, pas S2É2.
        val records = map(watched("e12", updatedAt = 100))
        assertEquals(s1e3, candidate(records, episodes = shuffled))
    }

    @Test
    fun `out of order episodes still cross seasons correctly`() {
        val shuffled = listOf(s2e2, s1e3, s2e1, s1e1, s1e2)
        assertEquals(s2e1, candidate(map(watched("e13", updatedAt = 100)), episodes = shuffled))
    }

    @Test
    fun `progress from another source is ignored`() {
        val records = map(started("e12", updatedAt = 100, sourceId = Fixtures.SOURCE_B))
        assertNull(candidate(records))
        // Contrôle positif : la même progression sous la bonne source est prise en compte.
        assertEquals(s1e2, candidate(map(started("e12", updatedAt = 100))))
    }

    @Test
    fun `another source never overrides the progress of the requested source`() {
        val records = map(
            started("e11", updatedAt = 100),
            started("e13", updatedAt = 999, sourceId = Fixtures.SOURCE_B),
        )
        assertEquals(s1e1, candidate(records))
    }

    @Test
    fun `movie records with the same content id are ignored`() {
        val movieRecord = Fixtures.progressRecord(contentId = "e12", type = ProgressType.MOVIE, positionMs = 600_000)
        assertNull(candidate(map(movieRecord)))
    }

    @Test
    fun `records for episodes outside the list are ignored`() {
        assertNull(candidate(map(started("unknown-episode", updatedAt = 100))))
    }

    @Test
    fun `empty episode list gives no candidate`() {
        assertNull(candidate(map(started("e11", updatedAt = 100)), episodes = emptyList()))
    }

    // ---------------------------------------------------------------- isCompleted

    private fun completed(
        records: Map<ProgressKey, ProgressRecord>,
        episodes: List<EpisodeRef> = all,
        listComplete: Boolean = true,
        sourceId: String = source,
    ) = SeriesProgress.isCompleted(sourceId, episodes, listComplete, records, policy)

    private fun allWatched(sourceId: String = source): Map<ProgressKey, ProgressRecord> =
        all.mapIndexed { index, e -> watched(e.contentId, updatedAt = index + 1L, sourceId = sourceId) }
            .associateBy { it.key }

    @Test
    fun `series is completed when the list is complete and every episode is watched`() {
        assertTrue(completed(allWatched()))
    }

    @Test
    fun `partial or unknown episode list is never completed`() {
        assertFalse(completed(allWatched(), listComplete = false))
    }

    @Test
    fun `empty episode list is never completed`() {
        assertFalse(completed(allWatched(), episodes = emptyList()))
        assertFalse(completed(emptyMap(), episodes = emptyList()))
    }

    @Test
    fun `one unread episode prevents completion`() {
        val records = allWatched().toMutableMap()
        records.remove(ProgressKey(source, ProgressType.EPISODE, "e22"))
        assertFalse(completed(records))
    }

    @Test
    fun `one started episode prevents completion`() {
        val records = allWatched().toMutableMap()
        val e22 = started("e22", updatedAt = 99)
        records[e22.key] = e22
        assertFalse(completed(records))
    }

    @Test
    fun `episodes watched only by threshold count as watched`() {
        val records = all.mapIndexed { index, e ->
            // 2 800 000 / 3 000 000 = 93,3 % : « regardé » sans drapeau completed.
            Fixtures.episodeRecord(e.contentId, positionMs = 2_800_000, completed = false, updatedAt = index + 1L)
        }.associateBy { it.key }
        assertTrue(completed(records))
    }

    @Test
    fun `episodes watched by another source do not complete this source`() {
        assertFalse(completed(allWatched(sourceId = Fixtures.SOURCE_B)))
        // Contrôle positif : la source B est bien terminée avec ses propres enregistrements.
        assertTrue(completed(allWatched(sourceId = Fixtures.SOURCE_B), sourceId = Fixtures.SOURCE_B))
    }

    @Test
    fun `no records means not completed`() {
        assertFalse(completed(emptyMap()))
    }
}
