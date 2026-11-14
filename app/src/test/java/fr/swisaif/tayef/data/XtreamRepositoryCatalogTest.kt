package fr.swisaif.tayef.data

import fr.swisaif.tayef.testutil.FakeClock
import fr.swisaif.tayef.testutil.FakeXtreamServer
import fr.swisaif.tayef.testutil.Fixtures
import fr.swisaif.tayef.testutil.InMemoryCatalogStore
import fr.swisaif.tayef.testutil.XtreamFixtures
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Contenu du catalogue tel que `XtreamRepository` le publie (D17) : dédoublonnage par identifiant, identifiants vides
 * filtrés, catégories sans nom, `CatalogItem.addedAt`, regroupement par catégorie, `findItem` et `peekItem`.
 * Serveur factice, aucun réseau réel.
 */
class XtreamRepositoryCatalogTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock(NOW)
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private fun repositoryFor(server: FakeXtreamServer): XtreamRepository {
        val repository = XtreamRepository(
            XtreamApi(server.client, json), json, InMemoryCatalogStore(), clock,
        )
        repository.restore(Fixtures.credentials())
        return repository
    }

    private fun repository(): XtreamRepository = repositoryFor(FakeXtreamServer())

    private fun serverWith(vararg overrides: Pair<String, String>) =
        FakeXtreamServer(XtreamFixtures.emptyContent() + overrides)

    // ---------------------------------------------------------------- Champs du serveur

    @Test
    fun `a movie is mapped from the server fields`() = runBlocking<Unit> {
        val film = repository().allItems(ContentType.MOVIE).first { it.id == "201" }

        assertEquals(
            CatalogItem(
                id = "201", title = "Film A", image = "a.png", type = ContentType.MOVIE, rating = "7.5",
                extension = "mkv", addedAt = 1_700_000_000_000L, categoryId = "10",
            ),
            film,
        )
    }

    @Test
    fun `a series is mapped from the server fields`() = runBlocking<Unit> {
        val series = repository().allItems(ContentType.SERIES).first { it.id == "301" }

        assertEquals(
            CatalogItem(
                id = "301", title = "Série A", image = "", type = ContentType.SERIES, rating = "8",
                extension = null, addedAt = 1_650_000_000_000L, categoryId = "30",
            ),
            series,
        )
    }

    @Test
    fun `a live channel is mapped from the server fields`() = runBlocking<Unit> {
        val channel = repository().allItems(ContentType.LIVE).first { it.id == "101" }

        assertEquals(
            CatalogItem(id = "101", title = "TN1 HD", image = "tn1.png", type = ContentType.LIVE, categoryId = "1", num = "1"),
            channel,
        )
        assertEquals("LIVE:101", channel.favoriteKey)
    }

    @Test
    fun `live streams keep the server fields and the server order`() = runBlocking<Unit> {
        val streams = repository().allLive()

        assertEquals(
            listOf(
                LiveStream(num = "1", name = "TN1 HD", streamId = "101", icon = "tn1.png", categoryId = "1"),
                LiveStream(num = "2", name = "TN2", streamId = "102", icon = "", categoryId = "1"),
                LiveStream(num = "3", name = "BEIN 1", streamId = "103", icon = "", categoryId = "2"),
            ),
            streams,
        )
    }

    @Test
    fun `categories keep the server order and fields`() = runBlocking<Unit> {
        val categories = repository().allCategories(ContentType.LIVE)
        assertEquals(
            listOf(Category("1", "Chaînes Tunisiennes", "0"), Category("2", "beIN SPORTS", "0")),
            categories,
        )
    }

    // ---------------------------------------------------------------- Dédoublonnage et filtrage

    @Test
    fun `duplicate item identifiers keep the first occurrence and blank identifiers are dropped`() = runBlocking<Unit> {
        val server = serverWith(
            XtreamFixtures.LIVE_STREAMS to XtreamFixtures.array(
                """{"stream_id":"101","name":"First","category_id":"1"}""",
                """{"stream_id":"101","name":"Second","category_id":"1"}""",
                """{"stream_id":"","name":"Empty id","category_id":"1"}""",
                """{"stream_id":"   ","name":"Blank id","category_id":"1"}""",
                """{"name":"Missing id","category_id":"1"}""",
                """{"stream_id":"102","name":"Other","category_id":"1"}""",
            ),
        )
        val items = repositoryFor(server).allItems(ContentType.LIVE)

        assertEquals(listOf("101", "102"), items.map { it.id })
        assertEquals(listOf("First", "Other"), items.map { it.title })
    }

    @Test
    fun `duplicate and blank identifiers are handled for movies and series too`() = runBlocking<Unit> {
        val server = serverWith(
            XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(
                """{"stream_id":"1","name":"M1"}""", """{"stream_id":"1","name":"M1 bis"}""", """{"stream_id":"","name":"M?"}""",
            ),
            XtreamFixtures.SERIES to XtreamFixtures.array(
                """{"series_id":"5","name":"S5"}""", """{"series_id":"5","name":"S5 bis"}""", """{"series_id":" ","name":"S?"}""",
                """{"name":"S sans id"}""",
            ),
        )
        val repo = repositoryFor(server)

        assertEquals(listOf("M1"), repo.allItems(ContentType.MOVIE).map { it.title })
        assertEquals(listOf("S5"), repo.allItems(ContentType.SERIES).map { it.title })
    }

    @Test
    fun `duplicate category identifiers keep the first one and blank identifiers are dropped`() = runBlocking<Unit> {
        val server = serverWith(
            XtreamFixtures.LIVE_CATEGORIES to XtreamFixtures.array(
                """{"category_id":"1","category_name":"A"}""",
                """{"category_id":"1","category_name":"A dup"}""",
                """{"category_id":"","category_name":"empty id"}""",
                """{"category_id":"   ","category_name":"blank id"}""",
                """{"category_name":"missing id"}""",
                """{"category_id":"2","category_name":"B"}""",
            ),
        )
        val categories = repositoryFor(server).allCategories(ContentType.LIVE)

        assertEquals(listOf("1", "2"), categories.map { it.id })
        assertEquals(listOf("A", "B"), categories.map { it.name })
    }

    @Test
    fun `a category without a name is called Sans nom`() = runBlocking<Unit> {
        val server = serverWith(
            XtreamFixtures.LIVE_CATEGORIES to XtreamFixtures.array(
                """{"category_id":"1","category_name":"Nommée"}""",
                """{"category_id":"2","category_name":""}""",
                """{"category_id":"3","category_name":"   "}""",
                """{"category_id":"4"}""",
            ),
        )
        val categories = repositoryFor(server).allCategories(ContentType.LIVE)

        assertEquals(listOf("1", "2", "3", "4"), categories.map { it.id })
        assertEquals(listOf("Nommée", "Sans nom", "Sans nom", "Sans nom"), categories.map { it.name })
    }

    @Test
    fun `a nameless category keeps its identifier and does not collide with a named one`() = runBlocking<Unit> {
        val server = serverWith(
            XtreamFixtures.LIVE_CATEGORIES to XtreamFixtures.array(
                """{"category_id":"7","category_name":""}""",
                """{"category_id":"7","category_name":"Même identifiant"}""",
            ),
        )
        val categories = repositoryFor(server).allCategories(ContentType.LIVE)
        assertEquals(listOf(Category("7", "Sans nom")), categories)
    }

    @Test
    fun `malformed list elements are skipped without failing the whole list`() = runBlocking<Unit> {
        val server = serverWith(
            XtreamFixtures.LIVE_STREAMS to XtreamFixtures.array(
                """{"stream_id":"1","name":"Valide 1"}""", "42", "\"texte\"", "[1,2]", "null", """{"stream_id":"2","name":"Valide 2"}""",
            ),
        )
        assertEquals(listOf("1", "2"), repositoryFor(server).allItems(ContentType.LIVE).map { it.id })
    }

    @Test
    fun `numbers sent as numbers or as text are both accepted`() = runBlocking<Unit> {
        val server = serverWith(
            XtreamFixtures.LIVE_STREAMS to XtreamFixtures.array(
                """{"num":1,"name":"Nombre","stream_id":11,"category_id":5}""",
                """{"num":"2","name":"Texte","stream_id":"12","category_id":"5"}""",
            ),
        )
        val items = repositoryFor(server).allItems(ContentType.LIVE)
        assertEquals(listOf("11", "12"), items.map { it.id })
        assertEquals(listOf("5", "5"), items.map { it.categoryId })
    }

    // ---------------------------------------------------------------- Date d'ajout

    @Test
    fun `movie added dates accept seconds and milliseconds and reject invalid values`() = runBlocking<Unit> {
        val day = 86_400_000L
        val seconds = { ms: Long -> (ms / 1000).toString() }
        val server = serverWith(
            XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(
                """{"stream_id":"1","name":"secondes","added":"1700000000"}""",
                """{"stream_id":"2","name":"millisecondes","added":"1700000000000"}""",
                """{"stream_id":"3","name":"texte","added":"abc"}""",
                """{"stream_id":"4","name":"vide","added":""}""",
                """{"stream_id":"5","name":"zéro","added":"0"}""",
                """{"stream_id":"6","name":"négatif","added":"-5"}""",
                """{"stream_id":"7","name":"absent"}""",
                """{"stream_id":"8","name":"futur","added":"${seconds(NOW + 2 * day)}"}""",
                """{"stream_id":"9","name":"limite","added":"${seconds(NOW + day)}"}""",
                """{"stream_id":"10","name":"décimal","added":"1700000000.0"}""",
                """{"stream_id":"11","name":"futur ms","added":"${NOW + 2 * day}"}""",
            ),
        )
        val added = repositoryFor(server).allItems(ContentType.MOVIE).associate { it.id to it.addedAt }

        assertEquals(1_700_000_000_000L, added["1"])
        assertEquals(1_700_000_000_000L, added["2"])
        assertNull(added["3"])
        assertNull(added["4"])
        assertNull(added["5"])
        assertNull(added["6"])
        assertNull(added["7"])
        assertNull("date future refusée", added["8"])
        assertEquals("now + 1 jour pile accepté", NOW + day, added["9"])
        assertEquals(1_700_000_000_000L, added["10"])
        assertNull("date future en millisecondes refusée", added["11"])
        assertEquals(11, added.size)
    }

    @Test
    fun `series use added first then last modified`() = runBlocking<Unit> {
        val day = 86_400_000L
        val server = serverWith(
            XtreamFixtures.SERIES to XtreamFixtures.array(
                """{"series_id":"1","name":"added gagne","added":"1650000000","last_modified":"1690000000"}""",
                """{"series_id":"2","name":"added vide","added":"","last_modified":"1690000000"}""",
                """{"series_id":"3","name":"added invalide","added":"abc","last_modified":"1690000000"}""",
                """{"series_id":"4","name":"rien de valide","added":"abc","last_modified":"0"}""",
                """{"series_id":"5","name":"rien"}""",
                """{"series_id":"6","name":"added futur","added":"${(NOW + 3 * day) / 1000}","last_modified":"1690000000"}""",
                """{"series_id":"7","name":"lm en ms","last_modified":"1690000000000"}""",
                """{"series_id":"8","name":"added seul","added":"1650000000"}""",
            ),
        )
        val added = repositoryFor(server).allItems(ContentType.SERIES).associate { it.id to it.addedAt }

        assertEquals(1_650_000_000_000L, added["1"])
        assertEquals(1_690_000_000_000L, added["2"])
        assertEquals(1_690_000_000_000L, added["3"])
        assertNull(added["4"])
        assertNull(added["5"])
        assertEquals("added futur : repli sur last_modified", 1_690_000_000_000L, added["6"])
        assertEquals(1_690_000_000_000L, added["7"])
        assertEquals(1_650_000_000_000L, added["8"])
    }

    @Test
    fun `live channels carry no added date`() = runBlocking<Unit> {
        assertTrue(repository().allItems(ContentType.LIVE).all { it.addedAt == null })
    }

    @Test
    fun `the release year is never used as an added date`() = runBlocking<Unit> {
        val server = serverWith(
            XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(
                """{"stream_id":"1","name":"Sorti en 2024","year":"2024","releasedate":"2024-05-01","added":""}""",
            ),
        )
        assertNull(repositoryFor(server).allItems(ContentType.MOVIE).single().addedAt)
    }

    // ---------------------------------------------------------------- Regroupement par catégorie

    @Test
    fun `catalog groups items by category`() = runBlocking<Unit> {
        val repo = repository()

        assertEquals(listOf("201", "202"), repo.allItems(ContentType.MOVIE, "10").map { it.id })
        assertEquals(listOf("203"), repo.allItems(ContentType.MOVIE, "20").map { it.id })
        assertEquals(listOf("301", "302", "303"), repo.allItems(ContentType.SERIES, "30").map { it.id })
        assertEquals(listOf("101", "102"), repo.allItems(ContentType.LIVE, "1").map { it.id })
        assertEquals(listOf("103"), repo.allItems(ContentType.LIVE, "2").map { it.id })
    }

    @Test
    fun `catalog without a category returns every item in server order`() = runBlocking<Unit> {
        val repo = repository()
        assertEquals(listOf("201", "202", "203"), repo.allItems(ContentType.MOVIE).map { it.id })
        assertEquals(listOf("201", "202", "203"), repo.allItems(ContentType.MOVIE, null).map { it.id })
    }

    @Test
    fun `an unknown category gives an empty list`() = runBlocking<Unit> {
        val repo = repository()
        assertEquals(emptyList<CatalogItem>(), repo.allItems(ContentType.MOVIE, "999"))
        assertEquals(emptyList<LiveStream>(), repo.allLive("999"))
    }

    @Test
    fun `liveStreams groups channels by category`() = runBlocking<Unit> {
        val repo = repository()

        assertEquals(listOf("101", "102"), repo.allLive("1").map { it.streamId })
        assertEquals(listOf("103"), repo.allLive("2").map { it.streamId })
        assertEquals(listOf("101", "102", "103"), repo.allLive().map { it.streamId })
        assertEquals(listOf("101", "102", "103"), repo.allLive(null).map { it.streamId })
    }

    @Test
    fun `grouped items keep the server order inside a category`() = runBlocking<Unit> {
        val server = serverWith(
            XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(
                """{"stream_id":"3","name":"c","category_id":"A"}""",
                """{"stream_id":"1","name":"a","category_id":"B"}""",
                """{"stream_id":"2","name":"b","category_id":"A"}""",
            ),
        )
        val repo = repositoryFor(server)
        assertEquals(listOf("3", "2"), repo.allItems(ContentType.MOVIE, "A").map { it.id })
        assertEquals(listOf("1"), repo.allItems(ContentType.MOVIE, "B").map { it.id })
    }

    @Test
    fun `items without a category are only found without a category filter`() = runBlocking<Unit> {
        val server = serverWith(
            XtreamFixtures.VOD_STREAMS to XtreamFixtures.array(
                """{"stream_id":"1","name":"sans catégorie"}""",
                """{"stream_id":"2","name":"avec","category_id":"A"}""",
            ),
        )
        val repo = repositoryFor(server)
        assertEquals(listOf("1", "2"), repo.allItems(ContentType.MOVIE).map { it.id })
        assertEquals(listOf("2"), repo.allItems(ContentType.MOVIE, "A").map { it.id })
    }

    // ---------------------------------------------------------------- findItem / peek

    @Test
    fun `findItem returns the item by type and id`() = runBlocking<Unit> {
        val repo = repository()
        ContentType.entries.forEach { repo.refresh(it) }

        assertEquals("Film B", repo.findItem(ContentType.MOVIE, "202")?.title)
        assertEquals("Série C", repo.findItem(ContentType.SERIES, "303")?.title)
        assertEquals("TN2", repo.findItem(ContentType.LIVE, "102")?.title)
    }

    @Test
    fun `findItem returns null for an unknown id or a wrong type`() = runBlocking<Unit> {
        val repo = repository()
        ContentType.entries.forEach { repo.refresh(it) }

        assertNull(repo.findItem(ContentType.MOVIE, "999"))
        assertNull("identifiant d'un film cherché parmi les séries", repo.findItem(ContentType.SERIES, "202"))
        assertNull(repo.findItem(ContentType.LIVE, "201"))
        assertNull(repo.findItem(ContentType.MOVIE, ""))
    }

    @Test
    fun `reading the local catalog never triggers a network call`() = runBlocking<Unit> {
        val server = FakeXtreamServer()
        val repo = repositoryFor(server)
        assertNull(repo.findItem(ContentType.MOVIE, "201"))
        assertEquals(emptyList<CatalogItem>(), repo.catalogPage(ContentType.MOVIE, null))
        assertEquals(0, repo.catalogCount(ContentType.MOVIE, null))
        assertTrue("aucune requête", server.requests.isEmpty())
        assertEquals(false, repo.isComplete(ContentType.MOVIE))
        repo.allItems(ContentType.MOVIE)
        assertEquals("Film A", repo.findItem(ContentType.MOVIE, "201")?.title)
        assertEquals(true, repo.isComplete(ContentType.MOVIE))
        assertNull(repo.findItem(ContentType.MOVIE, "999"))
    }    // ---------------------------------------------------------------- Recherche (index partagé)

    @Test
    fun `search finds items across sections with the shared normalization`() = runBlocking<Unit> {
        val repo = repository()

        val results = repo.searchAll("serie")
        // Même niveau de pertinence : les plus récemment ajoutées d'abord (302 : last_modified plus récent, 301, puis 303 sans date).
        assertEquals(listOf("302", "301", "303"), results.series.map { it.id })
        assertEquals(emptyList<CatalogItem>(), results.movies)
        assertEquals(listOf("101"), repo.searchAll("tn1").live.map { it.streamId })
        assertEquals(listOf("201", "202", "203"), repo.searchAll("film").movies.map { it.id })
        assertTrue(repo.searchAll("zzzz").isEmpty)
    }

    @Test
    fun `search ignores accents and case and ignores one character queries`() = runBlocking<Unit> {
        val repo = repository()
        assertEquals(repo.searchAll("serie").series, repo.searchAll("SÉRIE").series)
        assertTrue(repo.searchAll("s").isEmpty)
        assertTrue(repo.searchAll("").isEmpty)
    }
    // Les lectures du catalogue sont des pages sur l'index local : les tests actualisent la section d'abord (réseau factice).
    private suspend fun XtreamRepository.allItems(type: ContentType, categoryId: String? = null): List<CatalogItem> {
        refresh(type)
        return catalogPage(type, categoryId, ItemOrder.SOURCE, Int.MAX_VALUE, 0)
    }
    private suspend fun XtreamRepository.allLive(categoryId: String? = null): List<LiveStream> {
        refresh(ContentType.LIVE)
        return liveStreams(categoryId, Int.MAX_VALUE, 0)
    }
    private suspend fun XtreamRepository.allCategories(type: ContentType): List<Category> {
        refresh(type)
        return categories(type)
    }
    private suspend fun XtreamRepository.searchAll(query: String): SearchResults {
        ContentType.entries.forEach { refresh(it) }
        return search(query).last()
    }
    private companion object {
        const val NOW = FakeClock.DEFAULT_START_MS
    }
}
