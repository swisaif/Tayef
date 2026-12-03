package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.server.auth.AccountStatus
import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.net.FakeXtream
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respondText
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ticket #165 : fiches de séries et épisodes à la demande — lecture, cache, expiration, une seule lecture à la fois, rien de secret. */
class SeriesInfoTest {

    private val fake = FakeXtream()
    private val provider = Provider(fake)
    private val user = FakeXtream.USER
    private val pass = FakeXtream.PASSWORD

    @After
    fun stop() = fake.close()

    private fun parse(json: String) = SeriesInfoParser.parse(Json.parseToJsonElement(json))

    // ----------------------------------------------------------------------------------------------- Lecture de la fiche

    @Test
    fun `episodes by season, as a flat list or as lists of lists, are all read`() {
        val bySeason = parse("""{"episodes":{"1":[{"id":"1"},{"id":"2"}],"2":[{"id":"3"}]}}""")!!
        assertEquals(listOf("1" to 1, "2" to 1, "3" to 2), bySeason.episodes.map { it.id to it.season })
        val flat = parse("""{"episodes":[{"id":"1","season":"3"},{"id":"2"}]}""")!!
        assertEquals(listOf("1" to 3, "2" to null), flat.episodes.map { it.id to it.season })
        val nested = parse("""{"episodes":[[{"id":"1"}],[{"id":"2"},{"id":"3"}]]}""")!!
        assertEquals(listOf("1", "2", "3"), nested.episodes.map { it.id })
        assertTrue(parse("""{"info":{"name":"X"}}""")!!.episodes.isEmpty())
        assertTrue(parse("""{"episodes":"rien"}""")!!.episodes.isEmpty())
    }

    @Test
    fun `a field the source does not give stays null, season number and title included`() {
        val info = parse("""{"episodes":[{"id":"7"},{"id":"8","episode_num":"x","title":"  ","season":"?","info":{}},{"title":"sans identifiant"},"texte",12]}""")!!
        assertEquals(listOf("7", "8"), info.episodes.map { it.id })
        info.episodes.forEach { e ->
            assertNull(e.season); assertNull(e.number); assertNull(e.title); assertNull(e.plot); assertNull(e.image); assertNull(e.duration); assertNull(e.extension)
        }
        val bare = parse("""{}""")!!
        listOf(bare.title, bare.cover, bare.backdrop, bare.plot, bare.genre, bare.cast, bare.year, bare.rating, bare.trailer, bare.director).forEach { assertNull(it) }
        assertNull(bare.episodeMinutes)
        assertNull("une réponse qui n'est pas un objet", parse("[1,2]"))
        assertNull(parse("\"texte\""))
    }

    @Test
    fun `the fields of a complete answer are read`() {
        val info = parse(
            """{"info":{"name":"Série","cover":"http://example.invalid/c.jpg","plot":"Résumé","genre":"Drame","cast":"A, B","releaseDate":"2021-05-01",
               "rating":"8","backdrop_path":["http://example.invalid/b.jpg"],"youtube_trailer":"dQw4w9WgXcQ","director":"D","episode_run_time":"45"},
               "episodes":{"1":[{"id":"101","episode_num":"1","title":"Pilote","container_extension":"mkv","info":{"plot":"p","movie_image":"http://example.invalid/e.jpg","duration":"00:45:00"}}]}}""",
        )!!
        assertEquals(listOf("Série", "Résumé", "Drame", "A, B", "2021", "8", "D", 45), listOf(info.title, info.plot, info.genre, info.cast, info.year, info.rating, info.director, info.episodeMinutes))
        assertEquals("http://example.invalid/b.jpg", info.backdrop)
        assertEquals("dQw4w9WgXcQ", info.trailer)
        val e = info.episodes.single()
        assertEquals(listOf("101", 1, 1, "Pilote", "p", "mkv", "00:45:00"), listOf(e.id, e.season, e.number, e.title, e.plot, e.extension, e.duration))
        assertEquals("SeriesInfo(<masqué>)", info.toString())
        // Une année doit être faite de quatre chiffres.
        assertNull(parse("""{"info":{"releaseDate":"N/A"}}""")!!.year)
        assertEquals("1999", parse("""{"info":{"release_date":"1999"}}""")!!.year)
    }

