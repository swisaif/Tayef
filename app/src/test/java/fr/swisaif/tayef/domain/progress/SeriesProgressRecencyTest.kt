package fr.swisaif.tayef.domain.progress

import fr.swisaif.tayef.testutil.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Reprise d'une série selon la **dernière interaction**, comme la rangée « Continuer la lecture » de l'Accueil :
 * la fin d'un épisode propose le suivant, un épisode commencé plus ancien ne le masque plus.
 */
class SeriesProgressRecencyTest {

    private val policy = WatchedPolicy()
    private val source = Fixtures.SOURCE_A

    private val e1 = EpisodeRef("e1", 1, 1)
    private val e2 = EpisodeRef("e2", 1, 2)
    private val e3 = EpisodeRef("e3", 1, 3)
    private val e4 = EpisodeRef("e4", 1, 4)
    private val all = listOf(e1, e2, e3, e4)

    private fun started(id: String, at: Long) = Fixtures.episodeRecord(id, positionMs = 600_000, updatedAt = at)

    private fun watched(id: String, at: Long) = Fixtures.episodeRecord(id, positionMs = 3_000_000, completed = true, updatedAt = at)

    private fun candidate(vararg records: ProgressRecord) =
        SeriesProgress.resumeCandidate(source, all, records.associateBy { it.key }, policy)

    @Test
    fun `a newer finished episode wins over an older started one that is not its next`() {
        // e1 commencé il y a longtemps, e3 regardé en entier ensuite : on propose e4, pas e1.
        assertEquals(e4, candidate(started("e1", 100), watched("e3", 900)))
    }

    @Test
    fun `the older started episode is the fallback when nothing follows the last finished one`() {
        assertEquals(e1, candidate(started("e1", 100), watched("e4", 900)))
    }

    @Test
    fun `a started episode newer than the last finished one is resumed`() {
        assertEquals(e3, candidate(watched("e1", 100), started("e3", 900)))
    }

    @Test
    fun `the started next episode is resumed even if it is older than the finished one before it`() {
        assertEquals(e2, candidate(watched("e1", 900), started("e2", 100)))
    }

    @Test
    fun `finishing an episode never makes the next one watched`() {
        val records = listOf(watched("e1", 100)).associateBy { it.key }

        assertEquals(e2, SeriesProgress.resumeCandidate(source, all, records, policy))
        assertEquals(
            "l'épisode suivant n'a aucun enregistrement : jamais regardé, jamais commencé",
            WatchStatus.NOT_STARTED,
            policy.status(records[ProgressKey(source, ProgressType.EPISODE, "e2")]),
        )
    }

    @Test
    fun `no candidate without any started or finished episode`() {
        assertNull(candidate(Fixtures.episodeRecord("e1", positionMs = 5_000, updatedAt = 10)))
    }
}

