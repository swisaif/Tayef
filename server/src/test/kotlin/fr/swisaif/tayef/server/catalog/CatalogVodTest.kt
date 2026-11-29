package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.subscription.SaveResult
import io.ktor.http.ContentType
import io.ktor.server.response.respondTextWriter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Ticket #165 : copie des Films et des Séries, par le même mécanisme que le Direct (#164) — flux, lots, remplacement atomique
 * par section — contre un vrai faux serveur Xtream et PostgreSQL réel.
 */
class CatalogVodTest {

    private val fake = FakeXtream()
    private val provider = Provider(fake)

    @After
    fun stop() = fake.close()

    @Test
    fun `twenty thousand films and three thousand series are copied exactly`() {
        val env = CatalogTestEnv(fake)
        val id = env.activeAccount("ami@example.invalid")
        provider.categories()
        provider.live(liveJson(1, 100))
        provider.movies(moviesJson(1, 20_000))
        provider.series(seriesJson(1, 3_000))
        assertTrue(env.subscribe(id) is SaveResult.Saved)

        val source = env.sourceId(id)!!
        assertEquals(20_000, env.count("vod_stream", source))
        assertEquals(3_000, env.count("series", source))
        assertEquals(5, env.count("vod_category", source))
        assertEquals(5, env.count("series_category", source))
        val status = env.status(id)
        assertEquals("ok", status.state)
        assertEquals(listOf(100, 20_000, 3_000), listOf(status.liveCount, status.movieCount, status.seriesCount))
        assertEquals(env.clock.now, status.lastSyncAtMs)
        // Ordre du fournisseur.
        assertEquals("20000", env.rows("SELECT stream_id FROM vod_stream ORDER BY position DESC LIMIT 1").single().single())
        assertEquals("Film 1", env.rows("SELECT name FROM vod_stream ORDER BY position LIMIT 1").single().single())
    }

    @Test
    fun `a field the source does not give is null, never a default that was not given`() {
        val env = CatalogTestEnv(fake)
        val id = env.activeAccount("ami@example.invalid")
        provider.categories(1)
        provider.movies(
            """[
              {"stream_id":1,"name":"Complet","stream_icon":"http://example.invalid/1.jpg","rating":"8/10","container_extension":"mp4","category_id":"0","added":"1700000000"},
              {"stream_id":2,"name":"Presque rien"},
              {"stream_id":3,"name":"Mal noté","rating":"abc","added":"0","container_extension":"  "},
              {"stream_id":4,"name":"Échelle inconnue","rating":"85","added":"demain"}
            ]""",
        )
        provider.series(
            """[
              {"series_id":1,"name":"Avec added","rating":"7,5","added":"1700000000","last_modified":"1600000000"},
              {"series_id":2,"name":"Avec last_modified","last_modified":"1600000000"},
              {"series_id":3,"name":"Rien"}
            ]""",
        )
        env.subscribe(id)

        fun movie(streamId: String) = env.rows("SELECT icon, rating, rating_score, extension, category_id, added_at FROM vod_stream WHERE stream_id = ?", streamId).single()
        assertEquals("8/10", movie("1")[1])
        assertEquals(8.0, movie("1")[2])
        assertEquals("mp4", movie("1")[3])
        assertEquals(listOf(null, null, null, null, null, null), movie("2"))
        assertEquals("note illisible : texte gardé, aucune note", listOf("abc", null), listOf(movie("3")[1], movie("3")[2]))
        assertNull("extension vide = absente", movie("3")[3])
        assertNull("date « 0 » = absente", movie("3")[5])
        assertEquals("note hors de l'échelle 0 à 10 : texte gardé, aucune note", listOf("85", null), listOf(movie("4")[1], movie("4")[2]))
        assertNull("date illisible = absente", movie("4")[5])

        fun series(seriesId: String) = env.rows("SELECT rating, rating_score, added_at FROM series WHERE series_id = ?", seriesId).single()
        assertEquals(7.5, series("1")[1])
        assertEquals(java.sql.Timestamp(1_700_000_000_000L), series("1")[2])
        assertEquals("sans added, last_modified", java.sql.Timestamp(1_600_000_000_000L), series("2")[2])
        assertEquals(listOf(null, null, null), series("3"))
    }

    @Test
    fun `films are written while they are still being read`() {
        val latch = CountDownLatch(1)
        // Le Direct est vide : le premier lot écrit est celui des films.
        val env = CatalogTestEnv(fake, batchSize = 500, onBatchWritten = { latch.countDown() })
        val id = env.activeAccount("ami@example.invalid")
        provider.categories()
        var writtenBeforeTheRest = false
        provider.answer("get_vod_streams") {
            respondTextWriter(ContentType.Application.Json) {
                write(moviesJson(1, 1000).dropLast(1))
                flush()
                // La suite n'est envoyée qu'une fois un premier lot écrit en base.
                writtenBeforeTheRest = latch.await(10, TimeUnit.SECONDS)
                write("," + moviesJson(1001, 4000).drop(1))
            }
        }
        env.subscribe(id)
        assertTrue("un lot de films a été écrit avant la fin de la lecture", writtenBeforeTheRest)
        assertEquals(5000, env.count("vod_stream"))
    }

