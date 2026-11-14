package fr.swisaif.tayef.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.search.SearchHistory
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
 * Historique des recherches sur un VRAI DataStore (fichier temporaire, JVM) : 6 entrées au plus, doublons, suppression,
 * effacement, isolation des sources, persistance après redémarrage, aucune écriture répétée. Fixtures fictives.
 */
class DataStoreSearchHistoryRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var fixture: DataStoreFixture
    private lateinit var repo: DataStoreSearchHistoryRepository

    private val sourceA = Fixtures.SOURCE_A
    private val sourceB = Fixtures.SOURCE_B

    @Before
    fun setUp() {
        fixture = DataStoreFixture(tmp.root, "settings")
        repo = DataStoreSearchHistoryRepository(fixture.store, json)
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    private suspend fun entries(source: String = sourceA) = repo.observe(source).first()

    @Test
    fun `searches are stored newest first and at most six`() = runBlocking<Unit> {
        (1..9).forEach { assertTrue(repo.record(sourceA, "Recherche $it")) }

        assertEquals((9 downTo 4).map { "Recherche $it" }, entries())
        assertEquals(SearchHistory.MAX_ENTRIES, entries().size)
    }

    @Test
    fun `recording the first entry again writes nothing`() = runBlocking<Unit> {
        assertTrue(repo.record(sourceA, "Matrix"))

        assertFalse("déjà en tête : aucune écriture", repo.record(sourceA, "Matrix"))
        assertFalse("blancs superflus seulement : même forme lisible, aucune écriture", repo.record(sourceA, "  Matrix  "))
        assertEquals(listOf("Matrix"), entries())

        assertTrue("une autre forme lisible de la même recherche remplace la précédente", repo.record(sourceA, "matrix"))
        assertEquals(listOf("matrix"), entries())
    }

    @Test
    fun `ignored entries are never written`() = runBlocking<Unit> {
        assertFalse(repo.record(sourceA, ""))
        assertFalse(repo.record(sourceA, "   "))
        assertFalse(repo.record(sourceA, "http://example.invalid/player_api.php?username=fixture_user"))
        assertFalse(repo.record("", "Matrix"))

        assertEquals(emptyList<String>(), entries())
    }

    @Test
    fun `a reused search moves to the top, duplicates on the normalized form are merged`() = runBlocking<Unit> {
        repo.record(sourceA, "Dune")
        repo.record(sourceA, "Matrix")
        repo.record(sourceA, "Alien")

        repo.record(sourceA, "DUNE")

        assertEquals(listOf("DUNE", "Alien", "Matrix"), entries())
    }

    @Test
    fun `removing one entry and clearing all`() = runBlocking<Unit> {
        repo.record(sourceA, "Dune")
        repo.record(sourceA, "Matrix")

        assertTrue(repo.remove(sourceA, "dune"))
        assertFalse(repo.remove(sourceA, "dune"))
        assertEquals(listOf("Matrix"), entries())

        repo.clear(sourceA)
        assertEquals(emptyList<String>(), entries())
    }

    @Test
    fun `each source has its own history and clearing one leaves the other`() = runBlocking<Unit> {
        repo.record(sourceA, "Dune")
        repo.record(sourceB, "Alien")

        assertEquals(listOf("Dune"), entries(sourceA))
        assertEquals(listOf("Alien"), entries(sourceB))

        repo.clear(sourceA)
        assertEquals(emptyList<String>(), entries(sourceA))
        assertEquals(listOf("Alien"), entries(sourceB))
    }

    @Test
    fun `deleting the source clears every history`() = runBlocking<Unit> {
        repo.record(sourceA, "Dune")
        repo.record(sourceB, "Alien")

        repo.clearAll()

        assertEquals(emptyList<String>(), entries(sourceA))
        assertEquals(emptyList<String>(), entries(sourceB))
    }

    @Test
    fun `the history survives a restart`() = runBlocking<Unit> {
        repo.record(sourceA, "Dune")
        repo.record(sourceA, "مسلسل")

        val reopened = DataStoreSearchHistoryRepository(fixture.reopen(), json)

        assertEquals(listOf("مسلسل", "Dune"), reopened.observe(sourceA).first())
    }

    @Test
    fun `an unreadable stored value gives an empty history instead of an error`() = runBlocking<Unit> {
        fixture.store.edit { prefs -> prefs[stringPreferencesKey("search_history_$sourceA")] = "{pas du json" }

        assertEquals(emptyList<String>(), entries())
        assertTrue(repo.record(sourceA, "Dune"))
        assertEquals(listOf("Dune"), entries())
    }
}




