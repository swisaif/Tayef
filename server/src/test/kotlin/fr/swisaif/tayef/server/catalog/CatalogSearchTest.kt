package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.server.auth.AccountStatus
import fr.swisaif.tayef.server.auth.LoginResult
import fr.swisaif.tayef.server.auth.SESSION_COOKIE
import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respondText
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

/**
 * Ticket #166 : recherche dans la copie du catalogue d'un compte — mêmes règles de normalisation que la box, préfixe de mot,
 * tous les mots, classement de la box, isolation des comptes — contre PostgreSQL réel et un faux fournisseur HTTP local.
 */
class CatalogSearchTest {

    private val fake = FakeXtream()
    private val provider = Provider(fake)
    private val origin = "https://example.invalid"
    private val password = "fixture_account_password_not_real"

    @After
    fun stop() = fake.close()

    private fun movie(id: Int, name: String, icon: String? = null) =
        """{"stream_id":$id,"name":"$name","category_id":"0"${icon?.let { ""","stream_icon":"$it"""" } ?: ""}}"""

    private fun movies(vararg entries: String) = entries.joinToString(",", "[", "]")

    private class World(val env: CatalogTestEnv, val search: SearchService)

    private fun world(): World {
        val env = CatalogTestEnv(fake)
        return World(env, SearchService(CatalogStore(env.dataSource)))
    }

    private fun tokenOf(w: World, email: String): String =
        (runBlocking { w.env.auth.login(email, password) } as LoginResult.Success).token

    private fun serve(w: World, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { tayefModule(w.env.dataSource, w.env.auth, origin, w.env.subscriptions, w.env.catalog, search = w.search) }
        block()
    }

