package fr.swisaif.tayef.data

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.history.WatchHistory
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.PlaybackPoint
import fr.swisaif.tayef.domain.progress.ProgressKey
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Chaîne « lecteur → sauvegarde → dépôt → requête locale → historique de l'Accueil » pour les épisodes : sauvegarde
 * pendant la lecture (pas seulement à la fermeture), une carte par série, épisode suivant identifié, métadonnées jamais
 * perdues, progression intacte. Vrai DataStore sur fichier temporaire, fixtures fictives.
 */
class EpisodeProgressPipelineTest {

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
    private val clock = FakeClock()
    private val policy = WatchedPolicy()
    private val source = Fixtures.SOURCE_A

    @Before
    fun setUp() {
        fixture = DataStoreFixture(tmp.root, "episodes")
        repository = DataStoreProgressRepository(fixture.store, json)
    }

    @After
    fun tearDown() = runBlocking {
        writerScope.cancel()
        fixture.close()
    }

    private fun tracker() = ProgressTracker(ProgressWriter(repository, writerScope), { policy }, clock)

    private fun target(id: String, season: Int, number: Int, next: EpisodeRef?, image: String? = "cover.png") = ProgressTarget(
        sourceId = source,
        type = ProgressType.EPISODE,
        contentId = id,
        seriesId = "series-1",
        season = season,
        episode = number,
        durationHintMs = 3_000_000,
        title = "Série fictive",
        image = image,
        extension = "mkv",
        next = next,
    )

    private fun key(id: String) = ProgressKey(source, ProgressType.EPISODE, id)

    private suspend fun entries() = WatchHistory.entries(source, repository.observe(source).first().values, policy)

    private fun play(tracker: ProgressTracker, seconds: Long) {
        tracker.onProgress(PlaybackPoint(seconds * 1_000, 3_000_000, isPlaying = true))
    }

    @Test
    fun `an episode is saved during playback and appears on the home without leaving the player`() = runBlocking<Unit> {
        val t = tracker()
        t.begin(target("e1", 1, 1, next = EpisodeRef("e2", 1, 2)))
        play(t, 1) // la lecture démarre
        clock.advance(10_000)
        play(t, 11) // première écriture périodique : aucune fermeture du lecteur n'est nécessaire
        awaitCondition("progression écrite pendant la lecture") { repository.get(key("e1")) != null }
        // 11 s : encore sous le seuil « commencé » (30 s)
        assertTrue(entries().isEmpty())

        clock.advance(25_000)
        play(t, 36)
        awaitCondition("écriture périodique suivante") { repository.get(key("e1"))?.positionMs == 36_000L }

        val entry = entries().single()
        assertEquals("series-1", entry.contentId)
        assertEquals(ContentType.SERIES, entry.type)
        assertEquals(1, entry.season)
        assertEquals(1, entry.episode)
        assertEquals("Série fictive", entry.record.title)
        assertEquals(36_000L, entry.resumeRecord?.positionMs)
    }

    @Test
    fun `pausing saves the position at once`() = runBlocking<Unit> {
        val t = tracker()
        t.begin(target("e1", 1, 1, next = null))
        play(t, 1)
        t.onPaused(PlaybackPoint(600_000, 3_000_000, isPlaying = false))

        awaitCondition("progression écrite à la pause") { repository.get(key("e1"))?.positionMs == 600_000L }
        assertEquals("e1", entries().single().episodeContentId)
    }

    @Test
    fun `changing episode keeps each episode own progress and the series stays a single card on the latest`() = runBlocking<Unit> {
        val t = tracker()
        t.begin(target("e1", 1, 1, next = EpisodeRef("e2", 1, 2)))
        play(t, 1)
        clock.advance(5_000)
        t.flush(PlaybackPoint(900_000, 3_000_000, isPlaying = true)) // changement d'épisode : écriture avant begin()
        awaitCondition("épisode 1 écrit") { repository.get(key("e1"))?.positionMs == 900_000L }

        clock.advance(60_000)
        t.begin(target("e2", 1, 2, next = EpisodeRef("e3", 1, 3)))
        play(t, 1)
        clock.advance(5_000)
        t.flush(PlaybackPoint(420_000, 3_000_000, isPlaying = true))
        awaitCondition("épisode 2 écrit") { repository.get(key("e2"))?.positionMs == 420_000L }

        assertEquals("la progression de chaque épisode est conservée", 900_000L, repository.get(key("e1"))?.positionMs)
        assertEquals(420_000L, repository.get(key("e2"))?.positionMs)
        val entry = entries().single()
        assertEquals("e2", entry.episodeContentId)
        assertEquals(2, entry.episode)
    }

