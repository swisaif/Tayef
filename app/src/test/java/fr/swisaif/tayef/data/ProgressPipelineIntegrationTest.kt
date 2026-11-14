package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.progress.PlaybackPoint
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressTarget
import fr.swisaif.tayef.domain.progress.ProgressTracker
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.testutil.DataStoreFixture
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.awaitCondition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Chaîne complète « la progression survit à la fermeture » : [ProgressTracker] → [ProgressWriter] (portée applicative)
 * → [DataStoreProgressRepository] → fichier ; puis fermeture du DataStore et relecture sur le même fichier.
 */
class ProgressPipelineIntegrationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private lateinit var fixture: DataStoreFixture
    private lateinit var repository: DataStoreProgressRepository
    private val writerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val clock = FakeClock(1_700_000_000_000)

    @Before
    fun setUp() {
        fixture = DataStoreFixture(tmp.root, "pipeline")
        repository = DataStoreProgressRepository(fixture.store, json)
    }

    @After
    fun tearDown() = runBlocking {
        writerScope.cancel()
        fixture.close()
    }

    private fun newTracker(): ProgressTracker =
        ProgressTracker(ProgressWriter(repository, writerScope), { WatchedPolicy() }, clock)

    @Test
    fun `position written when leaving the player is persisted and survives a restart`() = runBlocking<Unit> {
        val tracker = newTracker()
        val target = ProgressTarget(Fixtures.SOURCE_A, ProgressType.MOVIE, "movie-1")
        tracker.begin(target)
        tracker.onProgress(PlaybackPoint(0, 6_000_000, isPlaying = true))
        clock.advance(5_000)
        tracker.flush(PlaybackPoint(125_000, 6_000_000, isPlaying = true)) // sortie du lecteur

        val key = ProgressKey(Fixtures.SOURCE_A, ProgressType.MOVIE, "movie-1")
        awaitCondition("progression écrite par la portée applicative") { repository.get(key) != null }

        val reopened = DataStoreProgressRepository(fixture.reopen(), json)
        assertEquals(
            ProgressRecord(
                sourceId = Fixtures.SOURCE_A,
                type = ProgressType.MOVIE,
                contentId = "movie-1",
                positionMs = 125_000,
                durationMs = 6_000_000,
                completed = false,
                updatedAt = 1_700_000_005_000,
            ),
            reopened.get(key),
        )
    }

    @Test
    fun `end of playback is persisted as completed with the position at the duration`() = runBlocking<Unit> {
        val tracker = newTracker()
        tracker.begin(ProgressTarget(Fixtures.SOURCE_A, ProgressType.EPISODE, "ep-9", "series-1", 1, 9))
        tracker.onProgress(PlaybackPoint(0, 2_400_000, isPlaying = true))
        tracker.onEnded(PlaybackPoint(2_399_000, 2_400_000, isPlaying = false))

        val key = ProgressKey(Fixtures.SOURCE_A, ProgressType.EPISODE, "ep-9")
        awaitCondition("fin de lecture persistée") { repository.get(key) != null }

        val stored = DataStoreProgressRepository(fixture.reopen(), json).get(key)!!
        assertEquals(true, stored.completed)
        assertEquals(2_400_000L, stored.positionMs)
        assertEquals("series-1", stored.seriesId)
        assertEquals(1, stored.season)
        assertEquals(9, stored.episode)
    }

    @Test
    fun `a player that never played leaves no trace on disk`() = runBlocking<Unit> {
        val tracker = newTracker()
        tracker.begin(ProgressTarget(Fixtures.SOURCE_A, ProgressType.MOVIE, "broken-stream"))
        tracker.onProgress(PlaybackPoint(0, 0, isPlaying = false))
        tracker.flush(PlaybackPoint(0, 0, isPlaying = false))
        tracker.onEnded(PlaybackPoint(0, 0, isPlaying = false))

        // Contrôle positif : un autre contenu lu, lui, s'écrit ; on attend sa persistance pour être sûr que
        // la file de l'écrivain a eu le temps de tout traiter avant de conclure à l'absence d'écriture.
        val playable = ProgressTarget(Fixtures.SOURCE_A, ProgressType.MOVIE, "movie-ok")
        tracker.begin(playable)
        tracker.onProgress(PlaybackPoint(0, 6_000_000, isPlaying = true))
        tracker.flush(PlaybackPoint(70_000, 6_000_000, isPlaying = true))
        val okKey = ProgressKey(Fixtures.SOURCE_A, ProgressType.MOVIE, "movie-ok")
        awaitCondition("contenu lu persisté") { repository.get(okKey) != null }

        assertNull(repository.get(ProgressKey(Fixtures.SOURCE_A, ProgressType.MOVIE, "broken-stream")))
        assertEquals(1, repository.observe(Fixtures.SOURCE_A).first().size)
    }
}
