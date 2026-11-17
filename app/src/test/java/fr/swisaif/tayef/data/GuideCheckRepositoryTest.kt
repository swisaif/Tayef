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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Ticket #88 : test du guide sur un échantillon réparti dans tout le Direct (catégories masquées exclues), une requête
 * par chaîne, identifiants de guide comptés dans l'index local. Serveur et données fictifs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GuideCheckRepositoryTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private fun b64(text: String) = Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)

    /** 16/11/2026 07:15 UTC : le « Journal » (07:00–07:30 UTC, écrit 08:00 par un serveur en UTC+1) est en cours. */
    private val clock = FakeClock(1_794_813_300_000L)

    private val guide = """{"epg_listings":[
        {"title":"${b64("Journal")}","start":"2026-11-16 08:00:00","start_timestamp":"1794812400","stop_timestamp":"1794814200"},
        {"title":"${b64("Météo")}","start":"2026-11-16 08:30:00","start_timestamp":"1794814200","stop_timestamp":"1794816000"}
    ]}"""

    private fun channel(id: Int, category: String, guideId: Boolean) =
        """{"num":$id,"name":"Chaîne $id","stream_id":$id,"category_id":"$category"${if (guideId) ",\"epg_channel_id\":\"chaine$id.fictive\"" else ""}}"""

    private val server = FakeXtreamServer(
        XtreamFixtures.contentA() + mapOf(
            XtreamFixtures.LIVE_CATEGORIES to XtreamFixtures.array("""{"category_id":"1","category_name":"Une"}""", """{"category_id":"2","category_name":"Deux"}"""),
            XtreamFixtures.LIVE_STREAMS to XtreamFixtures.array(*(1..40).map { channel(it, if (it <= 30) "1" else "2", guideId = it % 2 == 0) }.toTypedArray()),
            "get_simple_data_table" to guide,
        ),
    )

    private suspend fun repository() = XtreamRepository(XtreamApi(server.client, json), json, InMemoryCatalogStore(), clock).also {
        it.restore(Fixtures.credentials())
        it.refresh(ContentType.LIVE)
        server.clearRequests()
    }

    @Test
    fun `a spread sample is read once per channel and summarised`() = runBlocking<Unit> {
        val progress = mutableListOf<Pair<Int, Int>>()
        val check = repository().guideCheck(sampleSize = 8) { done, total -> progress += done to total }

        assertEquals(40, check.channels)
        assertEquals(20, check.withGuideId)
        assertEquals(8, check.report.sampled)
        assertEquals((1..8).map { it to 8 }, progress)
        assertEquals("une requête par chaîne, rien d'autre", List(8) { "get_simple_data_table" }, server.requests)
        val ids = server.urls.map { Regex("stream_id=(\\d+)").find(it)!!.groupValues[1].toInt() }
        assertEquals("réparties dans toute la liste", listOf(3, 8, 13, 18, 23, 28, 33, 38), ids)

        val r = check.report
        assertEquals(8, r.withGuide)
        assertEquals(8, r.withCurrent)
        assertEquals("Journal", r.example!!.second.title)
        assertEquals("heure écrite par le serveur : UTC+1", 60, r.serverOffsetMinutes)
        assertTrue(r.bytes!! > 0)
    }

    @Test
    fun `hidden categories are not sampled and a failing channel is counted, not invented`() = runBlocking<Unit> {
        val repo = repository()
        repo.setHiddenCategories(mapOf(ContentType.LIVE to setOf("2")))
        server.failure = java.io.IOException("coupure fictive")
        val check = repo.guideCheck(sampleSize = 5)

        assertEquals(30, check.channels)
        assertEquals(5, check.report.sampled)
        assertEquals(5, check.report.failed)
        assertEquals(0, check.report.withGuide)
        assertTrue(server.urls.none { Regex("stream_id=(3[1-9]|40)\\b").containsMatchIn(it) })
    }
}
