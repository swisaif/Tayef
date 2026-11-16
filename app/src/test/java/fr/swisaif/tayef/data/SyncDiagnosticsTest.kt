package fr.swisaif.tayef.data

import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.XtreamFixtures
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Diagnostic de synchronisation (ticket #123) : chaque étape mesurée, octets et éléments comptés, essais numérotés, seul
 * le type d'une erreur retenu ; jamais d'adresse ni d'identifiant. Serveur et données fictifs.
 */
class SyncDiagnosticsTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val clock = FakeClock()
    private val server = FakeXtreamServer()
    private val diagnostics = SyncDiagnostics(clock)

    private fun repository(): XtreamRepository =
        XtreamRepository(XtreamApi(server.client, json), json, InMemoryCatalogStore(), clock, diagnostics = diagnostics).also {
            it.restore(Fixtures.credentials())
        }

    @Test
    fun `a successful sync records every step, the bytes and the items`() = runBlocking<Unit> {
        repository().refresh(ContentType.MOVIE)

        val d = diagnostics.sections.value.getValue(ContentType.MOVIE)
        assertFalse(d.running)
        assertNull(d.error)
        assertEquals(1, d.attempt)
        assertNotNull(d.categoriesMs)
        assertNotNull("attente du serveur mesurée", d.waitMs)
        assertNotNull("téléchargement mesuré", d.downloadMs)
        assertNotNull(d.commitMs)
        assertEquals(XtreamFixtures.contentA().getValue(XtreamFixtures.VOD_STREAMS).toByteArray().size.toLong(), d.bytes)
        assertTrue(d.items > 0)
        assertTrue("première synchro : les écrans sont prévenus", d.screenUpdates > 0)
        assertNull("section non synchronisée : rien", diagnostics.sections.value[ContentType.LIVE])
    }

    @Test
    fun `failures keep only the error type, number the attempts, and a success starts again at one`() = runBlocking<Unit> {
        val repo = repository()
        server.failure = IOException("réseau coupé https://example.invalid fixture_user fixture_password_not_real")

        repeat(2) { runCatching { repo.refresh(ContentType.LIVE) } }
        val failed = diagnostics.sections.value.getValue(ContentType.LIVE)
        assertEquals(2, failed.attempt)
        assertEquals("IOException", failed.error)
        assertFalse("jamais de message ni d'identifiant", failed.toString().contains("fixture") || failed.toString().contains("example.invalid"))

        server.failure = null
        repo.refresh(ContentType.LIVE)
        val ok = diagnostics.sections.value.getValue(ContentType.LIVE)
        assertEquals(3, ok.attempt)
        assertNull(ok.error)

        clock.advance(1_000L)
        repo.refresh(ContentType.LIVE)
        assertEquals("après une réussite, on repart à 1", 1, diagnostics.sections.value.getValue(ContentType.LIVE).attempt)
    }

    @Test
    fun `the row counts and phase times of the store follow every batch and the commit`() = runBlocking<Unit> {
        val inner = InMemoryCatalogStore()
        val counting = object : CatalogStore by inner {
            override suspend fun beginSync(sourceId: String, type: ContentType): SectionWriter {
                val writer = inner.beginSync(sourceId, type)
                var committed = false
                return object : SectionWriter by writer {
                    override val counts: WriteCounts
                        get() = WriteCounts(inserted = writer.itemCount, removed = if (committed) 2 else 0)

                    override val phases: WritePhases
                        get() = WritePhases(storeMs = writer.itemCount.toLong(), removeMs = if (committed) 4L else 0L)

                    override suspend fun commit(fetchedAtMs: Long) {
                        writer.commit(fetchedAtMs)
                        committed = true
                    }
                }
            }
        }
        val repo = XtreamRepository(XtreamApi(server.client, json), json, counting, clock, diagnostics = diagnostics).also {
            it.restore(Fixtures.credentials())
        }

        repo.refresh(ContentType.MOVIE)

        val d = diagnostics.sections.value.getValue(ContentType.MOVIE)
        assertEquals(WriteCounts(inserted = d.items, removed = 2), d.rows)
        assertEquals("temps par étape transmis à la validation", WritePhases(storeMs = d.items.toLong(), removeMs = 4L), d.phases)
    }

    @Test
    fun `a store that does not count keeps the row counts empty`() = runBlocking<Unit> {
        repository().refresh(ContentType.MOVIE)

        assertNull(diagnostics.sections.value.getValue(ContentType.MOVIE).rows)
        assertNull(diagnostics.sections.value.getValue(ContentType.MOVIE).phases)
    }

    @Test
    fun `a batch without counts keeps the previous ones`() {
        val recorder = diagnostics.begin(ContentType.LIVE)
        recorder.wrote(5L, 3, WriteCounts(inserted = 3))
        recorder.wrote(5L, 4)

        val d = diagnostics.sections.value.getValue(ContentType.LIVE)
        assertEquals(WriteCounts(inserted = 3), d.rows)
        assertEquals(10L, d.writeMs)
    }

    @Test
    fun `channels announcing a catch up are counted with the longest duration, other sections are not`() = runBlocking<Unit> {
        val live = XtreamFixtures.array(
            """{"stream_id":"1","name":"Archive 7 j","tv_archive":1,"tv_archive_duration":"7"}""",
            """{"stream_id":"2","name":"Archive 3 j","tv_archive":"1","tv_archive_duration":3}""",
            """{"stream_id":"3","name":"Sans archive","tv_archive":0,"tv_archive_duration":"7"}""",
            """{"stream_id":"4","name":"Rien"}""",
        )
        val server = FakeXtreamServer(XtreamFixtures.contentA() + (XtreamFixtures.LIVE_STREAMS to live))
        val repo = XtreamRepository(XtreamApi(server.client, json), json, InMemoryCatalogStore(), clock, diagnostics = diagnostics).also {
            it.restore(Fixtures.credentials())
        }

        repo.refresh(ContentType.LIVE)
        repo.refresh(ContentType.MOVIE)

        val d = diagnostics.sections.value.getValue(ContentType.LIVE)
        assertEquals(2, d.archiveChannels)
        assertEquals(7, d.archiveMaxDays)
        assertNull(diagnostics.sections.value.getValue(ContentType.MOVIE).archiveChannels)
        val channels = repo.catalogPage(ContentType.LIVE, null, ItemOrder.SOURCE, limit = 10)
        assertEquals("conservé avec la chaîne", listOf(7, 3, null, null), channels.sortedBy { it.id }.map { it.archiveDays })
    }

    @Test
    fun `the compaction time is kept`() {
        assertNull(diagnostics.lastCompactMs.value)
        diagnostics.recordCompact(1_234L)
        assertEquals(1_234L, diagnostics.lastCompactMs.value)
    }
}
