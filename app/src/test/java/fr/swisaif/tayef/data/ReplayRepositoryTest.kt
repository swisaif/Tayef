package fr.swisaif.tayef.data

import android.util.Base64
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.XtreamFixtures
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Ticket #87, étape 2 : durée d'archive lue dans l'index local, guide `get_simple_data_table` (heure de début du serveur,
 * drapeau d'archive), élément de lecture sans progression ni favori. Serveur et données fictifs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReplayRepositoryTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private fun b64(text: String) = Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)

    private val guide = """{"epg_listings":[
        {"title":"${b64("Journal")}","description":"${b64("Résumé fictif")}","start":"2026-11-16 08:00:00","start_timestamp":"1794812400","stop_timestamp":"1794814200","has_archive":1},
        {"title":"${b64("Sans archive")}","start":"2026-11-16 09:00:00","start_timestamp":"1794816000","stop_timestamp":"1794819600","has_archive":"0"},
        {"title":"${b64("Sans drapeau")}","start_timestamp":"1794819600","stop_timestamp":"1794823200"},
        "pas un objet"
    ]}"""

    private val server = FakeXtreamServer(
        XtreamFixtures.contentA() + mapOf(
            XtreamFixtures.LIVE_STREAMS to XtreamFixtures.array(
                """{"stream_id":"42","name":"Chaîne fictive","tv_archive":1,"tv_archive_duration":"3"}""",
                """{"stream_id":"43","name":"Sans archive"}""",
            ),
            "get_simple_data_table" to guide,
        ),
    )

    private fun repository() = XtreamRepository(XtreamApi(server.client, json), json, InMemoryCatalogStore(), FakeClock()).also {
        it.restore(Fixtures.credentials())
    }

    @Test
    fun `archive days come from the local index`() = runBlocking<Unit> {
        val repo = repository()
        repo.refresh(ContentType.LIVE)
        assertEquals(3, repo.replayDays("42"))
        assertNull(repo.replayDays("43"))
        assertNull(repo.replayDays("absente"))
    }

    @Test
    fun `the guide keeps the server start text and the archive flag`() = runBlocking<Unit> {
        val programmes = repository().archiveGuide("42")
        assertEquals(listOf("Journal", "Sans archive", "Sans drapeau"), programmes.map { it.title })
        assertEquals("2026-11-16 08:00:00", programmes[0].serverStart)
        assertEquals(1_794_812_400_000L, programmes[0].startMs)
        assertEquals(listOf(true, false, null), programmes.map { it.hasArchive })
        assertEquals("Résumé fictif", programmes[0].description)
        assertTrue(server.urls.last().contains("stream_id=42"))
    }

    @Test
    fun `a replay is played like a film, without progress, favourite nor channel`() = runBlocking<Unit> {
        val repo = repository()
        val programme = repo.archiveGuide("42").first()
        val item = repo.replayItem("42", "Chaîne fictive", programme)!!
        assertTrue(item.url.endsWith("/timeshift/${Fixtures.credentials().username}/${Fixtures.credentials().password}/30/2026-11-16:08-00/42.ts"))
        assertTrue(item.fallbackUrl!!.contains("/streaming/timeshift.php?"))
        assertEquals("Journal", item.title)
        assertEquals("Chaîne fictive", item.subtitle)
        assertNull(item.progress)
        assertNull(item.favorite)
        assertNull(item.liveStreamId)
        assertEquals(ReplaySource("42", programme), item.replay)
        assertEquals(30 * 60_000L, item.replay!!.lengthMs)
    }

    @Test
    fun `addresses at a later minute of the programme ask for the remaining minutes, both forms`() = runBlocking<Unit> {
        val repo = repository()
        val programme = repo.archiveGuide("42").first()
        val (path, query) = repo.replayUrls("42", programme, 12)!!
        val c = Fixtures.credentials()
        assertTrue(path, path.endsWith("/timeshift/${c.username}/${c.password}/18/2026-11-16:08-12/42.ts"))
        assertTrue(query, query.contains("stream=42&start=2026-11-16:08-12&duration=18"))
        assertEquals(repo.replayItem("42", "Chaîne fictive", programme)!!.url, repo.replayUrls("42", programme, 0)!!.first)

        assertNull("sans compte, aucune adresse", repository().also { it.logout() }.replayUrls("42", programme, 12))
    }
}
