package fr.swisaif.tayef.domain.watchnext

import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressRepository
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryWatchNextStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeProgress(var records: Map<ProgressKey, ProgressRecord> = emptyMap()) : ProgressRepository {
    override fun observe(sourceId: String): Flow<Map<ProgressKey, ProgressRecord>> = flowOf(records)
    override suspend fun get(key: ProgressKey): ProgressRecord? = records[key]
    override suspend fun upsertAll(records: Collection<ProgressRecord>) = Unit
    override suspend fun remove(key: ProgressKey) = Unit
    override suspend fun clear(sourceId: String) = Unit
    override suspend fun clearAll() = Unit
}

/**
 * Lien de reprise de l'accueil système, à froid et à chaud : le jeton est résolu dans Tayef, avec la dernière progression
 * locale ; source déconnectée, autre source, contenu supprimé et jeton inconnu ont chacun leur issue. Aucun accès réseau.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ResumeResolverTest {

    private val source = Fixtures.SOURCE_A
    private val store = InMemoryWatchNextStore()
    private val progress = FakeProgress()
    private var currentSource: String? = source
    private var unavailable = setOf<String>()

    private val resolver = ResumeResolver(
        store = store,
        progress = progress,
        policy = { WatchedPolicy() },
        sourceId = { currentSource },
        availability = ContentAvailability { ref -> if (ref.contentId in unavailable) false else null },
    )

    private fun publishMovie(position: Long = 1_800_000): String {
        val record = Fixtures.progressRecord("201", positionMs = position, durationMs = 6_000_000, updatedAt = 5_000, title = "Film fictif")
        progress.records = mapOf(record.key to record)
        val ref = WatchNextRef(source, ProgressType.MOVIE, "201")
        val token = WatchNextTokens.of(ref)
        store.mappings = mapOf(token to WatchNextMapping(ref, "Film fictif", programId = 100L, engagementMs = 5_000))
        return token
    }

    @Test
    fun `a movie card resumes at the latest local position, not the one published earlier`() = runTest {
        val token = publishMovie(position = 1_800_000)
        // Après la publication, le film a avancé : la reprise utilise la progression locale du moment.
        val newer = Fixtures.progressRecord("201", positionMs = 3_000_000, durationMs = 6_000_000, updatedAt = 9_000, title = "Film fictif")
        progress.records = mapOf(newer.key to newer)

        val outcome = resolver.resolve(token) as ResumeOutcome.Play

        assertEquals(3_000_000L, outcome.startPositionMs)
        assertEquals("201", outcome.ref.contentId)
        assertEquals(ProgressType.MOVIE, outcome.ref.type)
        assertEquals("Film fictif", outcome.title)
        assertEquals(newer, outcome.record)
    }

    @Test
    fun `a next episode card starts from the beginning, it was never started`() = runTest {
        val ref = WatchNextRef(source, ProgressType.EPISODE, "e2", "series-1", 1, 2)
        val token = WatchNextTokens.of(ref)
        store.mappings = mapOf(token to WatchNextMapping(ref, "Série fictive"))
        val finished = Fixtures.episodeRecord("e1", positionMs = 3_000_000, completed = true, updatedAt = 400, next = EpisodeRef("e2", 1, 2))
        progress.records = mapOf(finished.key to finished)

        val outcome = resolver.resolve(token) as ResumeOutcome.Play

        assertEquals(0L, outcome.startPositionMs)
        assertNull("aucune progression pour l'épisode suivant", outcome.record)
        assertEquals("e2", outcome.ref.contentId)
        assertEquals("series-1", outcome.ref.seriesId)
        assertEquals("Série fictive", outcome.title)
    }

    @Test
    fun `an episode card resumes the episode at its own progress`() = runTest {
        val ref = WatchNextRef(source, ProgressType.EPISODE, "e2", "series-1", 1, 2)
        val token = WatchNextTokens.of(ref)
        store.mappings = mapOf(token to WatchNextMapping(ref, "Série fictive"))
        val started = Fixtures.episodeRecord("e2", episode = 2, positionMs = 750_000, updatedAt = 400, title = "Série fictive")
        progress.records = mapOf(started.key to started)

        val outcome = resolver.resolve(token) as ResumeOutcome.Play

        assertEquals(750_000L, outcome.startPositionMs)
    }

    @Test
    fun `a link resolves the same way when the application is cold or already open`() = runTest {
        val token = publishMovie()
        val inbox = ResumeInbox()

        // À froid : le lien est en attente avant tout écran ; à chaud : un nouveau lien arrive pendant la vie de l'application.
        inbox.offer(token)
        val cold = (inbox.pending.value?.let { resolver.resolve(it) }) as ResumeOutcome.Play
        assertTrue(inbox.consume(token))

        inbox.offer(token)
        val warm = (inbox.pending.value?.let { resolver.resolve(it) }) as ResumeOutcome.Play
        assertTrue(inbox.consume(token))

        assertEquals(cold, warm)
        assertEquals("rien n'attend plus", false, inbox.hasPending())
    }

    @Test
    fun `without a connected source the link cannot be played, the destination stays in the inbox`() = runTest {
        val token = publishMovie()
        currentSource = null
        val inbox = ResumeInbox()
        inbox.offer(token)

        assertEquals(ResumeOutcome.NoSource, resolver.resolve(token))
        assertTrue("la destination demandée est conservée pour après la reconnexion", inbox.hasPending())

        currentSource = source
        assertTrue(resolver.resolve(token) is ResumeOutcome.Play)
    }

    @Test
    fun `a card of another source is refused`() = runTest {
        val token = publishMovie()
        currentSource = Fixtures.SOURCE_B

        assertEquals(ResumeOutcome.OtherSource, resolver.resolve(token))
    }

    @Test
    fun `a content deleted from the catalog is unavailable`() = runTest {
        val token = publishMovie()
        unavailable = setOf("201")

        assertEquals(ResumeOutcome.Unavailable, resolver.resolve(token))
    }

    @Test
    fun `an unknown, forged or expired token is unavailable and never reads anything else`() = runTest {
        publishMovie()

        assertEquals(ResumeOutcome.Unavailable, resolver.resolve(WatchNextTokens.of(WatchNextRef(source, ProgressType.MOVIE, "999"))))
        assertEquals(ResumeOutcome.Unavailable, resolver.resolve("http://example.invalid/movie/u/p/1.mp4"))
        assertEquals(ResumeOutcome.Unavailable, resolver.resolve(""))
    }

    @Test
    fun `after the source is deleted the correspondence is gone and published links resolve to unavailable`() = runTest {
        val token = publishMovie()
        store.clear()

        assertEquals(ResumeOutcome.Unavailable, resolver.resolve(token))
    }
}





