package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.domain.catalog.BrowseFamily
import fr.swisaif.tayef.domain.catalog.BrowseQueries
import fr.swisaif.tayef.domain.catalog.BrowseSelection
import fr.swisaif.tayef.domain.catalog.CatalogLayoutBuilder
import fr.swisaif.tayef.domain.catalog.ChannelVariants
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.catalog.DisplayTitle
import fr.swisaif.tayef.domain.catalog.GroupSpec
import fr.swisaif.tayef.domain.catalog.MovieRating
import fr.swisaif.tayef.domain.catalog.SectionLayout
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.catalog.TitleVersions
import fr.swisaif.tayef.server.auth.AccountStatus
import fr.swisaif.tayef.server.images.ImageRef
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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

/**
 * Ticket #210 (ADR-151-10) : variantes et langue, comme la box. L'oracle est **le code de la box**, jamais la base du serveur :
 * `DerivedColumns.compute` (colonnes calculées) et la boucle de `RoomCatalogStore.putItems` (entrée principale d'un groupe) sont
 * recopiés ici ; les règles de lecture sont celles relevées dans l'ADR (liste, nombres par catégorie, « mieux notés », rattrapage,
 * recherche), écarts internes de la box compris.
 */
class CatalogVariantsTest {

    private val fake = FakeXtream()
    private val provider = Provider(fake)
    private val origin = "https://example.invalid"
    private val password = "fixture_account_password_not_real"

    @After
    fun stop() = fake.close()

    // ------------------------------------------------------------------------------------------------ Données du test

    /** [rating] : note de la source ; [archive] : jours de rattrapage annoncés. L'identifiant est celui du rang : 1000 + position. */
    private class T(val position: Int, val title: String, val category: String?, val rating: String? = null, val archive: Int? = null) {
        val id: String get() = (1000 + position).toString()
    }

    private val categories = listOf(Category("1", "Catégorie un"), Category("2", "Catégorie deux"), Category("3", "Catégorie trois"))

    private fun titles(vararg rows: Triple<String, String?, String?>): List<T> = rows.mapIndexed { n, (title, category, rating) -> T(n, title, category, rating) }

    /**
     * Films : versions en plusieurs langues d'un même titre, une langue principale qui passe avant une autre, deux langues
     * masquées entre elles, même titre dans deux catégories, titre sans langue, groupe sans catégorie, qualité en plus.
     */
    private val movies = titles(
        Triple("FR - Avatar", "1", "8"), // 0 : principale du groupe « avatar » de la catégorie 1
        Triple("EN - Avatar", "1", "8"), // 1 : même groupe, plus tard : pas affichée
        Triple("TR - Avatar", "1", "9"), // 2 : même groupe, langue masquée
        Triple("TR - Inception", "1", null), // 3 : d'abord principale…
        Triple("AR - Inception", "1", null), // 4 : …puis une langue principale la remplace
        Triple("TR - Matrix", "1", null), // 5 : deux langues masquées : la première reste la principale…
        Triple("DE - Matrix", "1", null), // 6 : …mais toutes deux sont masquées par le réglage
        Triple("FR - Avatar", "2", null), // 7 : autre catégorie : son propre groupe
        Triple("Avatar", "1", "7"), // 8 : sans langue : jamais regroupé, toujours affiché
        Triple("FR - Heat", null, null), // 9 : groupe sans catégorie
        Triple("EN - Heat", null, null), // 10 : même groupe sans catégorie
        Triple("FR - Heat", "1", null), // 11 : même titre, catégorie 1 : son propre groupe
        Triple("FR - Avatar 4K", "1", null), // 12 : même clé que 0 (la qualité est retirée) : à égalité de rang, la première reste
        Triple("TR - Solo", "2", null), // 13 : seul de son groupe, langue masquée
        Triple("Sans étiquette", "2", "6"), // 14 : sans langue
    )

    private val series = titles(
        Triple("EN - Dark", "1", "9"), // 0
        Triple("FR - Dark", "1", "9"), // 1 : même rang que 0 : 0 reste
        Triple("DE - Dark", "1", null), // 2
        Triple("DE - Babel", "2", null), // 3 : seule, langue masquée
        Triple("AR - Babel", "2", null), // 4 : langue principale : remplace 3
        Triple("Lost", "3", null), // 5
    )