    @Test
    fun `a failing section does not undo the others, and the sync is not marked as done`() {
        val env = CatalogTestEnv(fake)
        val id = env.activeAccount("ami@example.invalid")
        provider.categories()
        provider.live(liveJson(1, 10))
        provider.movies(moviesJson(1, 20))
        provider.series(seriesJson(1, 30))
        env.subscribe(id)
        val syncedAt = env.status(id).lastSyncAtMs
        assertEquals(listOf(10, 20, 30), env.status(id).let { listOf(it.liveCount, it.movieCount, it.seriesCount) })
        val oldSeries = env.rows("SELECT series_id, name FROM series ORDER BY position")

        // Nouvelles données partout, mais la liste des séries est coupée au milieu.
        provider.live(liveJson(1, 15))
        provider.movies(moviesJson(1, 25))
        provider.answer("get_series") {
            respondTextWriter(ContentType.Application.Json) {
                write(seriesJson(500, 100).dropLast(1))
                flush()
                throw java.io.IOException("coupure du faux fournisseur")
            }
        }
        env.resync(id)

        assertEquals("le Direct est remplacé", 15, env.count("live_stream"))
        assertEquals("les films sont remplacés", 25, env.count("vod_stream"))
        assertEquals("les séries gardent l'ancienne copie", oldSeries, env.rows("SELECT series_id, name FROM series ORDER BY position"))
        val status = env.status(id)
        assertEquals("failed", status.state)
        assertEquals("unreachable", status.lastFailure)
        assertEquals(listOf(15, 25, 30), listOf(status.liveCount, status.movieCount, status.seriesCount))
        assertEquals("la date de réussite complète ne bouge pas", syncedAt, status.lastSyncAtMs)
    }

    @Test
    fun `an empty answer keeps the copy of that section only, a provider without series is fine`() {
        val env = CatalogTestEnv(fake)
        val id = env.activeAccount("ami@example.invalid")
        provider.categories()
        provider.live(liveJson(1, 10))
        provider.movies(moviesJson(1, 20))
        // Un fournisseur qui n'a jamais eu de séries : 0 puis 0 n'est pas un échec.
        env.subscribe(id)
        assertEquals("ok", env.status(id).state)
        assertEquals(0, env.status(id).seriesCount)

        provider.live(liveJson(1, 12))
        provider.movies("[]")
        env.resync(id)
        assertEquals("le Direct est remplacé", 12, env.count("live_stream"))
        assertEquals("les films gardent leur copie", 20, env.count("vod_stream"))
        assertEquals("empty_answer", env.status(id).lastFailure)
        assertEquals("failed", env.status(id).state)
    }

    @Test
    fun `a new source, or deleting the subscription, leaves no row of the old one in any catalog table`() {
        val env = CatalogTestEnv(fake)
        val id = env.activeAccount("ami@example.invalid")
        provider.categories()
        provider.live(liveJson(1, 5))
        provider.movies(moviesJson(1, 5))
        provider.series(seriesJson(1, 5))
        provider.seriesInfo(SERIES_INFO)
        env.subscribe(id)
        assertTrue(runBlocking { env.seriesInfo.get(id, "1") } is SeriesInfoResult.Found)
        val old = env.sourceId(id)!!
        assertEquals(2, env.count("series_episode", old))
        CATALOG_TABLES.forEach { assertTrue("$it a des lignes : ${env.count(it, old)}", env.count(it, old) > 0) }

        // Un autre utilisateur : une autre source. L'ancienne copie est supprimée tout de suite, épisodes compris.
        provider.live(liveJson(1, 3))
        env.subscribe(id, user = "fixture_user_2", wait = false)
        CATALOG_TABLES.forEach { assertEquals("$it : lignes de l'ancienne source", 0, env.count(it, old)) }
        env.settle(id)
        val renewed = env.sourceId(id)!!
        assertTrue(renewed != old)
        assertEquals(3, env.count("live_stream", renewed))

        assertTrue(runBlocking { env.seriesInfo.get(id, "1") } is SeriesInfoResult.Found)
        assertTrue(runBlocking { env.subscriptions.delete(id) })
        CATALOG_TABLES.forEach { assertEquals("$it après suppression de l'abonnement", 0, env.count(it)) }
    }

    private fun <T> runBlocking(block: suspend () -> T): T = kotlinx.coroutines.runBlocking { block() }

    @Test
    fun `each section asks the provider for its own list, once`() {
        val env = CatalogTestEnv(fake)
        val id = env.activeAccount("ami@example.invalid")
        provider.categories(2)
        provider.live(liveJson(1, 3))
        env.subscribe(id)
        assertEquals(listOf(3, 0, 0), env.status(id).let { listOf(it.liveCount, it.movieCount, it.seriesCount) })
        assertEquals(1, provider.calls("get_live_streams"))
        assertEquals(1, provider.calls("get_vod_streams"))
        assertEquals(1, provider.calls("get_series"))
    }

    private companion object {
        val SERIES_INFO = """{"info":{"name":"Série 1"},"episodes":{"1":[{"id":"101","episode_num":1,"title":"Pilote"},{"id":"102","episode_num":2,"title":"Suite"}]}}"""
    }
}
