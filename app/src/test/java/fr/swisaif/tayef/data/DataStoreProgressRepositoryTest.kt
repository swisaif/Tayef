package fr.swisaif.tayef.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.upsert
import fr.swisaif.tayef.testutil.DataStoreFixture
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.awaitCondition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Progression sur un VRAI DataStore (fichier temporaire, JVM) : clé `(sourceId, type, contentId)`, isolation des
 * sources, dernier enregistrement gagnant, élagage, persistance après fermeture et tolérance au JSON corrompu.
 */
class DataStoreProgressRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private lateinit var fixture: DataStoreFixture
    private lateinit var repo: DataStoreProgressRepository

    private val sourceA = Fixtures.SOURCE_A
    private val sourceB = Fixtures.SOURCE_B

    @Before
    fun setUp() {
        fixture = DataStoreFixture(tmp.root, "progress")
        repo = DataStoreProgressRepository(fixture.store, json)
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    private fun movie(
        id: String,
        source: String = sourceA,
        position: Long = 60_000,
        updatedAt: Long = 1_000,
    ) = Fixtures.progressRecord(contentId = id, sourceId = source, positionMs = position, updatedAt = updatedAt)

    private suspend fun contentIds(source: String = sourceA, repository: DataStoreProgressRepository = repo): Set<String> =
        repository.observe(source).first().keys.map { it.contentId }.toSet()

    // ---------------------------------------------------------------- Lecture et écriture

    @Test
    fun `get returns null for an unknown key and an empty store`() = runBlocking<Unit> {
        assertNull(repo.get(ProgressKey(sourceA, ProgressType.MOVIE, "nope")))
        assertEquals(emptyMap<ProgressKey, ProgressRecord>(), repo.observe(sourceA).first())
    }

    @Test
    fun `upsert then get returns the exact record`() = runBlocking<Unit> {
        val record = Fixtures.episodeRecord("ep-1", season = 2, episode = 7, positionMs = 123_456, updatedAt = 99)
        repo.upsert(record)
        assertEquals(record, repo.get(record.key))
    }

    @Test
    fun `upsertAll with an empty collection changes nothing`() = runBlocking<Unit> {
        val m1 = movie("m1")
        repo.upsert(m1)
        repo.upsertAll(emptyList())
        assertEquals(mapOf(m1.key to m1), repo.observe(sourceA).first())
    }

    @Test
    fun `last record wins for the same key, inside a batch and across batches`() = runBlocking<Unit> {
        repo.upsertAll(listOf(movie("m1", position = 10_000), movie("m1", position = 20_000), movie("m1", position = 30_000)))
        assertEquals(30_000L, repo.get(movie("m1").key)!!.positionMs)

        // Dernier gagnant même si sa position est plus petite ou son horodatage plus ancien.
        repo.upsert(movie("m1", position = 5_000, updatedAt = 1))
        val stored = repo.get(movie("m1").key)!!
        assertEquals(5_000L, stored.positionMs)
        assertEquals(1L, stored.updatedAt)
        assertEquals(1, repo.observe(sourceA).first().size)
    }

    @Test
    fun `key is source, type and content id only`() = runBlocking<Unit> {
        // Mêmes (source, type, contentId) mais toutes les autres données différentes : un seul enregistrement.
        val first = Fixtures.episodeRecord("42", season = 1, episode = 1, positionMs = 1_000_000, updatedAt = 10)
        val second = first.copy(seriesId = "other-series", season = 9, episode = 9, positionMs = 2_000_000, updatedAt = 20)
        repo.upsert(first)
        repo.upsert(second)
        assertEquals(1, repo.observe(sourceA).first().size)
        assertEquals(second, repo.get(first.key))
    }

    @Test
    fun `the title is display metadata only and never part of the key`() {
        // Le titre et l'affiche sont copiés de la source pour afficher « Continuer la lecture » sans charger le catalogue :
        // jamais une clé (maître 3.14) ; renommer le titre ne change pas l'identité de l'enregistrement.
        val original = Fixtures.progressRecord(contentId = "42").copy(title = "Ancien titre", image = "a.png")
        val renamed = original.copy(title = "Titre renommé", image = "b.png")
        assertEquals(original.key, renamed.key)
        assertEquals(ProgressKey(original.sourceId, original.type, "42"), original.key)
    }

    @Test
    fun `same content id with a different type is a different record`() = runBlocking<Unit> {
        val asMovie = Fixtures.progressRecord(contentId = "100", type = ProgressType.MOVIE, positionMs = 1_000)
        val asEpisode = Fixtures.progressRecord(contentId = "100", type = ProgressType.EPISODE, positionMs = 2_000)
        repo.upsertAll(listOf(asMovie, asEpisode))
        assertEquals(asMovie, repo.get(asMovie.key))
        assertEquals(asEpisode, repo.get(asEpisode.key))
        assertEquals(2, repo.observe(sourceA).first().size)
    }

    // ---------------------------------------------------------------- Isolation des sources

    @Test
    fun `same content id in two sources never mixes`() = runBlocking<Unit> {
        val inA = movie("100", source = sourceA, position = 1_000)
        val inB = movie("100", source = sourceB, position = 2_000)
        repo.upsertAll(listOf(inA, inB))

        assertEquals(inA, repo.get(inA.key))
        assertEquals(inB, repo.get(inB.key))
        assertEquals(mapOf(inA.key to inA), repo.observe(sourceA).first())
        assertEquals(mapOf(inB.key to inB), repo.observe(sourceB).first())
    }

    @Test
    fun `updating one source leaves the other untouched`() = runBlocking<Unit> {
        val inA = movie("100", source = sourceA, position = 1_000)
        val inB = movie("100", source = sourceB, position = 2_000)
        repo.upsertAll(listOf(inA, inB))

        repo.upsert(inA.copy(positionMs = 9_000))

        assertEquals(9_000L, repo.get(inA.key)!!.positionMs)
        assertEquals(inB, repo.get(inB.key))
    }

    @Test
    fun `get with the right content id but the wrong source returns null`() = runBlocking<Unit> {
        repo.upsert(movie("100", source = sourceA))
        assertNull(repo.get(ProgressKey(sourceB, ProgressType.MOVIE, "100")))
    }

    // ---------------------------------------------------------------- observe

    @Test
    fun `observe emits the complete map of the source`() = runBlocking<Unit> {
        val m1 = movie("m1")
        val m2 = movie("m2", position = 70_000)
        val e1 = Fixtures.episodeRecord("ep-1")
        repo.upsert(m1)
        assertEquals(mapOf(m1.key to m1), repo.observe(sourceA).first())
        repo.upsertAll(listOf(m2, e1))
        assertEquals(mapOf(m1.key to m1, m2.key to m2, e1.key to e1), repo.observe(sourceA).first())
    }

    @Test
    fun `observe is reactive and keeps emitting complete maps`() = runBlocking<Unit> {
        val emissions = CopyOnWriteArrayList<Map<ProgressKey, ProgressRecord>>()
        val collector = launch(Dispatchers.IO) { repo.observe(sourceA).collect { emissions += it } }
        awaitCondition("émission initiale") { emissions.isNotEmpty() }

        val m1 = movie("m1")
        val m2 = movie("m2")
        repo.upsert(m1)
        repo.upsert(m2)
        awaitCondition("dernière émission complète") { emissions.lastOrNull()?.size == 2 }
        collector.cancelAndJoin()

        assertEquals(emptyMap<ProgressKey, ProgressRecord>(), emissions.first())
        assertEquals(mapOf(m1.key to m1, m2.key to m2), emissions.last())
    }

    @Test
    fun `observe does not emit again when only another source changes`() = runBlocking<Unit> {
        // États successifs réels du DataStore, rejoués dans un flux déterministe (pas de fusion d'émissions).
        val s0 = fixture.store.data.first()
        val a1 = movie("a1", source = sourceA)
        repo.upsert(a1)
        val s1 = fixture.store.data.first()
        repo.upsert(movie("b1", source = sourceB))
        val s2 = fixture.store.data.first()
        val a2 = movie("a2", source = sourceA)
        repo.upsert(a2)
        val s3 = fixture.store.data.first()

        val replay = DataStoreProgressRepository(ReplayStore(listOf(s0, s1, s2, s3)), json)
        val emissions = replay.observe(sourceA).toList()

        assertEquals(
            listOf(
                emptyMap<ProgressKey, ProgressRecord>(),
                mapOf(a1.key to a1),
                mapOf(a1.key to a1, a2.key to a2),
            ),
            emissions,
        )
    }

    // ---------------------------------------------------------------- remove / clear / clearAll

    @Test
    fun `remove deletes only the requested record`() = runBlocking<Unit> {
        val m1 = movie("m1")
        val m2 = movie("m2")
        repo.upsertAll(listOf(m1, m2))
        repo.remove(m1.key)
        assertNull(repo.get(m1.key))
        assertEquals(m2, repo.get(m2.key))
    }

    @Test
    fun `remove of an unknown key is harmless`() = runBlocking<Unit> {
        val m1 = movie("m1")
        repo.upsert(m1)
        repo.remove(ProgressKey(sourceA, ProgressType.MOVIE, "unknown"))
        repo.remove(ProgressKey("unknown-source", ProgressType.MOVIE, "m1"))
        assertEquals(m1, repo.get(m1.key))
    }

    @Test
    fun `remove only targets the matching type`() = runBlocking<Unit> {
        val asMovie = Fixtures.progressRecord(contentId = "100", type = ProgressType.MOVIE)
        val asEpisode = Fixtures.progressRecord(contentId = "100", type = ProgressType.EPISODE)
        repo.upsertAll(listOf(asMovie, asEpisode))
        repo.remove(asMovie.key)
        assertNull(repo.get(asMovie.key))
        assertEquals(asEpisode, repo.get(asEpisode.key))
    }

    @Test
    fun `clear only erases the requested source`() = runBlocking<Unit> {
        val inA = movie("100", source = sourceA)
        val inB = movie("100", source = sourceB)
        repo.upsertAll(listOf(inA, inB))

        repo.clear(sourceA)

        assertEquals(emptyMap<ProgressKey, ProgressRecord>(), repo.observe(sourceA).first())
        assertEquals(mapOf(inB.key to inB), repo.observe(sourceB).first())
    }

    @Test
    fun `clearAll erases every source`() = runBlocking<Unit> {
        repo.upsertAll(listOf(movie("m1", source = sourceA), movie("m1", source = sourceB)))
        repo.clearAll()
        assertEquals(emptyMap<ProgressKey, ProgressRecord>(), repo.observe(sourceA).first())
        assertEquals(emptyMap<ProgressKey, ProgressRecord>(), repo.observe(sourceB).first())
    }

    // ---------------------------------------------------------------- Élagage

    @Test
    fun `default record limit per source is 5000`() {
        assertEquals(5_000, DataStoreProgressRepository.MAX_RECORDS_PER_SOURCE)
    }

    @Test
    fun `a batch beyond the limit keeps the most recent records of that source only`() = runBlocking<Unit> {
        val small = DataStoreProgressRepository(fixture.store, json, maxRecordsPerSource = 3)
        small.upsertAll((1..5).map { movie("m$it", updatedAt = it.toLong()) })
        small.upsertAll(listOf(movie("b1", source = sourceB), movie("b2", source = sourceB)))

        assertEquals(setOf("m3", "m4", "m5"), contentIds(sourceA, small))
        assertEquals("la limite est par source", setOf("b1", "b2"), contentIds(sourceB, small))
    }

    @Test
    fun `pruning is applied on every write when records arrive one by one`() = runBlocking<Unit> {
        val small = DataStoreProgressRepository(fixture.store, json, maxRecordsPerSource = 3)
        (1..5).forEach { small.upsert(movie("m$it", updatedAt = it.toLong())) }
        assertEquals(setOf("m3", "m4", "m5"), contentIds(repository = small))
    }

    @Test
    fun `pruning follows updatedAt, not insertion order`() = runBlocking<Unit> {
        val small = DataStoreProgressRepository(fixture.store, json, maxRecordsPerSource = 3)
        small.upsertAll(listOf(movie("m1", updatedAt = 1), movie("m2", updatedAt = 2), movie("m3", updatedAt = 3)))
        small.upsert(movie("m1", updatedAt = 10)) // m1 redevient récent
        small.upsert(movie("m4", updatedAt = 4))

        assertEquals(setOf("m1", "m3", "m4"), contentIds(repository = small))
    }

    @Test
    fun `the default limit of 5000 prunes the oldest records`() = runBlocking<Unit> {
        repo.upsertAll((1..5_010).map { movie("m$it", position = 40_000, updatedAt = it.toLong()) })

        val ids = contentIds()
        assertEquals(5_000, ids.size)
        assertTrue("les plus récents sont gardés", "m5010" in ids && "m11" in ids)
        assertTrue("les 10 plus anciens sont élagués", (1..10).none { "m$it" in ids })
    }

    // ---------------------------------------------------------------- Persistance

    @Test
    fun `progress survives closing the store and reopening the same file`() = runBlocking<Unit> {
        val m1 = movie("m1", position = 61_000, updatedAt = 5)
        val e1 = Fixtures.episodeRecord("ep-1", season = 2, episode = 3, positionMs = 900_000, updatedAt = 6)
        val b1 = movie("m1", source = sourceB, position = 7_000, updatedAt = 7)
        repo.upsertAll(listOf(m1, e1, b1))
        assertTrue("les données sont bien écrites sur disque", fixture.file.isFile && fixture.file.length() > 0)

        val reopened = DataStoreProgressRepository(fixture.reopen(), json)

        assertEquals(m1, reopened.get(m1.key))
        assertEquals(e1, reopened.get(e1.key))
        assertEquals(b1, reopened.get(b1.key))
        assertEquals(mapOf(m1.key to m1, e1.key to e1), reopened.observe(sourceA).first())
    }

    @Test
    fun `removals and clears also survive a reopen`() = runBlocking<Unit> {
        repo.upsertAll(listOf(movie("m1"), movie("m2"), movie("b1", source = sourceB)))
        repo.remove(movie("m1").key)
        repo.clear(sourceB)

        val reopened = DataStoreProgressRepository(fixture.reopen(), json)

        assertEquals(setOf("m2"), contentIds(sourceA, reopened))
        assertEquals(emptySet<String>(), contentIds(sourceB, reopened))
    }

    // ---------------------------------------------------------------- JSON corrompu

    /** Remplace le contenu brut de l'unique préférence de progression (clé découverte, jamais devinée). */
    private suspend fun corruptOnlyPreference(raw: String) {
        val keys = fixture.store.data.first().asMap().keys
        assertEquals("une seule clé de progression attendue avant corruption", 1, keys.size)
        val name = keys.single().name
        fixture.store.edit { it[stringPreferencesKey(name)] = raw }
        assertEquals("la corruption remplace la même clé", 1, fixture.store.data.first().asMap().size)
    }

    @Test
    fun `corrupted JSON reads as an empty map without exception`() = runBlocking<Unit> {
        val m1 = movie("m1")
        repo.upsert(m1)
        assertEquals(m1, repo.get(m1.key)) // contrôle positif avant corruption

        corruptOnlyPreference("{ this is not json")

        assertNull(repo.get(m1.key))
        assertEquals(emptyMap<ProgressKey, ProgressRecord>(), repo.observe(sourceA).first())
    }

    @Test
    fun `malformed payloads of every shape read as an empty map`() = runBlocking<Unit> {
        repo.upsert(movie("m1"))
        val name = fixture.store.data.first().asMap().keys.single().name
        val payloads = listOf(
            "", "   ", "null", "[]", "42", "\"text\"", "{", "{\"MOVIE:m1\": 5}",
            "{\"MOVIE:m1\": {\"sourceId\": 1}}", "{\"MOVIE:m1\": {\"type\": \"UNKNOWN\", \"contentId\": \"m1\"}}",
        )
        for (payload in payloads) {
            fixture.store.edit { it[stringPreferencesKey(name)] = payload }
            assertEquals("payload=<$payload>", emptyMap<ProgressKey, ProgressRecord>(), repo.observe(sourceA).first())
            assertNull("payload=<$payload>", repo.get(movie("m1").key))
        }
    }

    @Test
    fun `writing after corruption starts again from a healthy state`() = runBlocking<Unit> {
        repo.upsert(movie("m1"))
        corruptOnlyPreference("{ broken")

        val m2 = movie("m2")
        repo.upsert(m2)

        assertEquals(mapOf(m2.key to m2), repo.observe(sourceA).first())
    }

    @Test
    fun `corruption of one source does not affect another source`() = runBlocking<Unit> {
        val inA = movie("m1", source = sourceA)
        val inB = movie("m1", source = sourceB)
        repo.upsertAll(listOf(inA, inB))
        assertEquals(2, fixture.store.data.first().asMap().size)

        // On corrompt uniquement la clé de la source A (celle qui contient « source-a »).
        val keyOfA = fixture.store.data.first().asMap().keys.single { it.name.endsWith(sourceA) }.name
        fixture.store.edit { it[stringPreferencesKey(keyOfA)] = "garbage" }

        assertEquals(emptyMap<ProgressKey, ProgressRecord>(), repo.observe(sourceA).first())
        assertEquals(mapOf(inB.key to inB), repo.observe(sourceB).first())
    }

    @Test
    fun `unknown JSON fields written by a newer version are tolerated`() = runBlocking<Unit> {
        repo.upsert(movie("m1", position = 61_000))
        val name = fixture.store.data.first().asMap().keys.single().name
        val raw = "{\"MOVIE:m1\":{\"sourceId\":\"$sourceA\",\"type\":\"MOVIE\",\"contentId\":\"m1\"," +
            "\"positionMs\":61000,\"durationMs\":6000000,\"updatedAt\":1000,\"futureField\":{\"x\":1}}}"
        fixture.store.edit { it[stringPreferencesKey(name)] = raw }

        assertEquals(61_000L, repo.get(movie("m1").key)!!.positionMs)
    }

    /** DataStore de lecture seule qui rejoue des états de préférences déjà capturés. */
    // --- Ticket #172 : fusion des reprises reçues du compte Tayef (même règle que le serveur) ---

    @Test
    fun `a received record replaces the box only when strictly newer, keeping known metadata`() = runBlocking<Unit> {
        repo.upsert(movie("m1", position = 10_000, updatedAt = 2_000).copy(title = "Titre local", image = "img-local"))
        repo.upsert(movie("m2", position = 20_000, updatedAt = 2_000))
        repo.upsert(movie("m3", position = 30_000, updatedAt = 2_000))

        val merged = repo.upsertNewer(
            listOf(
                movie("m1", position = 99_000, updatedAt = 3_000), // plus récent, sans titre ni affiche
                movie("m2", position = 99_000, updatedAt = 1_000), // plus ancien : ignoré
                movie("m3", position = 99_000, updatedAt = 2_000), // même heure : la box garde le sien
                movie("m4", position = 40_000, updatedAt = 500), // inconnu de la box : ajouté
            ),
        )

        val stored = repo.observe(sourceA).first().values.associateBy { it.contentId }
        assertEquals(99_000L, stored.getValue("m1").positionMs)
        assertEquals("Titre local", stored.getValue("m1").title)
        assertEquals("img-local", stored.getValue("m1").image)
        assertEquals(20_000L, stored.getValue("m2").positionMs)
        assertEquals(30_000L, stored.getValue("m3").positionMs)
        assertEquals(40_000L, stored.getValue("m4").positionMs)
        assertEquals("l'état après fusion de chaque clé reçue", stored.values.associateBy { it.key }, merged)
    }

    private class ReplayStore(private val states: List<Preferences>) : DataStore<Preferences> {
        override val data: Flow<Preferences> = states.asFlow()

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            throw UnsupportedOperationException("lecture seule")
    }
}
