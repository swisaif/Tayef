package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.server.TestDatabase
import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.sql.Timestamp
import javax.sql.DataSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #161 : liste des comptes de l'administrateur **paginée par curseur** (`after` = dernier identifiant de la page
 * précédente, jamais `OFFSET`), contre une vraie base PostgreSQL. Adresses et mots de passe fictifs.
 */
class AdminListTest {

    private val origin = "https://example.invalid"
    private val adminPassword = "fixture_admin_password_not_real"
    private val userPassword = "fixture_password_not_real"
    private val clock = TestClock()

    private class Server(val dataSource: DataSource, val auth: AuthService, val store: AccountStore)

    private fun server(): Server {
        val (_, dataSource) = TestDatabase.fresh()
        fr.swisaif.tayef.server.Database.migrate(dataSource)
        val store = AccountStore(dataSource)
        // Hachage peu coûteux : seules la liste et ses paramètres sont testés ici.
        val auth = AuthService(store, PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        return Server(dataSource, auth, store)
    }

    private fun flow(block: suspend ApplicationTestBuilder.(Server) -> Unit) {
        val server = server()
        testApplication {
            application { tayefModule(server.dataSource, server.auth, origin) }
            block(server)
        }
    }

    private suspend fun ApplicationTestBuilder.login(email: String, password: String): String {
        val response = client.post("/api/session") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Origin, origin)
            setBody("""{"email":"$email","password":"$password"}""")
        }
        assertEquals(response.bodyAsText(), HttpStatusCode.OK, response.status)
        val cookie = response.headers.getAll(HttpHeaders.SetCookie).orEmpty().single { it.startsWith("$SESSION_COOKIE=") }
        return cookie.substringAfter("=").substringBefore(";")
    }

    private suspend fun ApplicationTestBuilder.adminToken(server: Server): String {
        assertNotNull(server.auth.bootstrapAdmin("admin@example.invalid", adminPassword))
        return login("admin@example.invalid", adminPassword)
    }

    /**
     * [count] demandes de compte ; chaque troisième est activée (le reste reste en attente). Une seule requête : créer
     * des centaines de comptes un par un (une connexion et une validation chacun) dépasse le délai d'un test d'application.
     */
    private fun fill(server: Server, count: Int) {
        server.dataSource.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO account (email, email_key, password_hash, status, role, created_at) " +
                    "SELECT 'ami' || n || '@example.invalid', 'ami' || n || '@example.invalid', 'empreinte_fictive', " +
                    "CASE WHEN n % 3 = 0 THEN 'active' ELSE 'pending' END, 'user', ? FROM generate_series(1, ?) AS n",
            ).use { st ->
                st.setTimestamp(1, Timestamp(clock.now))
                st.setInt(2, count)
                check(st.executeUpdate() == count)
            }
        }
    }

    private class Page(val ids: List<Long>, val statuses: List<String>, val next: Long?)

    private suspend fun ApplicationTestBuilder.page(admin: String, query: String): Page {
        val response = client.get("/api/admin/accounts$query") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$admin") }
        assertEquals(response.bodyAsText(), HttpStatusCode.OK, response.status)
        val json = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        val items = json.getValue("items").jsonArray.map { it.jsonObject }
        return Page(
            ids = items.map { it.getValue("id").jsonPrimitive.long },
            statuses = items.map { it.getValue("status").jsonPrimitive.content },
            next = json.getValue("next").jsonPrimitive.longOrNull,
        )
    }

    /** Parcourt toutes les pages ([first] = paramètres de la première, `after` ajouté ensuite) : la liste des pages. */
    private suspend fun ApplicationTestBuilder.walk(admin: String, first: String): List<Page> {
        val pages = mutableListOf<Page>()
        var query = first
        while (true) {
            val page = page(admin, query)
            pages += page
            val next = page.next ?: return pages
            query = "$first&after=$next"
        }
    }

    @Test
    fun `120 accounts come in pages of 50, 50 and 20 with no duplicate and no omission`() = flow { server ->
        val admin = adminToken(server)
        fill(server, 119)
        val everyId = server.auth.accounts(null, after = 0, limit = 200).items.map { it.id }
        assertEquals("120 comptes avec l'administrateur", 120, everyId.size)

        val pages = walk(admin, "?limit=50")

        assertEquals(listOf(50, 50, 20), pages.map { it.ids.size })
        assertEquals("aucun doublon, aucun oubli, dans l'ordre", everyId, pages.flatMap { it.ids })
        assertEquals("la page suivante commence après le dernier identifiant", pages[0].ids.last(), pages[0].next)
        assertEquals(pages[1].ids.last(), pages[1].next)
        assertNull("rien après la dernière page", pages[2].next)
    }

    @Test
    fun `the status filter and the pagination combine`() = flow { server ->
        val admin = adminToken(server)
        fill(server, 119)

        val active = walk(admin, "?status=active&limit=15")
        assertEquals("40 comptes actifs : l'administrateur et un demandeur sur trois", listOf(15, 15, 10), active.map { it.ids.size })
        assertTrue("seulement des comptes actifs", active.flatMap { it.statuses }.all { it == "active" })
        assertEquals("aucun doublon", 40, active.flatMap { it.ids }.toSet().size)

        val pending = walk(admin, "?status=pending&limit=50")
        assertEquals(listOf(50, 30), pending.map { it.ids.size })
        assertTrue(pending.flatMap { it.statuses }.all { it == "pending" })
        assertTrue("les deux filtres ne se recoupent pas", active.flatMap { it.ids }.intersect(pending.flatMap { it.ids }.toSet()).isEmpty())
    }

    @Test
    fun `without a limit the page holds 50 accounts, and 200 is the largest accepted`() = flow { server ->
        val admin = adminToken(server)
        fill(server, 229)

        assertEquals(50, page(admin, "").ids.size)
        val largest = page(admin, "?limit=200")
        assertEquals(200, largest.ids.size)
        assertNotNull(largest.next)
        assertEquals("il en reste 30", 30, page(admin, "?limit=200&after=${largest.next}").ids.size)
    }

    @Test
    fun `next is empty exactly when nothing follows`() = flow { server ->
        val admin = adminToken(server)
        fill(server, 119)

        val exact = page(admin, "?status=active&limit=40")
        assertEquals(40, exact.ids.size)
        assertNull("40 comptes actifs et limite 40 : pas de page vide à suivre", exact.next)

        val short = page(admin, "?status=active&limit=39")
        assertEquals(39, short.ids.size)
        assertEquals(short.ids.last(), short.next)

        val beyond = page(admin, "?after=${exact.ids.max() + 1_000_000}")
        assertTrue("après le dernier identifiant : page vide", beyond.ids.isEmpty())
        assertNull(beyond.next)
    }

    @Test
    fun `an unreadable parameter is refused with 400, never echoed in the answer nor in the log`() {
        val marker = "valeur_fictive_a_ne_pas_renvoyer"
        val unreadable = listOf(
            "limit=$marker", "limit=0", "limit=-5", "limit=201", "limit=99999999999999999999", "limit=",
            "after=$marker", "after=-1", "after=99999999999999999999",
            "status=$marker",
        )
        val answers = mutableListOf<Pair<String, String>>()
        val logs = captureLogs {
            flow { server ->
                val admin = adminToken(server)
                fill(server, 3)
                for (query in unreadable) {
                    val response = client.get("/api/admin/accounts?$query") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$admin") }
                    assertEquals(query, HttpStatusCode.BadRequest, response.status)
                    answers += query to response.bodyAsText()
                }
            }
        }
        assertEquals(unreadable.size, answers.size)
        for ((query, body) in answers) {
            val raw = query.substringAfter("=")
            if (raw.isNotEmpty()) assertTrue("réponse à $query : $body", !body.contains(raw))
            assertTrue("réponse à $query : $body", body.contains("\"error\""))
        }
        assertTrue("des requêtes ont bien été journalisées", logs.any { it.contains("GET /api/admin/accounts -> 400") })
        assertTrue("journal : la valeur reçue n'y figure pas", logs.none { it.contains(marker) })
    }

    @Test
    fun `the paginated list stays reserved to administrators`() = flow { server ->
        val admin = adminToken(server)
        assertEquals(AuthService.RequestResult.ACCEPTED, server.auth.request("simple@example.invalid", userPassword))
        server.store.decide(checkNotNull(server.store.byEmailKey("simple@example.invalid")).id, AccountStatus.ACTIVE, clock.now)
        val user = login("simple@example.invalid", userPassword)
        val query = "?status=active&limit=10&after=0"

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/admin/accounts$query").status)
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/admin/accounts$query") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$user") }.status)
        assertEquals(HttpStatusCode.OK, client.get("/api/admin/accounts$query") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$admin") }.status)
    }
}

