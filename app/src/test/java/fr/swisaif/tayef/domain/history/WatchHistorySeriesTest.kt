package fr.swisaif.tayef.domain.history

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.testutil.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * « Continuer la lecture » pour les séries : un épisode commencé apparaît toujours, une seule carte par série, la fin
 * d'un épisode propose le suivant seulement s'il est identifié, sans jamais le marquer comme regardé ni toucher à la
 * progression de chaque épisode. Fixtures fictives.
 */
class WatchHistorySeriesTest {

    private val policy = WatchedPolicy()
    private val source = Fixtures.SOURCE_A

    private val e1 = EpisodeRef("e1", 1, 1)
    private val e2 = EpisodeRef("e2", 1, 2)
    private val e3 = EpisodeRef("e3", 1, 3)

    private fun entries(records: List<ProgressRecord>, hidden: Map<HistoryKey, Long> = emptyMap(), sourceId: String = source) =
        WatchHistory.entries(sourceId, records, policy, hidden)

    /** Épisode commencé à 10 min. */
    private fun started(id: String, at: Long, season: Int = 1, number: Int = 1, next: EpisodeRef? = null, seriesId: String = "series-1") =
        Fixtures.episodeRecord(id, season = season, episode = number, positionMs = 600_000, updatedAt = at, next = next, seriesId = seriesId, title = "Série")

    /** Épisode terminé (fin de lecture). */
    private fun finished(id: String, at: Long, season: Int = 1, number: Int = 1, next: EpisodeRef? = null, seriesId: String = "series-1") =
        Fixtures.episodeRecord(
            id, season = season, episode = number, positionMs = 3_000_000, completed = true, updatedAt = at, next = next,
            seriesId = seriesId, title = "Série",
        )

    @Test
    fun `a started episode appears on the home with its season, episode and progress`() {
        val list = entries(listOf(started("e2", 500, season = 2, number = 5)))

        val entry = list.single()
        assertEquals(ContentType.SERIES, entry.type)
        assertEquals("series-1", entry.contentId)
        assertEquals("e2", entry.episodeContentId)
        assertEquals(2, entry.season)
        assertEquals(5, entry.episode)
        assertFalse(entry.isNextEpisode)
        assertEquals(600_000L, entry.resumeRecord?.positionMs)
        assertEquals(500L, entry.lastWatchedAt)
    }

    @Test
    fun `an episode opened for less than the started threshold is not added, nor a movie`() {
        val record = Fixtures.episodeRecord("e1", positionMs = 5_000, updatedAt = 10)
        val movie = Fixtures.progressRecord("m1", positionMs = 5_000, updatedAt = 20)

        assertTrue("ouvrir ou effleurer un contenu ne l'ajoute pas", entries(listOf(record, movie)).isEmpty())
    }

    @Test
    fun `several episodes of one series give a single card, on the most recent interaction`() {
        val list = entries(
            listOf(started("e1", 100, number = 1), started("e3", 300, number = 3), started("e2", 200, number = 2)),
        )

        assertEquals(1, list.size)
        assertEquals("e3", list.single().episodeContentId)
        assertEquals(300L, list.single().lastWatchedAt)
    }

    @Test
    fun `two series are two cards, the most recently watched first`() {
        val list = entries(listOf(started("a1", 100, seriesId = "alpha"), started("b1", 300, seriesId = "beta")))

        assertEquals(listOf("beta", "alpha"), list.map { it.contentId })
    }

    @Test
    fun `a finished episode proposes the identified next episode, which is never marked as watched`() {
        val records = listOf(finished("e1", 400, next = e2))

        val entry = entries(records).single()

        assertTrue(entry.isNextEpisode)
        assertEquals("e2", entry.episodeContentId)
        assertEquals(1, entry.season)
        assertEquals(2, entry.episode)
        assertNull("jamais commencé : aucune progression sur la carte", entry.resumeRecord)
        assertEquals("trié sur la fin de l'épisode précédent", 400L, entry.lastWatchedAt)
        assertEquals("aucun enregistrement n'est créé ni modifié pour l'épisode suivant", 1, records.size)
    }

    @Test
    fun `a finished episode with no identified next episode does not end up on the home`() {
        // Dernier épisode de la série, ou enregistrement d'avant l'identification de l'épisode suivant.
        assertTrue(entries(listOf(finished("e3", 400, number = 3, next = null))).isEmpty())
    }

