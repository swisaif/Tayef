package fr.swisaif.tayef.data.watchnext

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.watchnext.WatchNextMapping
import fr.swisaif.tayef.domain.watchnext.WatchNextRef
import fr.swisaif.tayef.domain.watchnext.WatchNextTokens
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

/** Correspondance jeton → contenu sur un vrai DataStore : persistance après redémarrage, effacement, valeur illisible, aucun secret stocké. */
class DataStoreWatchNextStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var fixture: DataStoreFixture
    private lateinit var store: DataStoreWatchNextStore

    private val ref = WatchNextRef(Fixtures.SOURCE_A, ProgressType.EPISODE, "5002", "301", 2, 5)
    private val token = WatchNextTokens.of(ref)
    private val mapping = WatchNextMapping(ref, "Série fictive", programId = 42, signature = "sig", engagementMs = 9_000, dismissedAtMs = null)

    @Before
    fun setUp() {
        fixture = DataStoreFixture(tmp.root, "watch_next")
        store = DataStoreWatchNextStore(fixture.store, json)
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    @Test
    fun `nothing stored gives an empty correspondence`() = runBlocking<Unit> {
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `the correspondence survives a restart`() = runBlocking<Unit> {
        store.save(mapOf(token to mapping))

        val reopened = DataStoreWatchNextStore(fixture.reopen(), json)

        assertEquals(mapOf(token to mapping), reopened.load())
    }

    @Test
    fun `saving an empty map and clearing both remove the entry`() = runBlocking<Unit> {
        store.save(mapOf(token to mapping))
        store.save(emptyMap())
        assertTrue(store.load().isEmpty())

        store.save(mapOf(token to mapping))
        store.clear()
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `an unreadable value gives an empty correspondence instead of an error`() = runBlocking<Unit> {
        fixture.store.edit { it[stringPreferencesKey("watch_next_mappings")] = "{pas du json" }

        assertTrue(store.load().isEmpty())
        store.save(mapOf(token to mapping))
        assertEquals(1, store.load().size)
    }

    @Test
    fun `the stored text holds no credential, no url and no server`() = runBlocking<Unit> {
        store.save(mapOf(token to mapping))

        val raw = fixture.store.data.first()[stringPreferencesKey("watch_next_mappings")]!!

        assertFalse(raw.contains(Fixtures.USERNAME))
        assertFalse(raw.contains(Fixtures.PASSWORD))
        assertFalse(raw.contains("http"))
        assertTrue("seulement l'identifiant interne de la source et celui du contenu", raw.contains(Fixtures.SOURCE_A))
    }
}

