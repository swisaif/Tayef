package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.domain.catalog.BrowseFamily
import fr.swisaif.tayef.domain.catalog.BrowseQueries
import fr.swisaif.tayef.domain.catalog.BrowseSelection
import fr.swisaif.tayef.domain.catalog.CatalogLayoutBuilder
import fr.swisaif.tayef.domain.catalog.FilterOption
import fr.swisaif.tayef.domain.catalog.GroupSpec
import fr.swisaif.tayef.domain.catalog.MovieRating
import fr.swisaif.tayef.server.auth.AccountStatus
import fr.swisaif.tayef.server.auth.LoginResult
import fr.swisaif.tayef.server.auth.SESSION_COOKIE
import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respondText
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

/**
 * Ticket #167 : API de navigation — les groupes et l'ordre rendus par le serveur sont ceux de `CatalogLayoutBuilder` et
 * `BrowseQueries` de `shared` (même code que la box), calculés ici **à partir des données du test, jamais de la base** ; les pages
 * mises bout à bout valent la liste attendue, sans doublon ni oubli.
 */
class CatalogBrowseTest {

    private val fake = FakeXtream()
    private val provider = Provider(fake)
    private val origin = "https://example.invalid"
    private val password = "fixture_account_password_not_real"

    @After
    fun stop() = fake.close()

    // ------------------------------------------------------------------------------------------------ Données du test

    private class Item(val id: String, val name: String, val category: String?, val added: Long?, val rating: String?, val archive: Int?, val position: Int)

    private val movieCategories = listOf(
        "1" to "AR | Action", "2" to "أفلام عربية", "3" to "FR | Comédie", "4" to "EN | Drama", "5" to "Foreign Movies Arabic Subtitles",
        "6" to "Documentaires", "7" to "Films tunisiens", "8" to "ARABIC MOVIES 4K", "9" to "Vide", "10" to "Anime Movies",
    ).map { Category(it.first, it.second) }

    private val seriesCategories = listOf(
        "1" to "مسلسلات عربية", "2" to "AR | Ramadan 2026", "3" to "EN | Drama", "4" to "NETFLIX | EN", "5" to "Apple TV+",
        "6" to "Anime VOSTFR", "7" to "Séries turques sous-titrées arabe", "8" to "Divers", "9" to "NETFLIX AR",
    ).map { Category(it.first, it.second) }

    private val liveCategories = listOf(
        "1" to "FR | Cinéma", "2" to "Chaînes tunisiennes", "3" to "beIN Sports", "4" to "Coupe du monde 2026", "5" to "News", "6" to "Tunisie Sport", "7" to "Divers",
    ).map { Category(it.first, it.second) }

    private val ratings = listOf("7.5", "9", "abc", null, "8/10", "6,5", "85", "", "9", "5")
    private val addedDates = listOf(1_700_000_000L, 1_690_000_000L, null, 1_700_000_000L, 1_710_000_000L, 1_680_000_000L, null, 1_705_000_000L)

    /** Éléments répartis sur les catégories (une ligne sans catégorie sur 11, une catégorie absente de la liste), notes et dates mêlées. */
    private fun items(count: Int, categories: List<Category>, withArchive: Boolean = false, offset: Int = 0): List<Item> = (0 until count).map { n ->
        val i = n + offset
        val category = when {
            i % 11 == 10 -> null
            i % 13 == 12 -> "999"
            else -> categories[i % categories.size].id
        }
        Item("${1000 + i}", "Titre ${if (i % 7 == 0) "AR | " else ""}numéro $i", category, addedDates[i % addedDates.size], ratings[i % ratings.size], if (withArchive && i % 3 == 0) 3 else null, n)
    }

    private fun json(list: List<Item>, idKey: String, imageKey: String, extra: (Item) -> String): String =
        list.joinToString(",", "[", "]") { it ->
            val parts = mutableListOf("\"$idKey\":${it.id}", "\"name\":\"${it.name}\"", "\"$imageKey\":\"http://example.invalid:${fake.port}/pics/${it.id}.jpg\"")
            it.category?.let { c -> parts += "\"category_id\":\"$c\"" }
            parts += extra(it)
            "{" + parts.filter { p -> p.isNotEmpty() }.joinToString(",") + "}"
        }