    /** Chaînes : variantes de qualité d'une même chaîne, une chaîne sans catégorie, un nom qui se réduit à un qualificatif. */
    private val live = listOf(
        T(0, "beIN Sports 1", "1", archive = 3), // 0 : principale
        T(1, "beIN Sports 1 HD", "1", archive = 3), // 1 : variante
        T(2, "beIN Sports 1 FHD", "1"), // 2 : variante
        T(3, "beIN Sports 2", "1"), // 3 : autre chaîne
        T(4, "beIN Sports 1", "2"), // 4 : autre catégorie : son propre groupe (avec la 12)
        T(5, "TF1", "2"), // 5 : principale de son groupe, sans rattrapage
        T(6, "TF1 HD", "2", archive = 3), // 6 : variante, seule à annoncer un rattrapage
        T(7, "HD", "1"), // 7 : réduit à un qualificatif : jamais regroupé
        T(8, "FR - Canal", "3"), // 8 : une étiquette de langue ne filtre ni ne regroupe le Direct
        T(9, "FR - Canal HD", "3"), // 9
        T(10, "Arte", null), // 10 : groupe sans catégorie
        T(11, "Arte HD", null), // 11
        T(12, "beIN Sports 1 HD", "2"), // 12 : variante de la 4 dans la catégorie 2 : un groupe de deux, distinct de celui de la catégorie 1
    )

    private fun categoriesJson(list: List<Category>) = list.joinToString(",", "[", "]") { """{"category_id":"${it.id}","category_name":"${it.name}","parent_id":0}""" }

    private fun body(list: List<T>, idKey: String, imageKey: String, extra: (T) -> String) = list.joinToString(",", "[", "]") {
        val parts = mutableListOf("\"$idKey\":${it.id}", "\"name\":\"${it.title}\"", "\"$imageKey\":\"http://example.invalid:${fake.port}/pics/${it.id}.jpg\"")
        it.category?.let { c -> parts += "\"category_id\":\"$c\"" }
        extra(it).takeIf { e -> e.isNotEmpty() }?.let { e -> parts += e }
        "{" + parts.joinToString(",") + "}"
    }

    private fun moviesJson(list: List<T>) = body(list, "stream_id", "stream_icon") { it.rating?.let { r -> "\"rating\":\"$r\"" } ?: "" }
    private fun seriesJson(list: List<T>) = body(list, "series_id", "cover") { it.rating?.let { r -> "\"rating\":\"$r\"" } ?: "" }
    private fun liveJson(list: List<T>) = body(list, "stream_id", "stream_icon") { it.archive?.let { "\"tv_archive\":1,\"tv_archive_duration\":\"3\"" } ?: "" }

    // ------------------------------------------------------------------------------------------ Oracle : le code de la box

    private class Derived(val language: String?, val variantKey: String?, val rank: Int)

    /** `DerivedColumns.compute` + `rank` de la box. */
    private fun derived(type: ContentType, title: String): Derived {
        val normalized = SearchTextNormalizer.normalize(title)
        if (type == ContentType.LIVE) return Derived(null, ChannelVariants.keyOfNormalized(normalized), 0)
        val language = ContentLanguage.of(title)
        return Derived(language, TitleVersions.keyOf(title, language), TitleVersions.rankOf(language))
    }

    /** La boucle de `RoomCatalogStore.putItems` : entrée principale de chaque groupe (même catégorie, même clé), première de plus petit rang. */
    private fun primaries(type: ContentType, list: List<T>): Set<String> {
        class Group(var primaryId: String, var rank: Int)
        val groups = HashMap<String, Group>()
        val demoted = HashSet<String>()
        val notPrimary = HashSet<String>()
        for (item in list) {
            val d = derived(type, item.title)
            val key = d.variantKey ?: continue
            val groupKey = (item.category ?: "\u0001none") + '\u0000' + key
            val group = groups[groupKey]
            if (group == null) {
                groups[groupKey] = Group(item.id, d.rank)
            } else if (d.rank < group.rank) {
                demoted += group.primaryId
                group.primaryId = item.id
                group.rank = d.rank
            } else {
                notPrimary += item.id
            }
        }
        return list.map { it.id }.filter { it !in notPrimary && it !in demoted }.toSet()
    }

    private fun shownLanguage(type: ContentType, item: T): Boolean {
        if (type == ContentType.LIVE) return true
        val language = derived(type, item.title).language
        return language == null || language in ContentLanguage.MAIN
    }

    private fun counts(list: List<T>): Map<String?, Int> = list.groupingBy { it.category }.eachCount()