    @Test
    fun `the next episode started for a while is resumed, not proposed again`() {
        val list = entries(listOf(finished("e1", 400, next = e2), started("e2", 300, number = 2)))

        val entry = list.single()
        assertFalse(entry.isNextEpisode)
        assertEquals("e2", entry.episodeContentId)
        assertEquals(600_000L, entry.resumeRecord?.positionMs)
        assertEquals("trié sur la dernière interaction", 400L, entry.lastWatchedAt)
    }

    @Test
    fun `the next episode barely opened is still proposed as the next episode`() {
        val barely = Fixtures.episodeRecord("e2", episode = 2, positionMs = 8_000, updatedAt = 450)

        val entry = entries(listOf(finished("e1", 400, next = e2), barely)).single()

        assertTrue(entry.isNextEpisode)
        assertEquals("e2", entry.episodeContentId)
    }

    @Test
    fun `already watched next episodes are skipped along the identified chain`() {
        val list = entries(
            listOf(
                finished("e1", 500, next = e2),
                finished("e2", 100, number = 2, next = e3),
            ),
        )

        val entry = list.single()
        assertEquals("e3", entry.episodeContentId)
        assertEquals(3, entry.episode)
        assertEquals(500L, entry.lastWatchedAt)
    }

    @Test
    fun `a self-referencing or circular next episode never loops`() {
        val loop = listOf(finished("e1", 500, next = e2), finished("e2", 100, number = 2, next = e1))

        assertTrue(entries(loop).isEmpty())
    }

    @Test
    fun `the most recent interaction decides, an older started episode does not hide a newer finished one`() {
        val list = entries(listOf(started("e1", 100), finished("e5", 900, number = 5, next = EpisodeRef("e6", 1, 6))))

        val entry = list.single()
        assertTrue(entry.isNextEpisode)
        assertEquals("e6", entry.episodeContentId)
    }

    @Test
    fun `without any next episode, the older started episode is the fallback`() {
        val list = entries(listOf(started("e1", 100), finished("e5", 900, number = 5, next = null)))

        val entry = list.single()
        assertFalse(entry.isNextEpisode)
        assertEquals("e1", entry.episodeContentId)
        assertEquals("rang de sa propre lecture", 100L, entry.lastWatchedAt)
    }

    @Test
    fun `an episode watched by threshold only counts as finished`() {
        val almost = Fixtures.episodeRecord("e1", positionMs = 2_800_000, completed = false, updatedAt = 400, next = e2)

        val entry = entries(listOf(almost)).single()

        assertTrue(entry.isNextEpisode)
        assertEquals("e2", entry.episodeContentId)
    }

    @Test
    fun `a hidden next episode card stays hidden until the series is watched again, never because of a synchronization`() {
        val hidden = mapOf(HistoryKey(source, ContentType.SERIES, "series-1") to 500L)
        val records = listOf(finished("e1", 400, next = e2))

        assertTrue(entries(records, hidden).isEmpty())
        // Une synchronisation du catalogue ne change ni la progression ni les marques : même résultat.
        assertTrue(entries(records.toList(), hidden.toMap()).isEmpty())

        // Un épisode relu après le retrait fait reparaître la série.
        val later = records + started("e2", 700, number = 2)
        assertEquals("e2", entries(later, hidden).single().episodeContentId)
    }

    @Test
    fun `another source never leaks into the home`() {
        val other = Fixtures.episodeRecord("x1", positionMs = 600_000, updatedAt = 100, sourceId = Fixtures.SOURCE_B)

        assertTrue(entries(listOf(other)).isEmpty())
        assertEquals(1, entries(listOf(other), sourceId = Fixtures.SOURCE_B).size)
    }

    @Test
    fun `movies and series are mixed by recency`() {
        val movie = Fixtures.progressRecord("m1", positionMs = 600_000, updatedAt = 250, title = "Film")

        val list = entries(listOf(started("e1", 100), movie, finished("e2", 300, number = 2, next = e3)))

        assertEquals(listOf(ContentType.SERIES, ContentType.MOVIE), list.map { it.type })
        assertEquals(listOf(300L, 250L), list.map { it.lastWatchedAt })
    }
}