    @Test
    fun `texts are bounded and cleaned, and the number of episodes too`() {
        val long = "x".repeat(10_000)
        val info = parse("""{"info":{"name":"${"n".repeat(1000)}","plot":"$long"},"episodes":[{"id":"1","title":"a\u0000b"}]}""")!!
        assertEquals(MAX_NAME, info.title!!.length)
        assertEquals(5_000, info.plot!!.length)
        assertEquals("ab", info.episodes.single().title)
        val many = (1..SeriesInfoParser.MAX_EPISODES + 50).joinToString(",", "[", "]") { """{"id":"$it"}""" }
        assertEquals(SeriesInfoParser.MAX_EPISODES, parse("""{"episodes":$many}""")!!.episodes.size)
    }

    // --------------------------------------------------------------------------------------------- Cache et expiration

    private fun env(expiry: Long = 12L * 60 * 60 * 1000): Pair<CatalogTestEnv, Long> {
        val env = CatalogTestEnv(fake, seriesExpiryMs = expiry)
        val id = env.activeAccount("ami@example.invalid")
        provider.categories()
        provider.series(seriesJson(1, 5))
        provider.seriesInfo(INFO)
        env.subscribe(id)
        fake.requests.clear()
        return env to id
    }

    private fun get(env: CatalogTestEnv, id: Long, series: String = "1") = runBlocking { env.seriesInfo.get(id, series) }

    @Test
    fun `first access asks the provider, the second is served from the cache, after expiry a new call`() {
        val (env, id) = env()
        val first = get(env, id) as SeriesInfoResult.Found
        assertFalse(first.fromCache)
        assertEquals(1, provider.calls("get_series_info"))
        assertEquals(listOf("101" to "Pilote", "102" to "Suite", "201" to "Retour"), first.info.episodes.map { it.id to it.title })

        val second = get(env, id) as SeriesInfoResult.Found
        assertTrue(second.fromCache)
        assertFalse(second.stale)
        assertEquals("aucun nouvel appel", 1, provider.calls("get_series_info"))
        assertEquals(first.info.episodes.map { it.id }, second.info.episodes.map { it.id })
        assertEquals(listOf(1, 1, 2), second.info.episodes.map { it.season })

        env.clock.now += 12L * 60 * 60 * 1000 - 1
        assertTrue((get(env, id) as SeriesInfoResult.Found).fromCache)
        assertEquals(1, provider.calls("get_series_info"))
        env.clock.now += 2
        provider.seriesInfo(INFO.replace("Retour", "Retour 2"))
        val renewed = get(env, id) as SeriesInfoResult.Found
        assertFalse(renewed.fromCache)
        assertEquals("après expiration, un nouvel appel", 2, provider.calls("get_series_info"))
        assertEquals("Retour 2", renewed.info.episodes.last().title)
        assertEquals("une seule fiche et ses épisodes en base", 3, env.count("series_episode"))
        assertEquals(1, env.count("series_info"))
    }

    @Test
    fun `an expired sheet is served only if the provider does not answer, and a missing one is unavailable`() {
        val (env, id) = env()
        assertTrue(get(env, id) is SeriesInfoResult.Found)
        env.clock.now += 13L * 60 * 60 * 1000
        provider.seriesInfo { respondText("panne", status = HttpStatusCode.InternalServerError) }
        val stale = get(env, id) as SeriesInfoResult.Found
        assertTrue(stale.fromCache && stale.stale)
        assertEquals(3, stale.info.episodes.size)
        assertSame(SeriesInfoResult.Unavailable, get(env, id, "2"))
        assertEquals("rien n'a été écrit pour la série 2", 0, env.rows("SELECT 1 FROM series_info WHERE series_id = '2'").size)
        // Le fournisseur revient : la fiche est renouvelée.
        provider.seriesInfo(INFO)
        assertFalse((get(env, id) as SeriesInfoResult.Found).stale)
    }