    /** Ce que la box compte pour construire les groupes (`countsByCategory`, `ratedMovieCount`, `catchUpCounts`). */
    private fun layout(type: ContentType, list: List<T>): SectionLayout {
        val primary = primaries(type, list)
        val perCategory = if (type == ContentType.LIVE) counts(list) else counts(list.filter { it.id in primary && shownLanguage(type, it) })
        return CatalogLayoutBuilder.build(
            type, categories, perCategory,
            ratedCount = if (type == ContentType.MOVIE) list.count { MovieRating.score(it.rating) != null && shownLanguage(type, it) } else 0,
            catchUpCounts = if (type == ContentType.LIVE) counts(list.filter { it.archive != null }) else emptyMap(),
        )
    }

    private fun shortcuts(type: ContentType, list: List<T>): List<GroupSpec> =
        BrowseQueries.shortcuts(BrowseFamily.of(type), mapOf(type to layout(type, list))).mapNotNull { it.spec }

    /** Liste attendue d'un groupe : requête de `shared`, regroupement (sauf « Replay ») et langues de la box, tri de la box. */
    private fun expected(type: ContentType, spec: GroupSpec, list: List<T>): List<String> {
        val query = BrowseQueries.query("s", BrowseSelection(group = spec.id), spec, emptySet(), null)!!
        val primary = primaries(type, list)
        fun accepts(item: T) = when (val scope = query.categories) {
            CategoryScope.All -> true
            is CategoryScope.Only -> item.category != null && item.category in scope.ids
            is CategoryScope.AllExcept -> item.category == null || item.category !in scope.ids
        } && (!query.ratedOnly || MovieRating.score(item.rating) != null) && (!query.catchUpOnly || item.archive != null) &&
            (!query.collapseVariants || item.id in primary) && shownLanguage(type, item)
        val comparator: Comparator<T> = when {
            type == ContentType.LIVE || query.order == ItemOrder.SOURCE -> compareBy { it.position }
            query.order == ItemOrder.RATING -> compareByDescending<T> { MovieRating.score(it.rating) ?: -1.0 }.thenBy { it.position }
            else -> compareBy { it.position } // aucune date dans ces données : l'ordre « récent » retombe sur la source
        }
        val priority = compareBy<T> { if (it.category != null && it.category in query.priorityCategoryIds) 0 else 1 }
        return list.filter(::accepts).sortedWith(priority.then(comparator)).map { it.id }
    }

    /** `CatalogDao.variants` de la box : même type, même catégorie (la vide aussi), même clé, l'élément compris, par position puis identifiant. */
    private fun groupOf(type: ContentType, list: List<T>, item: T): List<T> {
        val key = derived(type, item.title).variantKey ?: return emptyList()
        return list.filter { it.category == item.category && derived(type, it.title).variantKey == key }.sortedWith(compareBy({ it.position }, { it.id }))
    }

    /** `XtreamRepository.titleVersions` / `channelVariants` : les langues affichées sont filtrées **après coup** (films et séries), jamais le Direct. */
    private fun versionsOf(type: ContentType, list: List<T>, item: T): List<T> = groupOf(type, list, item).filter { shownLanguage(type, it) }

    /** `RECOUNT_VARIANTS` de la box, pour le Direct : toutes les entrées du groupe sur l'entrée affichée (si plus d'une), 1 ailleurs. */
    private fun variantCount(list: List<T>, item: T): Int {
        if (item.id !in primaries(ContentType.LIVE, list)) return 1
        return groupOf(ContentType.LIVE, list, item).size.coerceAtLeast(1)
    }

    /** Le libellé de `VersionChoice.of` (films, séries) ; le nom d'origine pour le Direct (`VariantsDialog`). */
    private fun labelOf(type: ContentType, item: T): String =
        if (type == ContentType.LIVE) item.title else TitleVersions.label(item.title) ?: DisplayTitle.of(item.title).text

    // ------------------------------------------------------------------------------------------------ Environnement

    private inner class World(val env: CatalogTestEnv, val browse: BrowseService, val search: SearchService, val variants: VariantsService) {
        /** Compte actif avec abonnement, créé à la première demande. */
        val token: String by lazy {
            val id = env.activeAccount("ami@example.invalid")
            env.subscribe(id)
            (runBlocking { env.auth.login("ami@example.invalid", password) } as LoginResult.Success).token
        }
    }

