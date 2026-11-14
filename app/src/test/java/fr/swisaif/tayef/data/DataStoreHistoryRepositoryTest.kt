package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.upsert
import fr.swisaif.tayef.testutil.DataStoreFixture
import fr.swisaif.tayef.testutil.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Entrées d'historique retirées, sur un VRAI DataStore partagé avec la progression : retirer ou rétablir une entrée ne
 * touche jamais un enregistrement de progression ; idempotence, isolation des sources, persistance après redémarrage.
 */
class DataStoreHistoryRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private lateinit var fixture: DataStoreFixture
    private lateinit var history: DataStoreHistoryRepository
    private lateinit var progress: DataStoreProgressRepository

    private val sourceA = Fixtures.SOURCE_A
    private val sourceB = Fixtures.SOURCE_B

    @Before
    fun setUp() {
        fixture = DataStoreFixture(tmp.root, "progress")
        history = DataStoreHistoryRepository(fixture.store, json)
        progress = DataStoreProgressRepository(fixture.store, json)
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    private fun key(id: String, type: ContentType = ContentType.MOVIE, source: String = sourceA) = HistoryKey(source, type, id)

    private suspend fun hidden(source: String = sourceA) = history.observeHidden(source).first()

    @Test
    fun `a hidden entry is observed with the instant of its removal`() = runBlocking<Unit> {
        assertTrue(history.hide(key("m1"), 5_000))

        assertEquals(mapOf(key("m1") to 5_000L), hidden())
    }

    @Test
    fun `hiding twice at the same or an earlier instant writes nothing, a later instant moves the mark`() = runBlocking<Unit> {
        assertTrue(history.hide(key("m1"), 5_000))
        assertFalse(history.hide(key("m1"), 5_000))
        assertFalse(history.hide(key("m1"), 4_000))
        assertEquals(5_000L, hidden().getValue(key("m1")))

        assertTrue("un retrait postérieur remplace la marque", history.hide(key("m1"), 9_000))
        assertEquals(9_000L, hidden().getValue(key("m1")))
    }

    @Test
    fun `restore removes the mark and restoring an unmarked entry writes nothing`() = runBlocking<Unit> {
        history.hide(key("m1"), 5_000)

        assertTrue(history.restore(key("m1")))
        assertFalse(history.restore(key("m1")))
        assertFalse(history.restore(key("never-hidden")))

        assertEquals(emptyMap<HistoryKey, Long>(), hidden())
    }

    @Test
    fun `a movie and a series with the same id are distinct entries`() = runBlocking<Unit> {
        history.hide(key("42", ContentType.MOVIE), 1_000)
        history.hide(key("42", ContentType.SERIES), 2_000)

        assertEquals(setOf(ContentType.MOVIE, ContentType.SERIES), hidden().keys.map { it.type }.toSet())
        history.restore(key("42", ContentType.SERIES))
        assertEquals(mapOf(key("42", ContentType.MOVIE) to 1_000L), hidden())
    }

    @Test
    fun `sources never share marks`() = runBlocking<Unit> {
        history.hide(key("m1", source = sourceA), 1_000)
        history.hide(key("m1", source = sourceB), 2_000)

        assertEquals(mapOf(key("m1", source = sourceA) to 1_000L), hidden(sourceA))
        history.clear(sourceA)
        assertEquals(emptyMap<HistoryKey, Long>(), hidden(sourceA))
        assertEquals(mapOf(key("m1", source = sourceB) to 2_000L), hidden(sourceB))
    }

    @Test
    fun `clearAll forgets every mark of every source`() = runBlocking<Unit> {
        history.hide(key("m1", source = sourceA), 1_000)
        history.hide(key("m2", source = sourceB), 2_000)

        history.clearAll()

        assertEquals(emptyMap<HistoryKey, Long>(), hidden(sourceA))
        assertEquals(emptyMap<HistoryKey, Long>(), hidden(sourceB))
    }

    @Test
    fun `hiding and restoring never touch the progress records`() = runBlocking<Unit> {
        val movie = Fixtures.progressRecord("m1", positionMs = 90_000, updatedAt = 1_000)
        val finished = Fixtures.progressRecord("m2", completed = true, positionMs = 5_900_000, updatedAt = 2_000)
        val episode1 = Fixtures.episodeRecord("e1", season = 1, episode = 1, updatedAt = 3_000)
        val episode2 = Fixtures.episodeRecord("e2", season = 1, episode = 2, updatedAt = 4_000)
        listOf(movie, finished, episode1, episode2).forEach { progress.upsert(it) }
        val before = progress.observe(sourceA).first()

        history.hide(key("m1"), 10_000)
        history.hide(key("series-1", ContentType.SERIES), 10_000)
        assertEquals("masquer ne réécrit aucune progression", before, progress.observe(sourceA).first())
        history.restore(key("m1"))
        assertEquals("rétablir non plus", before, progress.observe(sourceA).first())

        // Les statuts « regardé » et les autres épisodes sont intacts.
        assertTrue(progress.get(finished.key)!!.completed)
        assertEquals(setOf("e1", "e2"), before.keys.filter { it.type == ProgressType.EPISODE }.map { it.contentId }.toSet())
    }

    @Test
    fun `progress writes never erase the marks`() = runBlocking<Unit> {
        history.hide(key("m1"), 10_000)

        progress.upsert(Fixtures.progressRecord("m1", positionMs = 120_000, updatedAt = 20_000))
        progress.upsert(Fixtures.progressRecord("m9", positionMs = 120_000, updatedAt = 20_000))

        assertEquals(mapOf(key("m1") to 10_000L), hidden())
    }

    @Test
    fun `marks survive a restart of the process`() = runBlocking<Unit> {
        history.hide(key("m1"), 5_000)
        history.hide(key("s1", ContentType.SERIES), 6_000)

        val reopened = DataStoreHistoryRepository(fixture.reopen(), json)

        assertEquals(
            mapOf(key("m1") to 5_000L, key("s1", ContentType.SERIES) to 6_000L),
            reopened.observeHidden(sourceA).first(),
        )
    }

    @Test
    fun `the number of marks per source is bounded, the most recent removals are kept`() = runBlocking<Unit> {
        val small = DataStoreHistoryRepository(fixture.store, json, maxMarksPerSource = 3)
        (1..5).forEach { small.hide(key("m$it"), it * 1_000L) }

        assertEquals(setOf("m3", "m4", "m5"), small.observeHidden(sourceA).first().keys.map { it.contentId }.toSet())
    }
}