    @Test
    fun `finishing an episode proposes the identified next one, which stays not started`() = runBlocking<Unit> {
        val t = tracker()
        t.begin(target("e1", 1, 1, next = EpisodeRef("e2", 1, 2)))
        play(t, 1)
        clock.advance(5_000)
        t.onEnded(PlaybackPoint(3_000_000, 3_000_000, isPlaying = false))
        awaitCondition("fin de l'épisode écrite") { repository.get(key("e1"))?.completed == true }

        val entry = entries().single()
        assertTrue(entry.isNextEpisode)
        assertEquals("e2", entry.episodeContentId)
        assertEquals(2, entry.episode)
        assertNull("l'épisode suivant n'a aucun enregistrement : jamais marqué regardé", repository.get(key("e2")))
        assertNotNull("l'épisode terminé garde son enregistrement", repository.get(key("e1")))
    }

    @Test
    fun `finishing the last episode does not invent a next one`() = runBlocking<Unit> {
        val t = tracker()
        t.begin(target("e9", 1, 9, next = null))
        play(t, 1)
        clock.advance(5_000)
        t.onEnded(PlaybackPoint(3_000_000, 3_000_000, isPlaying = false))
        awaitCondition("fin écrite") { repository.get(key("e9"))?.completed == true }

        assertTrue(entries().isEmpty())
    }

    @Test
    fun `a write without poster or duration never erases what is already known`() = runBlocking<Unit> {
        val t = tracker()
        t.begin(target("e1", 1, 1, next = EpisodeRef("e2", 1, 2)))
        play(t, 1)
        clock.advance(5_000)
        t.flush(PlaybackPoint(900_000, 3_000_000, isPlaying = true))
        awaitCondition("première écriture") { repository.get(key("e1"))?.positionMs == 900_000L }

        // Reprise depuis une fiche partielle : ni affiche, ni épisode suivant, durée inconnue du lecteur et de la fiche.
        val partial = target("e1", 1, 1, next = null, image = null).copy(durationHintMs = 0, title = null)
        val t2 = tracker()
        t2.begin(partial)
        play(t2, 1)
        clock.advance(5_000)
        t2.flush(PlaybackPoint(960_000, 0, isPlaying = true))
        awaitCondition("seconde écriture") { repository.get(key("e1"))?.positionMs == 960_000L }

        val record = repository.get(key("e1"))!!
        assertEquals("affiche conservée", "cover.png", record.image)
        assertEquals("titre conservé", "Série fictive", record.title)
        assertEquals("durée conservée", 3_000_000L, record.durationMs)
        assertEquals("épisode suivant conservé", EpisodeRef("e2", 1, 2), record.next)
        assertEquals("la position, elle, vient de la dernière écriture", 960_000L, record.positionMs)
        assertEquals("e1", entries().single().episodeContentId)
    }

    @Test
    fun `the progress and its next episode survive a restart`() = runBlocking<Unit> {
        val t = tracker()
        t.begin(target("e1", 1, 1, next = EpisodeRef("e2", 1, 2)))
        play(t, 1)
        clock.advance(5_000)
        t.onEnded(PlaybackPoint(3_000_000, 3_000_000, isPlaying = false))
        awaitCondition("fin écrite") { repository.get(key("e1"))?.completed == true }

        val reopened = DataStoreProgressRepository(fixture.reopen(), json)

        val record = reopened.get(key("e1"))!!
        assertTrue(record.completed)
        assertEquals(EpisodeRef("e2", 1, 2), record.next)
        assertFalse(WatchHistory.entries(source, reopened.observe(source).first().values, policy).isEmpty())
    }
}

