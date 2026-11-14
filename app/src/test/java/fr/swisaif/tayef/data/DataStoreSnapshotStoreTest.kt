package fr.swisaif.tayef.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.session.ScrollPosition
import fr.swisaif.tayef.domain.session.SelectedContent
import fr.swisaif.tayef.domain.session.SessionSnapshot
import fr.swisaif.tayef.domain.session.SessionSnapshotCodec
import fr.swisaif.tayef.testutil.DataStoreFixture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Persistance de l'instantané de session sur un vrai DataStore temporaire (D16) : il survit à la fermeture du
 * processus, un contenu illisible est ignoré et rien de secret n'est écrit.
 */
class DataStoreSnapshotStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var fixture: DataStoreFixture
    private lateinit var store: DataStoreSnapshotStore

    @Before
    fun setUp() {
        fixture = DataStoreFixture(tmp.root, "snapshot")
        store = DataStoreSnapshotStore(fixture.store)
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    private fun sample() = SessionSnapshot(
        savedAtMs = 1_700_000_000_000,
        sourceId = "source-a",
        section = "MOVIES",
        path = listOf("12", "34"),
        sort = "RECENT",
        scroll = listOf(ScrollPosition(0, 5, 120), ScrollPosition(1, 2, 0)),
        focusKey = "MOVIE:42",
        selected = SelectedContent(type = "MOVIE", contentId = "42", title = "Film fictif", extension = "mp4"),
        playerOpen = true,
    )

    private suspend fun onlyKeyName(): String = fixture.store.data.first().asMap().keys.single().name

    @Test
    fun `load returns null when nothing was saved`() = runBlocking<Unit> {
        assertNull(store.load())
    }

    @Test
    fun `save then load round trips the snapshot`() = runBlocking<Unit> {
        store.save(sample())
        assertEquals(sample(), store.load())
    }

    @Test
    fun `a new save overwrites the previous snapshot`() = runBlocking<Unit> {
        store.save(sample())
        val newer = sample().copy(section = "SERIES", path = emptyList(), savedAtMs = 1_700_000_100_000)
        store.save(newer)
        assertEquals(newer, store.load())
    }

    @Test
    fun `clear removes the snapshot`() = runBlocking<Unit> {
        store.save(sample())
        store.clear()
        assertNull(store.load())
    }

    @Test
    fun `snapshot survives closing and reopening the same file`() = runBlocking<Unit> {
        store.save(sample())
        val reopened = DataStoreSnapshotStore(fixture.reopen())
        assertEquals(sample(), reopened.load())
    }

    @Test
    fun `a cleared snapshot stays cleared after a reopen`() = runBlocking<Unit> {
        store.save(sample())
        store.clear()
        val reopened = DataStoreSnapshotStore(fixture.reopen())
        assertNull(reopened.load())
    }

    @Test
    fun `corrupted stored snapshot loads as null`() = runBlocking<Unit> {
        store.save(sample())
        assertEquals(sample(), store.load()) // contrôle positif
        val name = onlyKeyName()
        for (garbage in listOf("{ not json", "[]", "42", "")) {
            fixture.store.edit { it[stringPreferencesKey(name)] = garbage }
            assertNull("contenu <$garbage>", store.load())
        }
    }

    @Test
    fun `stored snapshot with another schema version loads as null`() = runBlocking<Unit> {
        store.save(sample())
        val name = onlyKeyName()
        val otherVersion = SessionSnapshotCodec.encode(sample().copy(schemaVersion = SessionSnapshot.SCHEMA_VERSION + 1))
        fixture.store.edit { it[stringPreferencesKey(name)] = otherVersion }
        assertNull(store.load())
    }

    @Test
    fun `nothing secret is written to the DataStore`() = runBlocking<Unit> {
        store.save(sample())
        val stored = fixture.store.data.first().asMap().values.joinToString("\n") { it.toString() }
        for (forbidden in listOf("password", "username", "http", "://", "fixture_user", "fixture_password_not_real", "example.invalid")) {
            assertFalse("le magasin ne doit pas contenir « $forbidden »", stored.contains(forbidden, ignoreCase = true))
        }
    }
}