    private fun movieJson(list: List<Item>) = json(list, "stream_id", "stream_icon") {
        listOfNotNull(it.rating?.let { r -> "\"rating\":\"$r\"" }, it.added?.let { a -> "\"added\":\"$a\"" }, "\"container_extension\":\"mkv\"").joinToString(",")
    }

    private fun seriesJson(list: List<Item>) = json(list, "series_id", "cover") {
        listOfNotNull(it.rating?.let { r -> "\"rating\":\"$r\"" }, it.added?.let { a -> "\"last_modified\":\"$a\"" }).joinToString(",")
    }

    private fun liveJson(list: List<Item>) = json(list, "stream_id", "stream_icon") {
        listOfNotNull(it.archive?.let { _ -> "\"tv_archive\":1,\"tv_archive_duration\":\"3\"" }).joinToString(",")
    }

    private fun categoriesJson(list: List<Category>) = list.joinToString(",", "[", "]") { """{"category_id":"${it.id}","category_name":"${it.name}","parent_id":0}""" }

    // --------------------------------------------------------------------------------------------- Oracle (jamais la base)

    private fun counts(list: List<Item>): Map<String?, Int> = list.groupingBy { it.category }.eachCount()

    private fun layout(type: ContentType, categories: List<Category>, list: List<Item>) = CatalogLayoutBuilder.build(
        type, categories, counts(list),
        ratedCount = if (type == ContentType.MOVIE) list.count { MovieRating.score(it.rating) != null } else 0,
        catchUpCounts = if (type == ContentType.LIVE) counts(list.filter { it.archive != null }) else emptyMap(),
    )

    private fun shortcuts(type: ContentType, categories: List<Category>, list: List<Item>): List<GroupSpec> =
        BrowseQueries.shortcuts(BrowseFamily.of(type), mapOf(type to layout(type, categories, list))).mapNotNull { it.spec }

    /** Liste attendue d'un groupe : la requête de `shared`, appliquée aux données du test avec les règles de tri de la box. */
    private fun expected(type: ContentType, spec: GroupSpec, chosen: List<FilterOption>, list: List<Item>, sourceOrder: Boolean = false): List<String> {
        val selection = BrowseSelection(group = spec.id, options = chosen.associate { it.dimension to it.id })
        val query = BrowseQueries.query("s", selection, spec, emptySet(), BrowseQueries.chosenOrder(spec, sourceOrder))!!
        fun accepts(item: Item) = when (val scope = query.categories) {
            CategoryScope.All -> true
            is CategoryScope.Only -> item.category != null && item.category in scope.ids
            is CategoryScope.AllExcept -> item.category == null || item.category !in scope.ids
        } && (!query.ratedOnly || MovieRating.score(item.rating) != null) && (!query.catchUpOnly || item.archive != null)
        val date = compareByDescending<Item> { it.added ?: -1L }
        val comparator: Comparator<Item> = when {
            type == ContentType.LIVE || query.order == ItemOrder.SOURCE -> compareBy { it.position }
            query.order == ItemOrder.RATING -> compareByDescending<Item> { MovieRating.score(it.rating) ?: -1.0 }.then(date).thenBy { it.position }
            else -> date.thenBy { it.position }
        }
        val priority = compareBy<Item> { if (it.category != null && it.category in query.priorityCategoryIds) 0 else 1 }
        return list.filter(::accepts).sortedWith(priority.then(comparator)).map { it.id }
    }

    // ------------------------------------------------------------------------------------------------ Environnement

    private class World(val env: CatalogTestEnv, val browse: BrowseService)

    private fun world(): World {
        val env = CatalogTestEnv(fake)
        return World(env, BrowseService(CatalogStore(env.dataSource), BrowseStore(env.dataSource)))
    }

    private fun serve(w: World, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { tayefModule(w.env.dataSource, w.env.auth, origin, w.env.subscriptions, w.env.catalog, browse = w.browse) }
        block()
    }

