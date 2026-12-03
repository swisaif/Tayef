package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import fr.swisaif.tayef.testutil.DataStoreFixture
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.domain.Clock
import kotlinx.coroutines.flow.Flow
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
 * DataStore qui compte les écritures **effectives** (la transformation change réellement les préférences) : mesure
 * déterministe de « aucune écriture répétée », sans dépendre des émissions d'un flux (qui peuvent être regroupées).
 */
private class CountingStore(private val inner: DataStore<Preferences>) : DataStore<Preferences> {
    @Volatile
    var effectiveWrites = 0
        private set

    override val data: Flow<Preferences> get() = inner.data

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        inner.updateData { current ->
            transform(current).also { updated -> if (updated != current) effectiveWrites++ }
        }
}

/**
 * Favoris sur un VRAI DataStore (fichier temporaire, JVM) : identité source + type + identifiant, aucun doublon, aucune
 * écriture répétée, isolation des sources, adoption des favoris d'avant l'identification par source, persistance après
 * redémarrage. Fixtures fictives uniquement.
 */
class DataStoreFavoritesRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private lateinit var fixture: DataStoreFixture
    private lateinit var repo: DataStoreFavoritesRepository

    private val sourceA = Fixtures.SOURCE_A
    private val sourceB = Fixtures.SOURCE_B

    @Before
    fun setUp() {
        fixture = DataStoreFixture(tmp.root, "session")
        repo = DataStoreFavoritesRepository(fixture.store, json)
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    private fun favorite(id: String, type: ContentType = ContentType.MOVIE, source: String = sourceA, title: String = "Titre $id") =
        FavoriteItem(type, id, title, image = null, extension = null, sourceId = source)

    private suspend fun ids(source: String = sourceA): List<String> = repo.observe(source).first().map { it.id }

    @Test
    fun `an added favorite is observed, newest first`() = runBlocking<Unit> {
        assertTrue(repo.add(favorite("m1")))
        assertTrue(repo.add(favorite("m2")))

        assertEquals(listOf("m2", "m1"), ids())
    }

    @Test
    fun `adding the same favorite twice writes once and never duplicates it`() = runBlocking<Unit> {
        val counting = CountingStore(fixture.store)
        val counted = DataStoreFavoritesRepository(counting, json)

        assertTrue(counted.add(favorite("m1")))
        assertEquals(1, counting.effectiveWrites)
        assertFalse("le favori existe déjà : rien n'est ajouté", counted.add(favorite("m1")))
        assertFalse("même identité, titre différent : toujours le même favori", counted.add(favorite("m1", title = "Autre titre")))

        assertEquals("les deux ajouts redondants n'ont produit aucune écriture", 1, counting.effectiveWrites)
        assertEquals(listOf("m1"), ids())
        assertEquals("Titre m1", repo.observe(sourceA).first().single().title)
    }

    @Test
    fun `removing an absent favorite writes nothing`() = runBlocking<Unit> {
        repo.add(favorite("m1"))
        val counting = CountingStore(fixture.store)
        val counted = DataStoreFavoritesRepository(counting, json)

        assertFalse(counted.remove(FavoriteKey(sourceA, ContentType.MOVIE, "absent")))
        assertFalse("un autre type avec le même identifiant n'est pas ce favori", counted.remove(FavoriteKey(sourceA, ContentType.SERIES, "m1")))
        assertEquals("aucune écriture", 0, counting.effectiveWrites)

        assertTrue(counted.add(favorite("m2")))
        assertEquals(1, counting.effectiveWrites)
        assertEquals(listOf("m2", "m1"), ids())
    }

    @Test
    fun `the same id for a different type is a different favorite`() = runBlocking<Unit> {
        repo.add(favorite("42", ContentType.MOVIE))
        repo.add(favorite("42", ContentType.SERIES))
        repo.add(favorite("42", ContentType.LIVE))

        assertEquals(3, repo.observe(sourceA).first().size)
        repo.remove(FavoriteKey(sourceA, ContentType.SERIES, "42"))
        assertEquals(setOf(ContentType.MOVIE, ContentType.LIVE), repo.observe(sourceA).first().map { it.type }.toSet())
    }

    @Test
    fun `a series favorite does not make its episodes favorites`() = runBlocking<Unit> {
        repo.add(favorite("series-1", ContentType.SERIES))

        val favorites = repo.observe(sourceA).first()
        assertEquals(listOf(ContentType.SERIES), favorites.map { it.type })
        assertTrue(favorites.none { it.id == "episode-1" })
    }

    @Test
    fun `sources never share favorites`() = runBlocking<Unit> {
        repo.add(favorite("m1", source = sourceA))
        repo.add(favorite("m1", source = sourceB))
        repo.add(favorite("m2", source = sourceB))

        assertEquals(listOf("m1"), ids(sourceA))
        assertEquals(listOf("m2", "m1"), ids(sourceB))
        repo.remove(FavoriteKey(sourceB, ContentType.MOVIE, "m1"))
        assertEquals("retirer dans une source n'affecte pas l'autre", listOf("m1"), ids(sourceA))
        assertEquals(listOf("m2"), ids(sourceB))
    }

    @Test
    fun `adding a favorite without a source is refused`() = runBlocking<Unit> {
        val failure = runCatching { repo.add(favorite("m1", source = "")) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun `favorites saved before sources were identified are adopted by the first source that meets them`() = runBlocking<Unit> {
        // Ancien format : aucune clé sourceId dans le JSON.
        fixture.store.edit {
            it[FavoritesPreferenceKey] = """[{"type":"MOVIE","id":"old-1","title":"Ancien film"},{"type":"LIVE","id":"old-2","title":"Ancienne chaîne"}]"""
        }
        assertEquals("sans source, ils n'apparaissent dans aucune liste", emptyList<String>(), ids())

        repo.adoptLegacy(sourceA)

        assertEquals(listOf("old-1", "old-2"), ids())
        assertEquals(emptyList<String>(), ids(sourceB))
    }

    @Test
    fun `an operation on a source adopts legacy favorites and keeps them when the same content is added`() = runBlocking<Unit> {
        fixture.store.edit { it[FavoritesPreferenceKey] = """[{"type":"MOVIE","id":"old-1","title":"Ancien film"}]""" }

        assertFalse("déjà favori (hérité) : aucun doublon", repo.add(favorite("old-1")))
        assertTrue(repo.add(favorite("m2")))

        assertEquals(listOf("m2", "old-1"), ids())
    }

    @Test
    fun `clear removes only the favorites of one source and clearAll removes everything`() = runBlocking<Unit> {
        repo.add(favorite("m1", source = sourceA))
        repo.add(favorite("m1", source = sourceB))

        repo.clear(sourceA)
        assertEquals(emptyList<String>(), ids(sourceA))
        assertEquals(listOf("m1"), ids(sourceB))

        repo.clearAll()
        assertEquals(emptyList<String>(), ids(sourceB))
    }

    @Test
    fun `favorites survive a restart of the process`() = runBlocking<Unit> {
        repo.add(favorite("m1"))
        repo.add(favorite("s1", ContentType.SERIES))

        val reopened = DataStoreFavoritesRepository(fixture.reopen(), json)

        assertEquals(listOf("s1", "m1"), reopened.observe(sourceA).first().map { it.id })
        assertEquals(setOf(ContentType.MOVIE, ContentType.SERIES), reopened.observe(sourceA).first().map { it.type }.toSet())
    }

    @Test
    fun `favorite deletions remain pending until confirmed by the server`() = runBlocking<Unit> {
        var now = 100L
        val syncing = DataStoreFavoritesRepository(fixture.store, json, Clock { now })
        val favorite = favorite("m1")
        syncing.add(favorite)
        assertFalse(syncing.pendingSyncChanges(sourceA).single().deleted)

        now = 200
        syncing.remove(favorite.favoriteKey)
        val deletion = syncing.pendingSyncChanges(sourceA).single()
        assertTrue(deletion.deleted)
        assertEquals(200L, deletion.updatedAt)
        assertEquals(emptyList<String>(), syncing.observe(sourceA).first().map { it.id })

        syncing.mergeRemoteChanges(sourceA, listOf(deletion.copy(updatedAt = 300, pending = false)))
        assertTrue("la confirmation serveur acquitte le marqueur de suppression", syncing.pendingSyncChanges(sourceA).isEmpty())
    }

    @Test
    fun `accepted favorite changes are acknowledged only if they have not changed since upload`() = runBlocking<Unit> {
        var now = 100L
        val syncing = DataStoreFavoritesRepository(fixture.store, json, Clock { now })
        syncing.add(favorite("m1", title = "Before"))
        val uploaded = syncing.pendingSyncChanges(sourceA).single()
        syncing.acknowledgeSyncChanges(sourceA, listOf(uploaded))
        assertTrue(syncing.pendingSyncChanges(sourceA).isEmpty())

        now = 200
        syncing.add(favorite("m2", title = "Before"))
        val staleUpload = syncing.pendingSyncChanges(sourceA).single()
        syncing.remove(staleUpload.favoriteKey)
        syncing.add(favorite("m2", title = "After"))
        syncing.acknowledgeSyncChanges(sourceA, listOf(staleUpload))

        val pending = syncing.pendingSyncChanges(sourceA)
        assertEquals(listOf("m2"), pending.map { it.id })
        assertEquals("After", syncing.observe(sourceA).first().single { it.id == "m2" }.title)
    }

    @Test
    fun `a newer server favorite replaces local state but an older server deletion does not`() = runBlocking<Unit> {
        var now = 200L
        val syncing = DataStoreFavoritesRepository(fixture.store, json, Clock { now })
        val favorite = favorite("m1", title = "Local")
        syncing.add(favorite)

        syncing.mergeRemoteChanges(
            sourceA,
            listOf(FavoriteSyncChange(sourceA, ContentType.MOVIE, "m1", "Ancien", updatedAt = 100, deleted = true, pending = false)),
        )
        assertEquals("Local", syncing.observe(sourceA).first().single().title)
        assertTrue(syncing.pendingSyncChanges(sourceA).single().pending)

        now = 300
        syncing.mergeRemoteChanges(
            sourceA,
            listOf(FavoriteSyncChange(sourceA, ContentType.MOVIE, "m1", "Distant", updatedAt = now, deleted = false, pending = false)),
        )
        assertEquals("Distant", syncing.observe(sourceA).first().single().title)
        assertTrue(syncing.pendingSyncChanges(sourceA).isEmpty())
    }

    @Test
    fun `favorites echoed back by the server keep their place in the list`() = runBlocking<Unit> {
        repo.add(favorite("m1"))
        repo.add(favorite("m2"))
        repo.add(favorite("m3"))
        val sent = repo.pendingSyncChanges(sourceA)
        repo.acknowledgeSyncChanges(sourceA, sent)

        // Le serveur renvoie les trois dans son ordre d'écriture, puis un nouveau venu du web.
        val echoed = sent.sortedBy { it.id }.map { it.copy(pending = false) } +
            FavoriteSyncChange(sourceA, ContentType.MOVIE, "w1", "Du web", updatedAt = 50, deleted = false, pending = false)
        repo.mergeRemoteChanges(sourceA, echoed)

        assertEquals(listOf("w1", "m3", "m2", "m1"), ids())
        assertTrue(repo.pendingSyncChanges(sourceA).isEmpty())
    }

    @Test
    fun `a new link sends everything again, deletions included`() = runBlocking<Unit> {
        var now = 100L
        val syncing = DataStoreFavoritesRepository(fixture.store, json, Clock { now })
        syncing.add(favorite("m1"))
        syncing.add(favorite("m2"))
        now = 200
        syncing.remove(favorite("m2").favoriteKey)
        syncing.add(favorite("b1", source = sourceB))
        syncing.acknowledgeSyncChanges(sourceA, syncing.pendingSyncChanges(sourceA))
        assertTrue(syncing.pendingSyncChanges(sourceA).isEmpty())

        syncing.markAllPending(sourceA)

        val again = syncing.pendingSyncChanges(sourceA)
        assertEquals(setOf("m1" to false, "m2" to true), again.mapTo(HashSet()) { it.id to it.deleted })
        assertEquals("l'autre source n'est pas touchée", listOf("b1"), syncing.pendingSyncChanges(sourceB).map { it.id })
    }

    private suspend fun hasSyncJournal(): Boolean = fixture.store.data.first().asMap().keys.any { it.name == "favorites_sync_changes" }

    @Test
    fun `without a Tayef server, adding and removing favorites keeps no sync journal`() = runBlocking<Unit> {
        val local = DataStoreFavoritesRepository(fixture.store, json, Clock { 100L }, recordSyncChanges = false)
        assertTrue(local.add(favorite("m1")))
        assertTrue(local.add(favorite("m2")))
        assertTrue(local.remove(favorite("m1").favoriteKey))

        assertEquals(listOf("m2"), ids())
        assertFalse("aucun journal sans serveur", hasSyncJournal())
    }

    @Test
    fun `an old journal is dropped without a server, so a removed favorite never comes back at a later link`() = runBlocking<Unit> {
        // Compilation avec serveur : journal tenu, deux ajouts « à envoyer ».
        DataStoreFavoritesRepository(fixture.store, json, Clock { 100L }).apply {
            add(favorite("m1"))
            add(favorite("m2"))
        }
        assertTrue(hasSyncJournal())

        // Compilation sans serveur : m1 retiré, le journal devenu faux disparaît dans la même écriture.
        DataStoreFavoritesRepository(fixture.store, json, Clock { 200L }, recordSyncChanges = false).remove(favorite("m1").favoriteKey)
        assertFalse(hasSyncJournal())

        // Plus tard, liaison sur une compilation avec serveur : seul m2 part, avec l'heure 0 (inconnue), jamais m1.
        val linked = DataStoreFavoritesRepository(fixture.store, json, Clock { 300L })
        linked.markAllPending(sourceA)
        val sent = linked.pendingSyncChanges(sourceA)
        assertEquals(listOf("m2"), sent.map { it.id })
        assertFalse(sent.single().deleted)
        assertEquals(0L, sent.single().updatedAt)
    }

    @Test
    fun `a corrupted list is read as empty and then replaced by the next write`() = runBlocking<Unit> {
        fixture.store.edit { it[FavoritesPreferenceKey] = "{pas du json" }
        assertEquals(emptyList<String>(), ids())

        assertTrue(repo.add(favorite("m1")))

        assertEquals(listOf("m1"), ids())
    }
}



