package fr.swisaif.tayef.domain.watchnext

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.testutil.FakeWatchNextGateway
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryWatchNextStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Publication Watch Next : insertion, mise à jour et suppression sans doublon, regroupement des demandes, retrait par
 * l'utilisateur depuis le lanceur ou depuis Tayef, source retirée ou changée, contenu supprimé, lanceur sans prise en
 * charge. Fournisseur et stockage factices en mémoire, fixtures fictives ; aucun lanceur réel n'est utilisé.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WatchNextSyncTest {

    private val source = Fixtures.SOURCE_A
    private val gateway = FakeWatchNextGateway()
    private val store = InMemoryWatchNextStore()

    private var currentSource = Fixtures.SOURCE_A
    private var records: List<ProgressRecord> = emptyList()
    private var hidden: Map<HistoryKey, Long> = emptyMap()
    private var connected = true
    private var unavailable = setOf<String>()

    private val inputs = WatchNextInputs {
        if (!connected) {
            null
        } else {
            WatchNextState(currentSource, records, hidden, WatchedPolicy(), secrets = listOf(Fixtures.USERNAME, Fixtures.PASSWORD))
        }
    }
    private val availability = ContentAvailability { ref -> if (ref.contentId in unavailable) false else null }

    private fun TestScope.sync() = WatchNextSync(backgroundScope, inputs, availability, gateway, store, debounceMs = 2_000)

    private fun movie(id: String, at: Long, position: Long = 1_800_000, duration: Long = 6_000_000, image: String? = "https://images.example.invalid/$id.jpg") =
        Fixtures.progressRecord(id, positionMs = position, durationMs = duration, updatedAt = at, title = "Film $id", image = image)

    private fun episode(
        id: String, at: Long, season: Int = 1, number: Int = 1, position: Long = 600_000, completed: Boolean = false,
        next: EpisodeRef? = null, seriesId: String = "series-1",
    ) = Fixtures.episodeRecord(
        id, season = season, episode = number, positionMs = position, completed = completed, updatedAt = at, next = next,
        seriesId = seriesId, title = "Série fictive", image = "https://images.example.invalid/$seriesId.jpg",
    )

    private fun tokenOf(type: ProgressType, id: String) = WatchNextTokens.of(WatchNextRef(source, type, id))

    // ---------------------------------------------------------------------------------- Insertion

    @Test
    fun `a started movie is published once, as CONTINUE, with title, poster, duration, position and engagement`() = runTest {
        records = listOf(movie("m1", at = 5_000))

        sync().reconcileNow()

        val entry = gateway.entries().single()
        assertEquals(WatchNextKind.CONTINUE, entry.kind)
        assertEquals("Film m1", entry.title)
        assertEquals("https://images.example.invalid/m1.jpg", entry.posterUrl)
        assertEquals(1_800_000L, entry.positionMs)
        assertEquals(6_000_000L, entry.durationMs)
        assertEquals(5_000L, entry.lastEngagementMs)
        assertFalse(entry.isEpisode)
        assertEquals(tokenOf(ProgressType.MOVIE, "m1"), entry.token)
        assertEquals("la correspondance locale est enregistrée", entry.ref, store.mappings.getValue(entry.token).ref)
    }

    @Test
    fun `a movie that was only opened, or whose duration is unknown, is not published`() = runTest {
        records = listOf(
            movie("opened", at = 1, position = 5_000),
            movie("no-duration", at = 2, duration = 0),
            movie("position-after-end", at = 3, position = 7_000_000),
        )

        sync().reconcileNow()

        assertTrue(gateway.rows.isEmpty())
    }

    @Test
    fun `favorites and the whole catalog are never published, only contents in progress`() = runTest {
        // Aucune progression : rien n'est publié, même si le catalogue ou les favoris existent par ailleurs.
        records = emptyList()

        sync().reconcileNow()

        assertTrue(gateway.rows.isEmpty())
        assertTrue(store.mappings.isEmpty())
    }

    @Test
    fun `at most ten cards are published, the most recent first`() = runTest {
        records = (1..15).map { movie("m$it", at = it * 1_000L) }

        sync().reconcileNow()

        assertEquals(WatchNextPlanner.MAX_ENTRIES, gateway.rows.size)
        assertEquals((6..15).map { "Film m$it" }.toSet(), gateway.entries().map { it.title }.toSet())
    }

    // ---------------------------------------------------------------------------------- Mise à jour sans doublon

    @Test
    fun `progress updates the existing card, never creates a duplicate`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000, position = 1_800_000))
        sync.reconcileNow()
        val programId = gateway.rows.keys.single()

        records = listOf(movie("m1", at = 900_000, position = 3_600_000))
        sync.reconcileNow()

        assertEquals("une seule ligne", 1, gateway.rows.size)
        assertEquals("même identifiant de ligne", programId, gateway.rows.keys.single())
        assertEquals(3_600_000L, gateway.entries().single().positionMs)
        assertEquals(1, gateway.inserts)
        assertEquals(1, gateway.updates)
        assertEquals("la correspondance suit l'identifiant de ligne", programId, store.mappings.values.single().programId)
    }

    @Test
    fun `an unchanged card is not rewritten, the launcher is not solicited for nothing`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        sync.reconcileNow()

        repeat(5) { sync.reconcileNow() }

        assertEquals(1, gateway.inserts)
        assertEquals(0, gateway.updates)
        assertEquals(0, gateway.deletes)
    }

    @Test
    fun `a lost correspondence reuses the existing card instead of duplicating it`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        sync.reconcileNow()
        store.mappings = emptyMap() // stockage perdu ou réinitialisé

        sync.reconcileNow()

        assertEquals(1, gateway.rows.size)
        assertEquals(1, gateway.inserts)
    }

    @Test
    fun `duplicate rows left in the provider are cleaned up to one per content`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        sync.reconcileNow()
        gateway.duplicate(tokenOf(ProgressType.MOVIE, "m1"))
        assertEquals(2, gateway.rows.size)

        sync.reconcileNow()

        assertEquals(1, gateway.rows.size)
    }

    @Test
    fun `requests close together are grouped into a single publication`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))

        repeat(10) { sync.request() } // pause, changement d'épisode, sortie, arrière-plan…
        advanceTimeBy(1_999)
        runCurrent()
        assertEquals("rien avant la fin du regroupement", 0, gateway.inserts)

        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, gateway.inserts)
        assertEquals(0, gateway.updates)
    }

    // ---------------------------------------------------------------------------------- Suppression et règles de progression

    @Test
    fun `a finished movie is removed from the system home`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        sync.reconcileNow()

        records = listOf(movie("m1", at = 9_000, position = 6_000_000).copy(completed = true))
        sync.reconcileNow()

        assertTrue(gateway.rows.isEmpty())
        assertTrue(store.mappings.isEmpty())
    }

    @Test
    fun `an entry removed from the history in Tayef disappears and does not come back until watched again`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        sync.reconcileNow()

        hidden = mapOf(HistoryKey(source, ContentType.MOVIE, "m1") to 6_000L)
        sync.reconcileNow()
        assertTrue(gateway.rows.isEmpty())
        sync.reconcileNow() // simple recomposition ou synchronisation : rien ne revient
        assertTrue(gateway.rows.isEmpty())

        records = listOf(movie("m1", at = 7_000, position = 2_400_000))
        sync.reconcileNow()
        assertEquals(1, gateway.rows.size)
    }

    // ---------------------------------------------------------------------------------- Séries

    @Test
    fun `a series gives one card on the episode to resume, with season and episode`() = runTest {
        records = listOf(
            episode("e1", at = 100, number = 1),
            episode("e2", at = 300, number = 2, season = 2),
            episode("e3", at = 200, number = 3),
        )

        sync().reconcileNow()

        val entry = gateway.entries().single()
        assertTrue(entry.isEpisode)
        assertEquals(WatchNextKind.CONTINUE, entry.kind)
        assertEquals("Série fictive", entry.title)
        assertEquals("e2", entry.ref.contentId)
        assertEquals("series-1", entry.ref.seriesId)
        assertEquals(2, entry.ref.season)
        assertEquals(2, entry.ref.episode)
        assertEquals(600_000L, entry.positionMs)
    }

    @Test
    fun `finishing an episode replaces the card by the identified next episode, as NEXT without a position`() = runTest {
        val sync = sync()
        records = listOf(episode("e1", at = 100, number = 1, next = EpisodeRef("e2", 1, 2)))
        sync.reconcileNow()
        val firstToken = gateway.tokens().single()

        records = listOf(episode("e1", at = 400, number = 1, position = 3_000_000, completed = true, next = EpisodeRef("e2", 1, 2)))
        sync.reconcileNow()

        val entry = gateway.entries().single()
        assertEquals(WatchNextKind.NEXT, entry.kind)
        assertEquals("e2", entry.ref.contentId)
        assertEquals(2, entry.ref.episode)
        assertEquals(0L, entry.positionMs)
        assertNotEquals("l'épisode terminé n'est plus publié", firstToken, entry.token)
        assertEquals(1, gateway.rows.size)
    }

    @Test
    fun `a finished episode without an identified next episode leaves the system home`() = runTest {
        val sync = sync()
        records = listOf(episode("e9", at = 100, number = 9))
        sync.reconcileNow()
        assertEquals(1, gateway.rows.size)

        records = listOf(episode("e9", at = 400, number = 9, position = 3_000_000, completed = true, next = null))
        sync.reconcileNow()

        assertTrue(gateway.rows.isEmpty())
    }

    // ---------------------------------------------------------------------------------- Retrait par l'utilisateur depuis le lanceur

    @Test
    fun `a card removed from the launcher is not published again by a simple synchronization`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        sync.reconcileNow()
        val token = gateway.tokens().single()

        gateway.removeFromLauncher(token)
        sync.reconcileNow()
        sync.reconcileNow()

        assertTrue("l'utilisateur l'a retirée : on n'insiste pas", gateway.rows.isEmpty())
        assertEquals(1, gateway.inserts)
        assertEquals("la marque de retrait est mémorisée", 5_000L, store.mappings.getValue(token).dismissedAtMs)
    }

    @Test
    fun `a removed card comes back only after a later interaction with the content`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        sync.reconcileNow()
        gateway.removeFromLauncher(gateway.tokens().single())
        sync.reconcileNow()

        records = listOf(movie("m1", at = 5_000, position = 2_000_000)) // même interaction : toujours retirée
        sync.reconcileNow()
        assertTrue(gateway.rows.isEmpty())

        records = listOf(movie("m1", at = 8_000, position = 2_400_000)) // le contenu est relu
        sync.reconcileNow()

        assertEquals(1, gateway.rows.size)
        assertNull(store.mappings.values.single().dismissedAtMs)
    }

    @Test
    fun `a card that is no longer browsable counts as removed by the user and is cleaned up`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        sync.reconcileNow()
        gateway.rows.values.single().browsable = false

        sync.reconcileNow()

        assertTrue(gateway.rows.isEmpty())
        assertEquals(1, gateway.inserts)
    }

    // ---------------------------------------------------------------------------------- Sources, contenus supprimés, compatibilité

    @Test
    fun `without a connected source every card and the correspondence are removed`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000), movie("m2", at = 6_000))
        sync.reconcileNow()
        assertEquals(2, gateway.rows.size)

        connected = false
        sync.reconcileNow()

        assertTrue(gateway.rows.isEmpty())
        assertTrue(store.mappings.isEmpty())
    }

    @Test
    fun `deleting the source clears every card and the correspondence at once`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        sync.reconcileNow()

        sync.clearAll()

        assertTrue(gateway.rows.isEmpty())
        assertTrue(store.mappings.isEmpty())
    }

    @Test
    fun `cards of another source are removed when the source changes`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        sync.reconcileNow()
        val oldToken = gateway.tokens().single()

        // Autre source connectée : seules ses propres cartes existent ; celles de l'ancienne source sont retirées.
        currentSource = Fixtures.SOURCE_B
        records = listOf(Fixtures.progressRecord("x1", sourceId = Fixtures.SOURCE_B, positionMs = 1_800_000, updatedAt = 9_000, title = "Autre"))
        sync.reconcileNow()

        assertFalse(oldToken in gateway.tokens())
        assertEquals(listOf("Autre"), gateway.entries().map { it.title })
        assertTrue("aucune correspondance de l'ancienne source", store.mappings.values.all { it.ref.sourceId == Fixtures.SOURCE_B })
    }

    @Test
    fun `a content deleted from the catalog is removed, an unknown availability keeps the card`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000), movie("m2", at = 6_000))
        sync.reconcileNow()

        unavailable = setOf("m1")
        sync.reconcileNow()

        assertEquals(listOf("Film m2"), gateway.entries().map { it.title })
        assertTrue(store.mappings.keys.none { it == tokenOf(ProgressType.MOVIE, "m1") })
    }

    @Test
    fun `a launcher without support never makes Tayef fail`() = runTest {
        gateway.available = false
        records = listOf(movie("m1", at = 5_000))
        val sync = sync()

        sync.request()
        advanceTimeBy(5_000)
        runCurrent()
        sync.reconcileNow()
        sync.clearAll()

        assertEquals(0, gateway.inserts)
        assertTrue(gateway.rows.isEmpty())
    }

    @Test
    fun `a refused insertion is retried at the next publication, and the link still resolves meanwhile`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000))
        gateway.failInserts = true
        sync.reconcileNow()
        assertTrue(gateway.rows.isEmpty())
        assertEquals("le lien reste résoluble", 1, store.mappings.size)
        assertNull(store.mappings.values.single().programId)

        gateway.failInserts = false
        sync.reconcileNow()

        assertEquals(1, gateway.rows.size)
    }

    @Test
    fun `a refused update keeps the previous card and tries again later`() = runTest {
        val sync = sync()
        records = listOf(movie("m1", at = 5_000, position = 1_800_000))
        sync.reconcileNow()
        gateway.failUpdates = true
        records = listOf(movie("m1", at = 900_000, position = 3_600_000))
        sync.reconcileNow()
        assertEquals(1_800_000L, gateway.entries().single().positionMs)

        gateway.failUpdates = false
        sync.reconcileNow()

        assertEquals(3_600_000L, gateway.entries().single().positionMs)
        assertEquals(1, gateway.rows.size)
    }

    // ---------------------------------------------------------------------------------- Diagnostic (ticket #50)

    @Test
    fun `the diagnostic counts the planned and published cards`() = runTest {
        records = listOf(movie("m1", at = 5_000), movie("m2", at = 6_000), episode("e1", at = 7_000))
        val sync = sync()

        val before = sync.diagnose()
        assertEquals(WatchNextDiagnostics(available = true, planned = 3, published = 0, lastError = null), before)

        sync.reconcileNow()

        assertEquals(WatchNextDiagnostics(available = true, planned = 3, published = 3, lastError = null), sync.diagnose())
    }

    @Test
    fun `the diagnostic shows a provider refusal without any data`() = runTest {
        records = listOf(movie("m1", at = 5_000))
        gateway.failInserts = true
        gateway.lastError = "SecurityException"
        val sync = sync()

        sync.reconcileNow()
        val diagnostics = sync.diagnose()

        assertEquals(1, diagnostics.planned)
        assertEquals(0, diagnostics.published)
        assertEquals("SecurityException", diagnostics.lastError)
    }

    @Test
    fun `the diagnostic of an unsupported device publishes nothing`() = runTest {
        records = listOf(movie("m1", at = 5_000))
        gateway.available = false

        val diagnostics = sync().diagnose()

        assertEquals(false, diagnostics.available)
        assertEquals(0, diagnostics.published)
    }

    @Test
    fun `the diagnostic without a source plans nothing`() = runTest {
        connected = false

        assertEquals(0, sync().diagnose().planned)
    }

    // ---------------------------------------------------------------------------------- Lecture du fournisseur (ticket #50)

    @Test
    fun `an unreadable provider never makes the cards look removed by the user`() = runTest {
        records = listOf(movie("m1", at = 5_000))
        val sync = sync()
        sync.reconcileNow()
        assertEquals(1, gateway.rows.size)

        gateway.failReads = true
        sync.reconcileNow()
        sync.reconcileNow()

        gateway.failReads = false
        records = listOf(movie("m1", at = 5_000, position = 2_400_000))
        sync.reconcileNow()

        assertEquals("la carte est toujours là, une seule fois", 1, gateway.rows.size)
        assertNull("jamais marquée retirée", store.mappings[tokenOf(ProgressType.MOVIE, "m1")]?.dismissedAtMs)
        assertEquals("et elle suit la progression", 2_400_000L, gateway.entries().single().positionMs)
    }

    @Test
    fun `an unreadable provider at the first publication publishes nothing and deletes nothing`() = runTest {
        records = listOf(movie("m1", at = 5_000))
        gateway.failReads = true

        sync().reconcileNow()

        assertEquals(0, gateway.inserts)
        assertEquals(0, gateway.deletes)
    }

    @Test
    fun `a card hidden by the launcher counts as removed by the user and is not republished`() = runTest {
        records = listOf(movie("m1", at = 5_000))
        val sync = sync()
        sync.reconcileNow()

        gateway.rows.values.single().browsable = false
        sync.reconcileNow()

        assertTrue("ligne masquée par le lanceur retirée", gateway.rows.isEmpty())
        assertEquals("non republiée", 1, gateway.inserts)
    }

    @Test
    fun `the diagnostic counts the cards hidden by the launcher and an unreadable provider`() = runTest {
        records = listOf(movie("m1", at = 5_000), movie("m2", at = 6_000))
        val sync = sync()
        sync.reconcileNow()
        gateway.rows.values.first().browsable = false

        val diagnostics = sync.diagnose()
        assertEquals(1, diagnostics.published)
        assertEquals(1, diagnostics.hiddenByLauncher)
        assertTrue(diagnostics.readable)

        gateway.failReads = true
        assertEquals(false, sync.diagnose().readable)
    }
}