    private fun session(w: World, email: String): String = (runBlocking { w.env.auth.login(email, password) } as LoginResult.Success).token

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun HttpClient.get(token: String?, path: String): HttpResponse = get(path) { token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") } }

    private fun itemsPath(type: String, group: String, filters: List<String> = emptyList(), order: String? = null, after: String? = null, limit: Int? = null) =
        "/api/me/browse/$type/items?group=${enc(group)}" + filters.joinToString("") { "&filter=${enc(it)}" } +
            (order?.let { "&order=$it" } ?: "") + (after?.let { "&after=${enc(it)}" } ?: "") + (limit?.let { "&limit=$it" } ?: "")

    /** Toutes les pages d'une liste, bout à bout ; échoue sur un doublon ou une boucle. */
    private suspend fun HttpClient.walk(token: String, type: String, group: String, filters: List<String> = emptyList(), order: String? = null, limit: Int): List<String> {
        val ids = ArrayList<String>()
        var after: String? = null
        var pages = 0
        do {
            val response = get(token, itemsPath(type, group, filters, order, after, limit))
            assertEquals("$type/$group page ${pages + 1}", HttpStatusCode.OK, response.status)
            val body = Json.parseToJsonElement(response.bodyAsText()).jsonObject
            val page = body["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            assertTrue("page de $limit au plus", page.size <= limit)
            ids += page
            after = body["next"]?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.jsonPrimitive?.content
            assertTrue("boucle de pages", ++pages < 2000)
        } while (after != null)
        assertEquals("aucun doublon dans $type/$group", ids.size, ids.toSet().size)
        return ids
    }

    private fun feed(w: World, movies: List<Item>, series: List<Item>, live: List<Item>) {
        provider.text("get_vod_categories", categoriesJson(movieCategories))
        provider.text("get_series_categories", categoriesJson(seriesCategories))
        provider.text("get_live_categories", categoriesJson(liveCategories))
        provider.movies(movieJson(movies))
        provider.series(seriesJson(series))
        provider.live(liveJson(live))
    }

    private fun GroupSpec.filterIds() = filters.map { it.id }

    /** Compare deux listes d'identifiants et dit **où** elles diffèrent (au lieu d'imprimer les deux en entier). */
    private fun assertSameList(label: String, expected: List<String>, actual: List<String>) {
        val at = expected.zip(actual).indexOfFirst { (e, a) -> e != a }.let { if (it < 0 && expected.size != actual.size) minOf(expected.size, actual.size) else it }
        if (at >= 0) {
            fun around(l: List<String>) = l.drop(maxOf(0, at - 2)).take(6)
            throw AssertionError("$label : première différence à la place $at (attendu ${expected.size} éléments, reçu ${actual.size}) ; attendu …${around(expected)} ; reçu …${around(actual)}")
        }
    }

    // ------------------------------------------------------------------------------------------------------- Tests

    @Test
    fun `groups, filters and their order are exactly those of the box code, for the three sections`() {
        val w = world()
        val movies = items(120, movieCategories)
        val series = items(90, seriesCategories)
        val live = items(80, liveCategories, withArchive = true)
        val id = w.env.activeAccount("ami@example.invalid")
        feed(w, movies, series, live)
        w.env.subscribe(id)
        val token = session(w, "ami@example.invalid")
        serve(w) {
            listOf(Triple(ContentType.MOVIE, movieCategories, movies), Triple(ContentType.SERIES, seriesCategories, series), Triple(ContentType.LIVE, liveCategories, live)).forEach { (type, cats, list) ->
                val api = type.name.lowercase()
                val body = Json.parseToJsonElement(client.get(token, "/api/me/browse/$api").bodyAsText()).jsonObject
                assertEquals(api, body["type"]!!.jsonPrimitive.content)
                val groups = body["groups"]!!.jsonArray.map { it.jsonObject }
                val wanted = shortcuts(type, cats, list)
                assertTrue("au moins deux groupes pour $api", wanted.size >= 2)
                assertEquals("groupes et ordre de $api", wanted.map { it.id.key }, groups.map { it["id"]!!.jsonPrimitive.content })
                assertEquals("effectifs de $api", wanted.map { it.itemCount }, groups.map { it["itemCount"]!!.jsonPrimitive.content.toInt() })
                groups.zip(wanted).forEach { (g, spec) ->
                    assertEquals("filtres de ${spec.id.key}", spec.filters.map { it.id }, g["filters"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
                    assertEquals(spec.filters.map { it.itemCount }, g["filters"]!!.jsonArray.map { it.jsonObject["itemCount"]!!.jsonPrimitive.content.toInt() })
                    assertEquals(BrowseQueries.offersOrderChoice(spec), g["orderChoice"]!!.jsonPrimitive.content.toBoolean())
                    assertEquals((spec.order ?: BrowseQueries.defaultOrder(type)).name.lowercase(), g["order"]!!.jsonPrimitive.content)
                }
            }
            // Sont bien présents : les mieux notés (films notés) et le rattrapage (chaînes avec archive).
            val movieGroups = Json.parseToJsonElement(client.get(token, "/api/me/browse/movie").bodyAsText()).jsonObject["groups"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            assertTrue(movieGroups.toString(), "movies-top-rated" in movieGroups && "movies-latest" in movieGroups)
            val liveGroups = Json.parseToJsonElement(client.get(token, "/api/me/browse/live").bodyAsText()).jsonObject["groups"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            assertTrue("le groupe « Replay » existe (chaînes avec rattrapage) : $liveGroups", fr.swisaif.tayef.domain.catalog.GroupId.LIVE_REPLAY.key in liveGroups)
        }
    }

    @Test
    fun `every group of every section, page by page, gives exactly the expected list - no duplicate, no gap`() {
        val w = world()
        val movies = items(120, movieCategories)
        val series = items(90, seriesCategories)
        val live = items(80, liveCategories, withArchive = true)
        val id = w.env.activeAccount("ami@example.invalid")
        feed(w, movies, series, live)
        w.env.subscribe(id)
        val token = session(w, "ami@example.invalid")
        serve(w) {
            var checked = 0
            listOf(Triple(ContentType.MOVIE, movieCategories, movies), Triple(ContentType.SERIES, seriesCategories, series), Triple(ContentType.LIVE, liveCategories, live)).forEach { (type, cats, list) ->
                shortcuts(type, cats, list).forEach { spec ->
                    val api = type.name.lowercase()
                    listOf(1, 7, 100).forEach { limit ->
                        assertSameList("${spec.id.key} limit=$limit", expected(type, spec, emptyList(), list), client.walk(token, api, spec.id.key, limit = limit))
                    }
                    if (BrowseQueries.offersOrderChoice(spec)) {
                        assertSameList("${spec.id.key} ordre de la source", expected(type, spec, emptyList(), list, sourceOrder = true), client.walk(token, api, spec.id.key, order = "source", limit = 13))
                    }
                    checked++
                }
            }
            assertTrue("groupes vérifiés : $checked", checked >= 12)
        }
    }

    @Test
    fun `a filter narrows the group like the box does, and two options of one dimension are refused`() {
        val w = world()
        val series = items(90, seriesCategories)
        val id = w.env.activeAccount("ami@example.invalid")
        feed(w, items(20, movieCategories), series, items(10, liveCategories))
        w.env.subscribe(id)
        val token = session(w, "ami@example.invalid")
        serve(w) {
            val specs = shortcuts(ContentType.SERIES, seriesCategories, series)
            val latest = specs.first { it.id.key == "series" }
            assertTrue("des filtres existent", latest.filters.size >= 2)
            latest.filters.filter { it.itemCount > 0 }.take(4).forEach { option ->
                assertSameList(option.id, expected(ContentType.SERIES, latest, listOf(option), series), client.walk(token, "series", "series", listOf(option.id), limit = 9))
            }
            // Une option par dimension : deux options de dimensions différentes se croisent.
            val byDimension = latest.filters.groupBy { it.dimension }
            val two = byDimension.values.map { it.first() }.take(2)
            if (two.size == 2) {
                assertEquals(expected(ContentType.SERIES, latest, two, series), client.walk(token, "series", "series", two.map { it.id }, limit = 9))
            }
            val sameDimension = byDimension.values.firstOrNull { it.size >= 2 }!!.take(2)
            val refused = client.get(token, itemsPath("series", "series", sameDimension.map { it.id }))
            assertEquals(HttpStatusCode.BadRequest, refused.status)
            assertEquals("""{"error":"invalid_filter"}""", refused.bodyAsText())
            assertEquals(HttpStatusCode.BadRequest, client.get(token, itemsPath("series", "series", listOf("inconnu:1"))).status)
        }
    }

    @Test
    fun `unknown groups, orders, cursors and limits get a neutral answer, never a server error`() {
        val w = world()
        val movies = items(60, movieCategories)
        val id = w.env.activeAccount("ami@example.invalid")
        feed(w, movies, items(10, seriesCategories), items(10, liveCategories))
        w.env.subscribe(id)
        val token = session(w, "ami@example.invalid")
        serve(w) {
            val groups = shortcuts(ContentType.MOVIE, movieCategories, movies)
            val latest = groups.first { it.id.key == "movies-latest" }.id.key
            val topRated = groups.first { it.id.key == "movies-top-rated" }.id.key
            assertEquals(HttpStatusCode.NotFound, client.get(token, itemsPath("movie", "inexistant")).status)
            assertEquals("un groupe de séries n'existe pas dans les films", HttpStatusCode.NotFound, client.get(token, itemsPath("movie", "series")).status)
            assertEquals(HttpStatusCode.NotFound, client.get(token, "/api/me/browse/tout").status)
            assertEquals(HttpStatusCode.NotFound, client.get(token, "/api/me/browse/tout/items?group=$latest").status)
            assertEquals(HttpStatusCode.BadRequest, client.get(token, "/api/me/browse/movie/items").status)
            listOf("title", "rating", "recent", "n_importe_quoi").forEach { o -> assertEquals(o, HttpStatusCode.BadRequest, client.get(token, itemsPath("movie", latest, order = o)).status) }
            assertEquals("les mieux notés imposent leur ordre", HttpStatusCode.BadRequest, client.get(token, itemsPath("movie", topRated, order = "source")).status)
            assertEquals(HttpStatusCode.OK, client.get(token, itemsPath("movie", latest, order = "source")).status)
            listOf(0, -1, 101, 100000).forEach { l -> assertEquals("limit=$l", HttpStatusCode.BadRequest, client.get(token, itemsPath("movie", latest, limit = l)).status) }
            assertEquals(HttpStatusCode.BadRequest, client.get(token, "/api/me/browse/movie/items?group=$latest&limit=abc").status)

            // Curseurs : fabriqué, tronqué, trop long, d'une autre liste.
            val first = Json.parseToJsonElement(client.get(token, itemsPath("movie", latest, limit = 5)).bodyAsText()).jsonObject
            val cursor = first["next"]!!.jsonPrimitive.content
            assertEquals(HttpStatusCode.OK, client.get(token, itemsPath("movie", latest, after = cursor, limit = 5)).status)
            listOf("x", "!!!", cursor.dropLast(6), cursor + "AAAA", "A".repeat(500), java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("pirate".toByteArray())).forEach { bad ->
                val r = client.get(token, itemsPath("movie", latest, after = bad, limit = 5))
                assertEquals("curseur « ${bad.take(20)} »", HttpStatusCode.BadRequest, r.status)
                assertEquals("""{"error":"invalid_cursor"}""", r.bodyAsText())
            }
            assertEquals("curseur d'un autre groupe", HttpStatusCode.BadRequest, client.get(token, itemsPath("movie", topRated, after = cursor, limit = 5)).status)
            assertEquals("curseur d'une autre limite d'ordre", HttpStatusCode.BadRequest, client.get(token, itemsPath("movie", latest, order = "source", after = cursor, limit = 5)).status)
            val otherFilter = groups.first { it.id.key == latest }.filters.first().id
            assertEquals("curseur d'une autre liste filtrée", HttpStatusCode.BadRequest, client.get(token, itemsPath("movie", latest, listOf(otherFilter), after = cursor, limit = 5)).status)
        }
    }

    @Test
    fun `an account sees only its own copy, anonymous and suspended get nothing, no subscription is a 404`() {
        val w = world()
        val a = w.env.activeAccount("a@example.invalid")
        val b = w.env.activeAccount("b@example.invalid")
        val lonely = w.env.activeAccount("seul@example.invalid")
        provider.text("get_vod_categories", categoriesJson(movieCategories))
        provider.answer("get_vod_streams") {
            val first = request.queryParameters["username"] == FakeXtream.USER
            respondText(movieJson(if (first) items(5, movieCategories) else items(8, movieCategories, offset = 500)), io.ktor.http.ContentType.Application.Json)
        }
        w.env.subscribe(a)
        w.env.subscribe(b, user = "fixture_user_2")
        val tokenA = session(w, "a@example.invalid")
        val tokenB = session(w, "b@example.invalid")
        val tokenLonely = session(w, "seul@example.invalid")
        serve(w) {
            assertEquals(5, client.walk(tokenA, "movie", "movies-latest", limit = 100).size)
            assertEquals(8, client.walk(tokenB, "movie", "movies-latest", limit = 100).size)
            assertEquals(HttpStatusCode.Unauthorized, client.get(null, "/api/me/browse/movie").status)
            assertEquals(HttpStatusCode.Unauthorized, client.get("jeton_inconnu", itemsPath("movie", "movies-latest")).status)
            assertEquals(HttpStatusCode.NotFound, client.get(tokenLonely, "/api/me/browse/movie").status)
            assertEquals(HttpStatusCode.NotFound, client.get(tokenLonely, itemsPath("movie", "movies-latest")).status)
            runBlocking { w.env.auth.decide(a, AccountStatus.SUSPENDED) }
            assertEquals(HttpStatusCode.Unauthorized, client.get(tokenA, "/api/me/browse/movie").status)
            assertEquals(HttpStatusCode.Unauthorized, client.get(tokenA, itemsPath("movie", "movies-latest")).status)
            assertNotNull(lonely)
        }
    }

    @Test
    fun `an item carries the raw title, the displayed title, an image reference and the container, never an address, no year`() {
        val w = world()
        val id = w.env.activeAccount("ami@example.invalid")
        feed(w, listOf(Item("1", "AR | École", "1", 1_700_000_000, "8", null, 0), Item("2", "Sans image", "1", null, null, null, 1)), emptyList(), emptyList())
        provider.movies("""[{"stream_id":1,"name":"AR | École","stream_icon":"http://example.invalid:${fake.port}/pics/1.jpg","category_id":"1","container_extension":"mkv","added":"1700000000"},{"stream_id":2,"name":"Sans image","category_id":"1"}]""")
        w.env.subscribe(id)
        val token = session(w, "ami@example.invalid")
        serve(w) {
            val structure = client.get(token, "/api/me/browse/movie").bodyAsText()
            val body = client.get(token, itemsPath("movie", "movies-latest")).bodyAsText()
            val items = Json.parseToJsonElement(body).jsonObject["items"]!!.jsonArray.map { it.jsonObject }
            val byId = items.associateBy { it["id"]!!.jsonPrimitive.content }
            val school = byId.getValue("1")
            assertEquals("AR | École", school["title"]!!.jsonPrimitive.content)
            assertEquals("École", school["displayTitle"]!!.jsonPrimitive.content)
            assertEquals(listOf("AR"), school["badges"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertEquals(fr.swisaif.tayef.server.images.ImageRef.of(CatalogSection.MOVIE, "1"), school["image"]!!.jsonPrimitive.content)
            assertEquals("mkv", school["extension"]!!.jsonPrimitive.content)
            assertEquals("movie", school["type"]!!.jsonPrimitive.content)
            assertEquals(JsonPrimitive(null as String?), byId.getValue("2")["image"])
            assertEquals(JsonPrimitive(null as String?), byId.getValue("2")["extension"])
            assertEquals("aucune année : la liste du fournisseur n'en donne pas", emptySet<String>(), school.keys.intersect(setOf("year", "added", "addedAt", "date")))
            val all = structure + body
            assertFalse(all, listOf("example.invalid", "pics", "http", FakeXtream.USER, FakeXtream.PASSWORD, "stream_icon").any { all.contains(it) })
            assertTrue(school is JsonObject && JsonArray(listOf()) is JsonArray)
        }
    }

    @Test
    fun `an empty catalogue has no group, and a group never has zero items`() {
        val w = world()
        val id = w.env.activeAccount("ami@example.invalid")
        provider.categories(2)
        w.env.subscribe(id)
        val token = session(w, "ami@example.invalid")
        serve(w) {
            listOf("live", "movie", "series").forEach { t ->
                val groups = Json.parseToJsonElement(client.get(token, "/api/me/browse/$t").bodyAsText()).jsonObject["groups"]!!.jsonArray
                assertTrue("$t sans contenu, sans groupe : $groups", groups.isEmpty())
            }
            assertEquals(HttpStatusCode.NotFound, client.get(token, itemsPath("movie", "movies-latest")).status)
        }
        assertNull(null)
    }
}