    private fun world(batchSize: Int = 500): World {
        val env = CatalogTestEnv(fake, batchSize = batchSize)
        return World(env, BrowseService(CatalogStore(env.dataSource), BrowseStore(env.dataSource)), SearchService(CatalogStore(env.dataSource)), VariantsService(CatalogStore(env.dataSource)))
    }

    private fun feed(m: List<T> = movies, s: List<T> = series, l: List<T> = live) {
        provider.text("get_vod_categories", categoriesJson(categories))
        provider.text("get_series_categories", categoriesJson(categories))
        provider.text("get_live_categories", categoriesJson(categories))
        provider.movies(moviesJson(m))
        provider.series(seriesJson(s))
        provider.live(liveJson(l))
    }

    private fun serve(
        w: World,
        browse: BrowseService = w.browse,
        search: SearchService = w.search,
        variants: VariantsService = w.variants,
        block: suspend ApplicationTestBuilder.(String) -> Unit,
    ) {
        val token = w.token
        testApplication {
            application { tayefModule(w.env.dataSource, w.env.auth, origin, w.env.subscriptions, w.env.catalog, browse = browse, search = search, variants = variants) }
            block(token)
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun HttpClient.get(token: String, path: String): HttpResponse = get(path) { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$token") }

    private suspend fun HttpClient.walk(token: String, type: String, group: String, limit: Int): List<String> {
        val ids = ArrayList<String>()
        var after: String? = null
        var pages = 0
        do {
            val response = get(token, "/api/me/browse/$type/items?group=${enc(group)}&limit=$limit" + (after?.let { "&after=${enc(it)}" } ?: ""))
            assertEquals("$type/$group", HttpStatusCode.OK, response.status)
            val json = Json.parseToJsonElement(response.bodyAsText()).jsonObject
            ids += json["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            after = json["next"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            assertTrue("boucle de pages", ++pages < 500)
        } while (after != null)
        assertEquals("aucun doublon dans $type/$group", ids.size, ids.toSet().size)
        return ids
    }

    private suspend fun HttpClient.search(token: String, type: String, q: String): List<String> {
        val response = get(token, "/api/me/search?type=$type&q=${enc(q)}&limit=50")
        assertEquals(HttpStatusCode.OK, response.status)
        return Json.parseToJsonElement(response.bodyAsText()).jsonObject["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
    }

    private suspend fun HttpClient.variants(token: String, type: String, id: String): JsonObject {
        val response = get(token, "/api/me/variants/$type/${enc(id)}")
        assertEquals("$type/$id", HttpStatusCode.OK, response.status)
        return Json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    private fun JsonObject.items() = this["items"]!!.jsonArray.map { it.jsonObject }

    /** Les éléments (objets) d'une liste de navigation : toutes les pages, bout à bout. */
    private suspend fun HttpClient.walkItems(token: String, type: String, group: String): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        var after: String? = null
        do {
            val json = Json.parseToJsonElement(get(token, "/api/me/browse/$type/items?group=${enc(group)}&limit=100" + (after?.let { "&after=${enc(it)}" } ?: "")).bodyAsText()).jsonObject
            out += json.items()
            after = json["next"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        } while (after != null)
        return out
    }

    private fun ids(vararg positions: Int) = positions.map { (1000 + it).toString() }

    // ------------------------------------------------------------------------------------------------------- Tests

    @Test
    fun `the oracle itself picks the displayed entry of each group like the box does - checked by hand`() {
        // Garde-fou de l'oracle : sans lui, un oracle faux validerait un serveur faux.
        assertEquals(ids(0, 4, 5, 7, 8, 9, 11, 13, 14).toSet(), primaries(ContentType.MOVIE, movies))
        assertEquals(ids(0, 4, 5).toSet(), primaries(ContentType.SERIES, series))
        assertEquals(ids(0, 3, 4, 5, 7, 8, 10).toSet(), primaries(ContentType.LIVE, live))
    }

    @Test
    fun `lists show one entry per group and only the shown languages - films and series`() {
        val w = world()
        feed()
        serve(w) { token ->
            // Films : les langues masquées (TR, DE) disparaissent même si elles étaient « principales » de leur groupe.
            val all = client.walk(token, "movie", "movies-latest", 100)
            assertEquals(ids(0, 4, 7, 8, 9, 11, 14), all)
            val seriesAll = client.walk(token, "series", "series", 100)
            assertEquals(ids(0, 4, 5), seriesAll)
        }
    }

    @Test
    fun `every group of every section, page by page, is the expected list - same as the box`() {
        val w = world()
        feed()
        serve(w) { token ->
            var checked = 0
            listOf(ContentType.MOVIE to movies, ContentType.SERIES to series, ContentType.LIVE to live).forEach { (type, list) ->
                shortcuts(type, list).forEach { spec ->
                    listOf(1, 3, 100).forEach { limit ->
                        assertEquals("${spec.id.key} limit=$limit", expected(type, spec, list), client.walk(token, type.name.lowercase(), spec.id.key, limit))
                    }
                    checked++
                }
            }
            assertTrue("groupes vérifiés : $checked", checked >= 5)
        }
    }

    @Test
    fun `counts of groups and filters are the box's, including its own inconsistencies`() {
        val w = world()
        feed()
        serve(w) { token ->
            listOf(ContentType.MOVIE to movies, ContentType.SERIES to series, ContentType.LIVE to live).forEach { (type, list) ->
                val api = type.name.lowercase()
                val groups = Json.parseToJsonElement(client.get(token, "/api/me/browse/$api").bodyAsText()).jsonObject["groups"]!!.jsonArray.map { it.jsonObject }
                val wanted = shortcuts(type, list)
                assertEquals("groupes de $api", wanted.map { it.id.key }, groups.map { it["id"]!!.jsonPrimitive.content })
                assertEquals("effectifs de $api", wanted.map { it.itemCount }, groups.map { it["itemCount"]!!.jsonPrimitive.content.toInt() })
                groups.zip(wanted).forEach { (g, spec) ->
                    assertEquals("effectifs des filtres de ${spec.id.key}", spec.filters.map { it.itemCount }, g["filters"]!!.jsonArray.map { it.jsonObject["itemCount"]!!.jsonPrimitive.content.toInt() })
                }
            }
            suspend fun count(api: String, key: String) = Json.parseToJsonElement(client.get(token, "/api/me/browse/$api").bodyAsText()).jsonObject["groups"]!!.jsonArray
                .map { it.jsonObject }.first { it["id"]!!.jsonPrimitive.content == key }["itemCount"]!!.jsonPrimitive.content.toInt()
            // Films : sept entrées affichées (une par groupe, langues principales ou inconnue).
            assertEquals(7, count("movie", "movies-latest"))
            // « Mieux notés » : notés dans les langues affichées, **toutes les versions** comptent (FR, EN, sans langue, sans étiquette) mais la liste n'en montre qu'une par groupe.
            assertEquals(4, count("movie", "movies-top-rated"))
            assertEquals(ids(0, 8, 14), client.walk(token, "movie", "movies-top-rated", 100))
            // Direct : le nombre par catégorie compte **toutes** les chaînes (13), la liste n'en montre qu'une par groupe (7).
            assertEquals(13, count("live", "live-all"))
            assertEquals(ids(0, 3, 4, 5, 7, 8, 10), client.walk(token, "live", "live-all", 100))
            // Rattrapage : chaque chaîne qui annonce une archive (sans regroupement des variantes).
            assertEquals(3, count("live", "live-replay"))
            assertEquals("chaque chaîne qui annonce une archive, même quand sa principale n'en annonce pas (6 : « TF1 HD »)", ids(0, 1, 6), client.walk(token, "live", "live-replay", 100))
        }
    }

    @Test
    fun `search shows one entry per group - in the Live too - and only the shown languages`() {
        val w = world()
        feed()
        serve(w) { token ->
            assertEquals("titre exact d'abord (« Avatar »), puis l'ordre du fournisseur ; ni EN, ni TR, ni la version 4K", ids(8, 0, 7), client.search(token, "movie", "avatar"))
            assertEquals("une seule chaîne par groupe : la variante HD est masquée", ids(0, 4), client.search(token, "live", "bein sports 1"))
            assertEquals("l'étiquette « FR » ne retire rien au Direct, la variante HD est masquée", ids(8), client.search(token, "live", "canal"))
            assertEquals("langue masquée : introuvable", emptyList<String>(), client.search(token, "movie", "matrix"))
            assertEquals(ids(4), client.search(token, "movie", "inception"))
            assertEquals(ids(0), client.search(token, "series", "dark"))
            assertEquals("la version arabe remplace l'allemande, masquée", ids(4), client.search(token, "series", "babel"))
        }
    }

    @Test
    fun `the displayed entry does not depend on the write batch size`() {
        // Une version en langue principale arrivée dans un lot **plus tard** remplace l'entrée affichée d'un lot déjà écrit.
        val w = world(batchSize = 2)
        feed()
        serve(w) { token ->
            assertEquals(ids(0, 4, 7, 8, 9, 11, 14), client.walk(token, "movie", "movies-latest", 100))
            assertEquals(ids(0, 3, 4, 5, 7, 8, 10), client.walk(token, "live", "live-all", 100))
        }
    }

    @Test
    fun `showing every language shows the hidden versions, and a cursor does not cross visibilities`() {
        val w = world()
        feed()
        val everyLanguage = BrowseService(CatalogStore(w.env.dataSource), BrowseStore(w.env.dataSource), languages = null)
        val everyLanguageSearch = SearchService(CatalogStore(w.env.dataSource), languages = null)
        var cursor = ""
        serve(w) { token ->
            val first = Json.parseToJsonElement(client.get(token, "/api/me/browse/movie/items?group=movies-latest&limit=2").bodyAsText()).jsonObject
            cursor = first["next"]!!.jsonPrimitive.content
            // Même liste : le curseur sert ; autre section : refusé.
            assertEquals(HttpStatusCode.OK, client.get(token, "/api/me/browse/movie/items?group=movies-latest&limit=2&after=${enc(cursor)}").status)
            assertEquals(HttpStatusCode.BadRequest, client.get(token, "/api/me/browse/series/items?group=series&limit=2&after=${enc(cursor)}").status)
        }
        serve(w, browse = everyLanguage, search = everyLanguageSearch) { token ->
            // Toutes les langues : les entrées affichées des groupes, y compris « TR - Matrix » et « TR - Solo » (une par groupe, jamais plus).
            assertEquals(ids(0, 4, 5, 7, 8, 9, 11, 13, 14), client.walk(token, "movie", "movies-latest", 100))
            assertEquals(ids(5), client.search(token, "movie", "matrix"))
            // Le curseur d'une liste dans les langues affichées ne sert pas pour la même liste dans toutes les langues.
            assertEquals(HttpStatusCode.BadRequest, client.get(token, "/api/me/browse/movie/items?group=movies-latest&limit=2&after=${enc(cursor)}").status)
        }
    }

    @Test
    fun `an item repeated in the answer keeps its last language and key`() {
        // Le doublon réécrit la ligne (ON CONFLICT DO UPDATE) : langue et clé doivent suivre.
        val w = world()
        val repeated = listOf(
            T(0, "TR - Dup", "1"), T(1, "FR - Autre", "1"), T(0, "FR - Dup", "1"), // la langue passe de masquée (tr) à affichée (fr)
            T(10, "EN - Vieux", "1"), T(11, "FR - Vieux", "1"), T(10, "AR - Neuf", "1"), // la clé passe de « vieux » à « neuf »
        )
        feed(m = repeated)
        serve(w) { token ->
            assertEquals("langue mise à jour : « FR - Dup » est affichée", ids(0), client.search(token, "movie", "dup"))
            assertEquals(ids(1), client.search(token, "movie", "autre"))
            assertEquals("clé mise à jour : « AR - Neuf » ne reste pas dans le groupe « vieux »", ids(10), client.search(token, "movie", "neuf"))
            assertEquals(ids(11), client.search(token, "movie", "vieux"))
        }
    }

    @Test
    fun `the variants route gives the box's group for every item of every section`() {
        val w = world()
        feed()
        serve(w) { token ->
            var nonEmpty = 0
            listOf(ContentType.MOVIE to movies, ContentType.SERIES to series, ContentType.LIVE to live).forEach { (type, list) ->
                val api = type.name.lowercase()
                list.forEach { item ->
                    val expected = versionsOf(type, list, item)
                    val answer = client.variants(token, api, item.id).items()
                    assertEquals("$api/${item.title}", expected.map { it.id }, answer.map { it["id"]!!.jsonPrimitive.content })
                    assertEquals("libellés de $api/${item.title}", expected.map { labelOf(type, it) }, answer.map { it["label"]!!.jsonPrimitive.content })
                    if (expected.isNotEmpty()) nonEmpty++
                }
            }
            assertTrue("groupes non vides vérifiés : $nonEmpty", nonEmpty >= 20)
            // Contrôles à la main de l'oracle : la version masquée (TR) n'est pas proposée, la qualité ne sépare pas deux versions.
            assertEquals(ids(0, 1, 12), client.variants(token, "movie", "1000").items().map { it["id"]!!.jsonPrimitive.content })
            assertEquals("l'élément demandé en fait partie, même celui qui n'est pas affiché", ids(0, 1, 12), client.variants(token, "movie", "1001").items().map { it["id"]!!.jsonPrimitive.content })
            assertEquals("une version en langue masquée perd sa propre liste, comme sur la box", ids(0, 1, 12), client.variants(token, "movie", "1002").items().map { it["id"]!!.jsonPrimitive.content })
            assertEquals("sans clé : liste vide", emptyList<JsonObject>(), client.variants(token, "movie", "1008").items())
            assertEquals("même titre dans une autre catégorie : un autre groupe", ids(7), client.variants(token, "movie", "1007").items().map { it["id"]!!.jsonPrimitive.content })
            assertEquals("catégorie vide : son propre groupe", ids(9, 10), client.variants(token, "movie", "1010").items().map { it["id"]!!.jsonPrimitive.content })
            assertEquals(listOf("beIN Sports 1", "beIN Sports 1 HD", "beIN Sports 1 FHD"), client.variants(token, "live", "1002").items().map { it["label"]!!.jsonPrimitive.content })
            assertEquals("le Direct n'est pas filtré par langue", ids(8, 9), client.variants(token, "live", "1009").items().map { it["id"]!!.jsonPrimitive.content })
        }
    }

    @Test
    fun `a variant answer holds no provider address, only references`() {
        val w = world()
        feed()
        serve(w) { token ->
            val text = client.get(token, "/api/me/variants/live/1000").bodyAsText()
            assertTrue(text, "example.invalid" !in text && "http://" !in text && "https://" !in text && FakeXtream.USER !in text && FakeXtream.PASSWORD !in text)
            val first = client.variants(token, "live", "1000").items().first()
            assertEquals("une référence du relais d'images, jamais l'adresse", ImageRef.of(CatalogSection.LIVE, "1000"), first["image"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun `unknown, malformed and foreign requests get a neutral answer, an account sees only its own group`() {
        val w = world()
        val a = w.env.activeAccount("a@example.invalid")
        val b = w.env.activeAccount("b@example.invalid")
        val lonely = w.env.activeAccount("seul@example.invalid")
        provider.text("get_vod_categories", categoriesJson(categories))
        provider.text("get_series_categories", categoriesJson(categories))
        provider.text("get_live_categories", categoriesJson(categories))
        provider.series("[]")
        provider.live("[]")
        provider.answer("get_vod_streams") {
            val first = request.queryParameters["username"] == FakeXtream.USER
            val list = if (first) listOf(T(0, "FR - Avatar", "1"), T(1, "EN - Avatar", "1"))
            else listOf(T(0, "FR - Zorro", "1"), T(1, "EN - Zorro", "1"), T(2, "TR - Zorro", "1"))
            respondText(moviesJson(list), io.ktor.http.ContentType.Application.Json)
        }
        w.env.subscribe(a)
        w.env.subscribe(b, user = "fixture_user_2")
        fun login(email: String) = (runBlocking { w.env.auth.login(email, password) } as LoginResult.Success).token
        val tokenA = login("a@example.invalid")
        val tokenB = login("b@example.invalid")
        val tokenLonely = login("seul@example.invalid")
        testApplication {
            application { tayefModule(w.env.dataSource, w.env.auth, origin, w.env.subscriptions, w.env.catalog, variants = w.variants) }
            assertEquals(listOf("FR - Avatar", "EN - Avatar"), client.variants(tokenA, "movie", "1000").items().map { it["title"]!!.jsonPrimitive.content })
            assertEquals(listOf("FR - Zorro", "EN - Zorro"), client.variants(tokenB, "movie", "1000").items().map { it["title"]!!.jsonPrimitive.content })
            assertEquals("l'élément d'un autre compte n'existe pas ici", HttpStatusCode.NotFound, client.get(tokenA, "/api/me/variants/movie/1002").status)
            assertEquals(HttpStatusCode.OK, client.get(tokenB, "/api/me/variants/movie/1002").status)
            assertEquals("""{"error":"not_found"}""", client.get(tokenA, "/api/me/variants/movie/1002").bodyAsText())
            assertEquals(HttpStatusCode.Unauthorized, client.get("jeton_inconnu", "/api/me/variants/movie/1000").status)
            assertEquals("""{"error":"no_subscription"}""", client.get(tokenLonely, "/api/me/variants/movie/1000").bodyAsText())
            assertEquals(HttpStatusCode.NotFound, client.get(tokenLonely, "/api/me/variants/movie/1000").status)
            assertEquals(HttpStatusCode.NotFound, client.get(tokenA, "/api/me/variants/tout/1000").status)
            assertEquals(HttpStatusCode.BadRequest, client.get(tokenA, "/api/me/variants/movie/${"9".repeat(65)}").status)
            assertEquals("l'identifiant demandé n'est jamais répété", """{"error":"invalid_variants"}""", client.get(tokenA, "/api/me/variants/movie/${"9".repeat(65)}").bodyAsText())
            listOf("%27%20OR%201=1", "..%2F1000", "%00").forEach { odd -> assertEquals(odd, HttpStatusCode.NotFound, client.get(tokenA, "/api/me/variants/movie/$odd").status) }
            runBlocking { w.env.auth.decide(a, AccountStatus.SUSPENDED) }
            assertEquals(HttpStatusCode.Unauthorized, client.get(tokenA, "/api/me/variants/movie/1000").status)
        }
    }

    @Test
    fun `the count of variants is written for the Direct only, on the displayed entry, as the box counts it`() {
        val w = world()
        feed()
        serve(w) { token ->
            fun counts(list: List<JsonObject>) = list.associate { it["id"]!!.jsonPrimitive.content to it["variantCount"]?.takeIf { v -> v !is JsonNull }?.jsonPrimitive?.content?.toInt() }
            val all = counts(client.walkItems(token, "live", "live-all"))
            assertEquals(ids(0, 3, 4, 5, 7, 8, 10).toSet(), all.keys)
            all.forEach { (id, n) -> assertEquals("chaîne $id", variantCount(live, live.first { it.id == id }), n) }
            assertEquals(3, all["1000"])
            assertEquals(2, all["1005"])
            assertEquals("le groupe de la catégorie 2 ne se mélange pas à celui de la catégorie 1", 2, all["1004"])
            // Replay : les variantes qui annoncent une archive sans être l'entrée affichée n'ont pas de bouton « Versions ».
            val replay = counts(client.walkItems(token, "live", "live-replay"))
            assertEquals(mapOf("1000" to 3, "1001" to 1, "1006" to 1), replay)
            // Recherche : même nombre.
            val hits = client.get(token, "/api/me/search?type=live&q=${enc("bein sports 1")}&limit=50").bodyAsText().let { Json.parseToJsonElement(it).jsonObject.items() }
            assertEquals(mapOf("1000" to 3, "1004" to 2), counts(hits))
            // Films et séries : pas de nombre (leurs versions se demandent à l'ouverture de la fiche).
            assertTrue(counts(client.walkItems(token, "movie", "movies-latest")).values.all { it == null })
            assertTrue(counts(client.walkItems(token, "series", "series")).values.all { it == null })
        }
    }

    @Test
    fun `the group is found through its index, not by reading the whole section`() {
        val w = world()
        feed()
        w.token
        val plan = w.env.dataSource.connection.use { c ->
            c.createStatement().use { st ->
                st.execute("SET enable_seqscan = off")
                st.executeQuery("EXPLAIN SELECT stream_id FROM vod_stream WHERE source_id = 'x' AND variant_key = 'avatar' AND variant_key IS NOT NULL AND category_id IS NOT DISTINCT FROM '1' ORDER BY position, stream_id").use { rs ->
                    buildString { while (rs.next()) appendLine(rs.getString(1)) }
                }
            }
        }
        assertTrue(plan, "vod_stream_variants" in plan)
    }

    @Test
    fun `a huge group is capped at one hundred entries, in the provider's order`() {
        // Écart documenté avec la box (sans plafond) : une source qui répète un même titre des milliers de fois ne produit pas une réponse de cette taille.
        val w = world()
        val many = (0 until 130).map { T(it, "FR - Cap", "1") }
        feed(m = many)
        serve(w) { token ->
            val answer = client.variants(token, "movie", "1129").items().map { it["id"]!!.jsonPrimitive.content }
            assertEquals(ids(*IntArray(100) { it }), answer)
            assertEquals("les 100 premiers dans l'ordre du fournisseur, l'élément demandé n'en fait pas forcément partie", 100, answer.size)
        }
    }
}