    @Test
    fun `simultaneous requests for the same series make a single call, even if one client leaves`() {
        val (env, id) = env()
        provider.seriesInfo { delay(700); respondText(INFO, ContentType.Application.Json) }
        val results = runBlocking {
            val requests = (1..6).map { async { env.seriesInfo.get(id, "1") } }
            // Un client part pendant la lecture : l'appel des autres n'en souffre pas.
            requests.last().let { delay(200); it.cancel() }
            requests.dropLast(1).awaitAll()
        }
        assertTrue(results.all { it is SeriesInfoResult.Found })
        assertEquals("un seul appel au fournisseur", 1, provider.calls("get_series_info"))
        // Deux séries différentes ne se bloquent pas l'une l'autre.
        provider.seriesInfo { delay(300); respondText(INFO, ContentType.Application.Json) }
        runBlocking { listOf(async { env.seriesInfo.get(id, "2") }, async { env.seriesInfo.get(id, "3") }).awaitAll() }
        assertEquals(3, provider.calls("get_series_info"))
    }

    @Test
    fun `an unknown series makes no call, and neither does a suspended account`() {
        val (env, id) = env()
        listOf("999", "", " ", "1; DROP TABLE series", "x".repeat(200), "1\u0000", "\u00001", "a\u0000b").forEach { assertSame(it, SeriesInfoResult.UnknownSeries, get(env, id, it)) }
        assertEquals(0, provider.calls("get_series_info"))
        runBlocking { env.auth.decide(id, AccountStatus.SUSPENDED) }
        assertSame(SeriesInfoResult.NoSubscription, get(env, id))
        assertEquals(0, provider.calls("get_series_info"))
        assertSame(SeriesInfoResult.NoSubscription, get(env, 987654))
    }

    @Test
    fun `refreshing the list of series does not erase the sheets already read`() {
        val (env, id) = env()
        assertTrue(get(env, id) is SeriesInfoResult.Found)
        provider.series(seriesJson(1, 8))
        env.resync(id)
        assertEquals(8, env.count("series"))
        assertEquals("la fiche déjà lue est gardée", 1, env.count("series_info"))
        fake.requests.clear()
        assertTrue((get(env, id) as SeriesInfoResult.Found).fromCache)
        assertEquals(0, provider.calls("get_series_info"))
    }

    @Test
    fun `a sheet that changes the subscription meanwhile is not written`() {
        val (env, id) = env()
        // Pendant la lecture lente de la fiche, l'abonnement change (autre utilisateur : une autre source).
        provider.seriesInfo { delay(1_000); respondText(INFO, ContentType.Application.Json) }
        val pending = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).async { env.seriesInfo.get(id, "1") }
        Thread.sleep(300)
        provider.series(seriesJson(1, 5))
        env.subscribe(id, user = "fixture_user_2")
        val result = runBlocking { pending.await() }
        assertTrue(result.toString(), result is SeriesInfoResult.Unavailable || result is SeriesInfoResult.Found)
        assertEquals("aucune fiche de l'ancienne source", 0, env.rows("SELECT 1 FROM series_info WHERE source_id <> ?", env.sourceId(id)!!).size)
    }

    // ------------------------------------------------------------------------------------------------------ Secrets

    @Test
    fun `the provider repeats the identifiers in its answers, none reaches the log nor a result text`() {
        val (env, id) = env()
        val results = mutableListOf<Any>()
        val logs = captureLogs {
            provider.seriesInfo("""{"info":{"name":"$user $pass"},"episodes":[{"id":"1","title":"$pass"}]""") // JSON coupé : l'erreur citerait le texte
            results += get(env, id)
            provider.seriesInfo { respondText("erreur pour $user / $pass", status = HttpStatusCode.BadGateway) }
            results += get(env, id, "2")
            provider.seriesInfo(INFO)
            results += get(env, id, "3")
        }
        val text = results.joinToString(" | ") { it.toString() }
        assertTrue(text, results.size == 3 && results[2] is SeriesInfoResult.Found)
        assertFalse(text, listOf(user, pass, "example.invalid").any { text.contains(it) })
        assertFalse(logs.toString(), logs.any { l -> listOf(user, pass, "get_series_info", "example.invalid").any { l.contains(it) } })
        assertNotNull(logs)
    }

    private companion object {
        val INFO = """{"info":{"name":"Série 1"},"episodes":{"1":[{"id":"101","episode_num":1,"title":"Pilote"},{"id":"102","episode_num":2,"title":"Suite"}],"2":[{"id":"201","episode_num":1,"title":"Retour"}]}}"""
    }
}
