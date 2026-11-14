package fr.swisaif.tayef.ui.navigation

import fr.swisaif.tayef.data.XtreamApi
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.watchnext.ResumeOutcome
import fr.swisaif.tayef.domain.watchnext.WatchNextRef
import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * File de lecture d'une reprise demandée par l'accueil système : un film se lance sans aucun accès réseau ; un épisode
 * rejoint la liste de sa série (épisode suivant enchaîné) ou, hors connexion, se lance seul depuis la progression
 * locale ; un épisode disparu est « indisponible ». Les adresses de flux sont composées dans Tayef (jamais dans le lien).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResumeNavigationTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val server = FakeXtreamServer()
    private val source = Fixtures.SOURCE_A

    private fun repository() = XtreamRepository(XtreamApi(server.client, json), json, InMemoryCatalogStore(), FakeClock())
        .also { it.restore(Fixtures.credentials()) }

    private val seriesInfo = """
        {"info":{"name":"Série fictive","cover":"couverture.png"},
         "episodes":{"1":[
            {"id":"e1","episode_num":"1","title":"Ép 1","container_extension":"mkv","season":1},
            {"id":"e2","episode_num":"2","title":"Ép 2","container_extension":"mkv","season":1},
            {"id":"e3","episode_num":"3","title":"Ép 3","container_extension":"mp4","season":1}]}}
    """.trimIndent()

    private fun play(ref: WatchNextRef, record: fr.swisaif.tayef.domain.progress.ProgressRecord? = null, title: String = "Titre fictif", start: Long = 0L) =
        ResumeOutcome.Play(ref, title, record, start)

    @Test
    fun `a movie is queued from the local progress without any network access`() = runBlocking<Unit> {
        val record = Fixtures.progressRecord("201", positionMs = 1_800_000, title = "Film fictif", image = "affiche.png", extension = "mkv")
        val queue = buildResumeQueue(repository(), play(WatchNextRef(source, ProgressType.MOVIE, "201"), record, "Film fictif", 1_800_000))!!

        assertEquals(0, queue.index)
        val item = queue.items.single()
        assertEquals("Film fictif", item.title)
        assertEquals("201", item.progress?.contentId)
        assertEquals(ProgressType.MOVIE, item.progress?.type)
        assertTrue("composée dans Tayef, avec l'extension connue", item.url.endsWith("/201.mkv"))
        assertTrue("aucune requête réseau", server.requests.isEmpty())
    }

    @Test
    fun `an episode joins its series playlist at the right index, the next episode is identified`() = runBlocking<Unit> {
        server.setContent(mapOf("get_series_info" to seriesInfo))
        val ref = WatchNextRef(source, ProgressType.EPISODE, "e2", "301", 1, 2)

        val queue = buildResumeQueue(repository(), play(ref, title = "Série fictive"))!!

        assertEquals(3, queue.items.size)
        assertEquals(1, queue.index)
        val current = queue.items[queue.index]
        assertEquals("e2", current.progress?.contentId)
        assertEquals("301", current.progress?.seriesId)
        assertEquals(1, current.progress?.season)
        assertEquals(2, current.progress?.episode)
        assertEquals(EpisodeRef("e3", 1, 3), current.progress?.next)
        assertNull("dernier épisode : pas de suivant", queue.items.last().progress?.next)
        assertEquals("Série fictive", current.progress?.title)
    }

    @Test
    fun `offline, the episode starts alone from the local progress and keeps its next episode`() = runBlocking<Unit> {
        server.failure = IOException("réseau coupé")
        val ref = WatchNextRef(source, ProgressType.EPISODE, "e2", "301", 1, 2)
        val record = Fixtures.episodeRecord(
            "e2", season = 1, episode = 2, positionMs = 750_000, title = "Série fictive", image = "couverture.png",
            next = EpisodeRef("e3", 1, 3),
        ).copy(extension = "mkv")

        val queue = buildResumeQueue(repository(), play(ref, record, "Série fictive", 750_000))!!

        assertEquals(0, queue.index)
        val item = queue.items.single()
        assertEquals("e2", item.progress?.contentId)
        assertEquals("301", item.progress?.seriesId)
        assertEquals(EpisodeRef("e3", 1, 3), item.progress?.next)
        assertTrue(item.url.endsWith("/e2.mkv"))
    }

    @Test
    fun `an episode that no longer exists in its series is unavailable`() = runBlocking<Unit> {
        server.setContent(mapOf("get_series_info" to seriesInfo))
        val ref = WatchNextRef(source, ProgressType.EPISODE, "e99", "301", 1, 9)

        assertNull(buildResumeQueue(repository(), play(ref)))
    }

    @Test
    fun `an episode reference without a series is unavailable`() = runBlocking<Unit> {
        assertNull(buildResumeQueue(repository(), play(WatchNextRef(source, ProgressType.EPISODE, "e1", null))))
        assertNotNull(buildResumeQueue(repository(), play(WatchNextRef(source, ProgressType.MOVIE, "201"))))
    }
}

