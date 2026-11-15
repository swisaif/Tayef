package fr.swisaif.tayef.data

import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Fiches détaillées (ticket #89) : bande-annonce, badges, réalisation et durée d'épisode lus dans la réponse fictive. */
class DetailExtrasParsingTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val server = FakeXtreamServer(emptyMap())

    private fun repository() = XtreamRepository(XtreamApi(server.client, json), json, InMemoryCatalogStore(), FakeClock()).also {
        it.restore(Fixtures.credentials())
    }

    @Test
    fun `a movie detail gives the trailer and the technical badges`() = runBlocking<Unit> {
        server.setContent(
            mapOf(
                "get_vod_info" to """{"info":{"name":"Film fictif","youtube_trailer":"abcDEF12_-x",
                    "video":{"codec_name":"hevc","width":3840,"height":2160,"color_transfer":"smpte2084"},
                    "audio":{"codec_name":"eac3","channels":6}},
                    "movie_data":{"stream_id":"1","name":"Film fictif","container_extension":"mkv"}}""",
            ),
        )

        val detail = repository().movieDetail("1")

        assertEquals("abcDEF12_-x", detail.trailer)
        assertEquals(listOf("4K", "HDR", "5.1"), detail.badges)
    }

    @Test
    fun `missing or empty fields give nothing`() = runBlocking<Unit> {
        server.setContent(
            mapOf(
                "get_vod_info" to """{"info":{"name":"Film fictif","youtube_trailer":"","video":[],"audio":[]},
                    "movie_data":{"stream_id":"2","name":"Film fictif"}}""",
            ),
        )

        val detail = repository().movieDetail("2")

        assertNull(detail.trailer)
        assertEquals(emptyList<String>(), detail.badges)
    }

    @Test
    fun `a series detail gives the trailer, the director and the episode run time`() = runBlocking<Unit> {
        server.setContent(
            mapOf(
                "get_series_info" to """{"info":{"name":"Série fictive","youtube_trailer":"https://youtu.be/abcDEF12_-x",
                    "director":"Réalisation fictive","episode_run_time":"42"},"episodes":{}}""",
            ),
        )

        val detail = repository().seriesDetail("3")

        assertEquals("abcDEF12_-x", detail.trailer)
        assertEquals("Réalisation fictive", detail.director)
        assertEquals(42, detail.episodeMinutes)
    }
}