    private suspend fun HttpClient.find(token: String?, q: String?, type: String? = "movie", limit: String? = null): HttpResponse {
        val params = listOfNotNull(
            q?.let { "q=" + URLEncoder.encode(it, "UTF-8") }, type?.let { "type=$it" }, limit?.let { "limit=$it" },
        ).joinToString("&")
        return get("/api/me/search?$params") { token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") } }
    }

    private fun ids(body: String): List<String> =
        Json.parseToJsonElement(body).jsonObject["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }

    private suspend fun HttpClient.ids(token: String, q: String, type: String = "movie") = ids(find(token, q, type).bodyAsText())

    private fun setup(w: World, email: String = "ami@example.invalid"): Pair<Long, String> {
        val id = w.env.activeAccount(email)
        return id to email
    }

    // -------------------------------------------------------------------------------------- Les critères du ticket

    @Test
    fun `the same normalisation as the box - accents, case, Arabic vowels`() {
        val w = world()
        val (id, email) = setup(w)
        provider.categories(1)
        provider.live("""[{"stream_id":1,"name":"BEIN SPORTS 3 HD","category_id":"0"},{"stream_id":2,"name":"Autre chaîne","category_id":"0"}]""")
        provider.movies(movies(movie(1, "ÉCOLE"), movie(2, "Café crème"), movie(3, "مَدْرَسَةٌ"), movie(4, "مدرسة"), movie(5, "Autre")))
        w.env.subscribe(id)
        val token = tokenOf(w, email)
        serve(w) {
            assertEquals(listOf("1"), client.ids(token, "ecole"))
            assertEquals(listOf("1"), client.ids(token, "ÉCOLE"))
            assertEquals(listOf("1"), client.ids(token, "École"))
            assertEquals(listOf("2"), client.ids(token, "cafe creme"))
            assertEquals(listOf("2"), client.ids(token, "CAFÉ CRÈME"))
            assertEquals(listOf("1"), client.ids(token, "bein", "live"))
            // Le mot arabe avec voyelles trouve le titre sans voyelles, et inversement.
            assertEquals(setOf("3", "4"), client.ids(token, "مَدْرَسَة").toSet())
            assertEquals(setOf("3", "4"), client.ids(token, "مدرسة").toSet())
        }
    }

    @Test
    fun `all the words must match, each one as the start of a word, never in the middle`() {
        val w = world()
        val (id, email) = setup(w)
        provider.categories(1)
        provider.live("""[{"stream_id":1,"name":"BEIN SPORTS 3 HD","category_id":"0"},{"stream_id":2,"name":"BEIN SPORTS 4 HD","category_id":"0"},{"stream_id":3,"name":"Sports Mania","category_id":"0"}]""")
        w.env.subscribe(id)
        val token = tokenOf(w, email)
        serve(w) {
            assertEquals(listOf("1"), client.ids(token, "bein 3", "live"))
            assertEquals("l'ordre des mots ne compte pas", listOf("1"), client.ids(token, "3 bein", "live"))
            assertEquals(emptyList<String>(), client.ids(token, "bein 5", "live"))
            assertEquals(setOf("1", "2"), client.ids(token, "bein", "live").toSet())
            assertEquals(setOf("1", "2", "3"), client.ids(token, "sport", "live").toSet())
            assertEquals("début de mot seulement : « ein » ne trouve pas BEIN", emptyList<String>(), client.ids(token, "ein", "live"))
            assertEquals("un mot, pas un morceau", emptyList<String>(), client.ids(token, "ports", "live"))
            assertEquals("ponctuation ignorée", listOf("1"), client.ids(token, "BEIN-sports, 3!", "live"))
        }
    }

    @Test
    fun `the ranking of the box - the exact title, then a title that starts with the query, then the rest, then the provider's order`() {
        val w = world()
        val (id, email) = setup(w)
        provider.categories(1)
        provider.movies(movies(movie(1, "Le Roi"), movie(2, "Roi Lion"), movie(3, "Autre Roi"), movie(4, "Roi"), movie(5, "Roi Arthur")))
        w.env.subscribe(id)
        val token = tokenOf(w, email)
        serve(w) {
            assertEquals(listOf("4", "2", "5", "1", "3"), client.ids(token, "roi"))
            assertEquals(listOf("2"), client.ids(token, "roi lion"))
            assertEquals(listOf("5"), client.ids(token, "roi arthur"))
            assertEquals("« roi l » : « Roi Lion » commence par la requête, « Le Roi » la contient mot à mot", listOf("2", "1"), client.ids(token, "roi l"))
        }
    }

    // ------------------------------------------------------------------------------------------------ Isolation

    @Test
    fun `an account only ever sees its own copy, and rows of a replaced source never come back`() {
        val w = world()
        val (a, emailA) = setup(w, "a@example.invalid")
        val (b, emailB) = setup(w, "b@example.invalid")
        provider.categories(1)
        provider.answer("get_vod_streams") {
            val first = request.queryParameters["username"] == FakeXtream.USER
            respondText(if (first) movies(movie(1, "Alpha Premier"), movie(2, "Commun")) else movies(movie(7, "Alpha Autre"), movie(2, "Commun")), ContentType.Application.Json)
        }
        w.env.subscribe(a)
        w.env.subscribe(b, user = "fixture_user_2")
        val tokenA = tokenOf(w, emailA)
        val tokenB = tokenOf(w, emailB)
        serve(w) {
            assertEquals(listOf("1"), client.ids(tokenA, "alpha"))
            assertEquals(listOf("7"), client.ids(tokenB, "alpha"))
            assertEquals(listOf("2"), client.ids(tokenA, "commun"))
            assertEquals(listOf("2"), client.ids(tokenB, "commun"))
            // A change de source (autre utilisateur) : l'ancienne copie est supprimée, elle ne revient jamais.
            provider.answer("get_vod_streams") { respondText(movies(movie(9, "Alpha Nouveau")), ContentType.Application.Json) }
            w.env.subscribe(a, user = "fixture_user_3")
            assertEquals(listOf("9"), client.ids(tokenA, "alpha"))
            assertEquals("B est inchangé", listOf("7"), client.ids(tokenB, "alpha"))
        }
    }

    // ------------------------------------------------------------------------------ Limites, accès et jokers

    @Test
    fun `limits, types, query length, and who may ask`() {
        val w = world()
        val (id, email) = setup(w)
        val (lonely, lonelyEmail) = setup(w, "seul@example.invalid")
        provider.categories(1)
        provider.movies((1..60).joinToString(",", "[", "]") { movie(it, "Film numéro $it") })
        w.env.subscribe(id)
        val token = tokenOf(w, email)
        val lonelyToken = tokenOf(w, lonelyEmail)
        serve(w) {
            assertEquals("20 par défaut", 20, client.ids(token, "film").size)
            assertEquals(5, ids(client.find(token, "film", "movie", "5").bodyAsText()).size)
            assertEquals(50, ids(client.find(token, "film", "movie", "50").bodyAsText()).size)
            // Ordre du fournisseur à égalité de classement.
            assertEquals((1..5).map { it.toString() }, ids(client.find(token, "film", "movie", "5").bodyAsText()))
            listOf("0", "51", "-1", "abc", "1000").forEach { l ->
                val r = client.find(token, "film", "movie", l)
                assertEquals("limit=$l", HttpStatusCode.BadRequest, r.status)
                assertEquals("""{"error":"invalid_search"}""", r.bodyAsText())
            }
            assertEquals(HttpStatusCode.BadRequest, client.find(token, "film", null).status)
            assertEquals(HttpStatusCode.BadRequest, client.find(token, "film", "tout").status)
            assertEquals(HttpStatusCode.BadRequest, client.find(token, null).status)
            assertEquals(HttpStatusCode.BadRequest, client.find(token, "").status)
            assertEquals(HttpStatusCode.BadRequest, client.find(token, "x".repeat(101)).status)
            assertEquals(HttpStatusCode.OK, client.find(token, "x".repeat(100)).status)
            assertEquals(HttpStatusCode.OK, client.find(token, "f").status)
            // Aucun mot dans la requête : rien, sans erreur.
            assertEquals("""{"items":[]}""", client.find(token, "!!! ... ???").bodyAsText())
            // Un autre type de section n'est pas mélangé.
            assertEquals(emptyList<String>(), client.ids(token, "film", "live"))
            // Droits.
            assertEquals(HttpStatusCode.Unauthorized, client.find(null, "film").status)
            assertEquals(HttpStatusCode.Unauthorized, client.find("jeton_inconnu", "film").status)
            assertEquals("pas d'abonnement", HttpStatusCode.NotFound, client.find(lonelyToken, "film").status)
            runBlocking { w.env.auth.decide(id, AccountStatus.SUSPENDED) }
            assertEquals(HttpStatusCode.Unauthorized, client.find(token, "film").status)
        }
    }

    @Test
    fun `wildcards typed by the user are not wildcards - the query is escaped, and no stored character is one either`() {
        val w = world()
        val (id, email) = setup(w)
        provider.categories(1)
        provider.movies(movies(movie(1, "100% pur"), movie(2, "A_B"), movie(3, "Autre")))
        w.env.subscribe(id)
        val token = tokenOf(w, email)
        serve(w) {
            assertEquals("« % » seul n'est pas un mot", emptyList<String>(), client.ids(token, "%"))
            assertEquals(emptyList<String>(), client.ids(token, "_"))
            assertEquals(emptyList<String>(), client.ids(token, "\\"))
            assertEquals(listOf("2"), client.ids(token, "a_b"))
        }
        // Directement dans la requête (sans la normalisation) : un joker écrit dans un mot ne joue pas son rôle de joker.
        val source = w.env.sourceId(id)!!
        w.env.dataSource.connection.use { c -> c.createStatement().use { it.executeUpdate("UPDATE vod_stream SET search_key = 'a_b cd' WHERE stream_id = '2'") } }
        val store = CatalogStore(w.env.dataSource)
        assertEquals("a_b est littéral", listOf("2"), store.search(source, CatalogSection.MOVIE, listOf("a_b"), "a_b", 10).map { it.id })
        assertEquals("% n'est pas un joker", emptyList<String>(), store.search(source, CatalogSection.MOVIE, listOf("a%"), "a%", 10).map { it.id })
        assertEquals("_ n'est pas un joker : « x_b » ne trouve pas « a_b »", emptyList<String>(), store.search(source, CatalogSection.MOVIE, listOf("x_b"), "x_b", 10).map { it.id })
        assertEquals(emptyList<String>(), store.search(source, CatalogSection.MOVIE, listOf("%"), "%", 10).map { it.id })
        assertEquals(emptyList<String>(), store.search(source, CatalogSection.MOVIE, listOf("\\"), "\\", 10).map { it.id })
    }

    // ------------------------------------------------------------------------------ Réponse et secrets

    @Test
    fun `a result carries the raw title and an image reference, never an address`() {
        val w = world()
        val (id, email) = setup(w)
        provider.categories(1)
        val pics = "http://example.invalid:${fake.port}/pics"
        provider.movies(
            movies(
                movie(1, "AR | École", "$pics/1.png"), movie(2, "École sans image"), movie(3, "École adresse refusée", "http://fixture_user:fixture_password_not_real@example.invalid/x.png"),
            ),
        )
        w.env.subscribe(id)
        val token = tokenOf(w, email)
        serve(w) {
            val body = client.find(token, "ecole").bodyAsText()
            val items = Json.parseToJsonElement(body).jsonObject["items"]!!.jsonArray.map { it.jsonObject }
            // Classement de la box : les titres qui commencent par la requête d'abord (2, 3), puis « AR | École » (1).
            assertEquals(listOf("2", "3", "1"), items.map { it["id"]!!.jsonPrimitive.content })
            val byId = items.associateBy { it["id"]!!.jsonPrimitive.content }
            assertEquals("titre brut du fournisseur, `DisplayTitle` est une règle d'affichage", "AR | École", byId.getValue("1")["title"]!!.jsonPrimitive.content)
            assertEquals(listOf("movie", "movie", "movie"), items.map { it["type"]!!.jsonPrimitive.content })
            assertEquals(fr.swisaif.tayef.server.images.ImageRef.of(CatalogSection.MOVIE, "1"), byId.getValue("1")["image"]!!.jsonPrimitive.content)
            assertEquals(JsonPrimitive(null as String?), byId.getValue("2")["image"])
            assertEquals("adresse que le relais refuserait : pas proposée", JsonPrimitive(null as String?), byId.getValue("3")["image"])
            assertFalse(body, listOf("example.invalid", "pics", "http", FakeXtream.USER, FakeXtream.PASSWORD).any { body.contains(it) })
        }
    }

    @Test
    fun `what the user typed never reaches the log nor an error answer`() {
        val w = world()
        val (id, email) = setup(w)
        provider.categories(1)
        provider.movies(movies(movie(1, "Film")))
        w.env.subscribe(id)
        val token = tokenOf(w, email)
        val secret = FakeXtream.PASSWORD
        val answers = mutableListOf<String>()
        val logs = captureLogs {
            serve(w) {
                answers += client.find(token, secret).bodyAsText()
                answers += client.find(token, secret + "x".repeat(100)).bodyAsText()
                answers += client.find(token, secret, "pas_un_type").bodyAsText()
                answers += client.find(token, secret, "movie", "999").bodyAsText()
            }
        }
        assertTrue(logs.isNotEmpty())
        assertFalse("réponses : $answers", answers.any { it.contains(secret) })
        assertFalse("journal : $logs", logs.any { it.contains(secret) || it.contains("q=") })
    }

    @Test
    fun `the three sections of a synchronisation all get their search key`() {
        val w = world()
        val (id, _) = setup(w)
        provider.categories(1)
        provider.live("""[{"stream_id":1,"name":"Chaîne É","category_id":"0"}]""")
        provider.movies(movies(movie(1, "Film É")))
        provider.series("""[{"series_id":1,"name":"Série É","category_id":"0"}]""")
        w.env.subscribe(id)
        listOf("live_stream" to "chaine e", "vod_stream" to "film e", "series" to "serie e").forEach { (table, key) ->
            assertEquals(table, key, w.env.rows("SELECT search_key FROM $table").single().single())
        }
    }
}
