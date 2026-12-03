package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.server.captureLogs
import fr.swisaif.tayef.server.catalog.CatalogTestEnv
import fr.swisaif.tayef.server.catalog.Provider
import fr.swisaif.tayef.server.catalog.SeriesInfoResult
import fr.swisaif.tayef.server.catalog.liveJson
import fr.swisaif.tayef.server.catalog.moviesJson
import fr.swisaif.tayef.server.catalog.seriesJson
import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.TestResolver
import fr.swisaif.tayef.server.tayefModule
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.response.respondText
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ticket #216 : suppression d'un compte par l'administrateur (`DELETE /api/admin/accounts/{id}`), contre une vraie base
 * PostgreSQL, avec un vrai abonnement et une vraie copie du catalogue (faux fournisseur local). Adresses et mots de passe
 * fictifs.
 */
class AccountDeleteTest {

    private val origin = "https://example.invalid"
    private val password = "fixture_password_not_real"
    private val adminPassword = "fixture_admin_password_not_real"

    /** Tables liées au compte par son identifiant (colonne), puis tables du catalogue de la source de son abonnement. */
    private val byAccount = mapOf(
        "account" to "id", "session" to "account_id", "xtream_subscription" to "account_id", "device_token" to "account_id",
        "device_code" to "approved_account_id", "progress" to "account_id", "favorite" to "account_id",
    )
    private val bySource = listOf(
        "catalog_state", "live_category", "live_stream", "vod_category", "vod_stream", "series_category", "series", "series_info", "series_episode",
    )

    /** Faux fournisseur de l'essai en cours : catalogue complet, une fiche de série. */
    private lateinit var provider: Provider

    private fun env(syncHttp: GuardedClient = GuardedClient(TestResolver, allowLoopback = true)): CatalogTestEnv {
        provider = Provider(FakeXtream())
        provider.categories()
        provider.live(liveJson(1, 10))
        provider.movies(moviesJson(1, 10))
        provider.series(seriesJson(1, 5))
        provider.seriesInfo("""{"info":{"name":"Série 1"},"episodes":{"1":[{"id":"101","episode_num":"1","title":"Pilote","container_extension":"mkv"}]}}""")
        return CatalogTestEnv(provider.fake, syncHttp = syncHttp)
    }

    private fun flow(env: CatalogTestEnv, block: suspend ApplicationTestBuilder.() -> Unit) {
        try {
            testApplication {
                // Comme `main` : le module reçoit la synchronisation du catalogue, arrêtée avant une suppression.
                application { tayefModule(env.dataSource, env.auth, origin, catalog = env.catalog) }
                block()
            }
        } finally {
            env.catalog.close()
            env.fake.close()
        }
    }

    private fun active(env: CatalogTestEnv, email: String): Long = runBlocking {
        env.auth.request(email, password)
        val id = env.auth.accounts(AccountStatus.PENDING).items.single { it.email == email }.id
        env.auth.decide(id, AccountStatus.ACTIVE)
        id
    }

    /** Un compte actif avec quelque chose dans **chaque** table liée : abonnement, catalogue, fiche de série, box, reprise, favori. */
    private fun filled(env: CatalogTestEnv, email: String): Pair<Long, String> {
        val id = active(env, email)
        env.subscribe(id)
        val source = env.sourceId(id)!!
        assertTrue(runBlocking { env.seriesInfo.get(id, "1") } is SeriesInfoResult.Found)
        env.dataSource.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO device_code (device_code_hash, user_code_hash, device_name, created_at, expires_at, approved_account_id) " +
                    "VALUES (?, ?, 'Box salon', now(), now() + interval '10 minutes', ?)",
            ).use { st ->
                st.setBytes(1, "code-$email".toByteArray())
                st.setBytes(2, "user-$email".toByteArray())
                st.setLong(3, id)
                st.executeUpdate()
            }
            c.prepareStatement("INSERT INTO device_token (token_hash, account_id, device_name, created_at) VALUES (?, ?, 'Box salon', now())").use { st ->
                st.setBytes(1, "jeton-$email".toByteArray())
                st.setLong(2, id)
                st.executeUpdate()
            }
            c.prepareStatement(
                "INSERT INTO progress (account_id, source_id, type, content_id, position_ms, duration_ms, completed, updated_at, seq) " +
                    "VALUES (?, ?, 'MOVIE', '1', 60000, 5400000, false, 1, nextval('sync_seq'))",
            ).use { st ->
                st.setLong(1, id)
                st.setString(2, source)
                st.executeUpdate()
            }
            c.prepareStatement(
                "INSERT INTO favorite (account_id, source_id, type, item_id, title, deleted, updated_at, seq) " +
                    "VALUES (?, ?, 'LIVE', '1', 'Chaîne 1', false, 1, nextval('sync_seq'))",
            ).use { st ->
                st.setLong(1, id)
                st.setString(2, source)
                st.executeUpdate()
            }
        }
        return id to source
    }

    /** Nombre de lignes du compte dans chaque table liée. */
    private fun counts(env: CatalogTestEnv, id: Long, source: String): Map<String, Int> =
        byAccount.mapValues { (table, column) -> (env.rows("SELECT count(*) FROM $table WHERE $column = ?", id).single().single() as Number).toInt() } +
            bySource.associateWith { env.count(it, source) }

    private suspend fun HttpClient.login(email: String, pass: String): String {
        val response = post("/api/session") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Origin, origin)
            setBody("""{"email":"$email","password":"$pass"}""")
        }
        assertEquals(response.bodyAsText(), HttpStatusCode.OK, response.status)
        val cookie = response.headers.getAll(HttpHeaders.SetCookie).orEmpty().single { it.startsWith("$SESSION_COOKIE=") }
        return cookie.substringAfter("=").substringBefore(";")
    }

    private suspend fun HttpClient.remove(id: Long, token: String?, from: String? = origin): HttpResponse = delete("/api/admin/accounts/$id") {
        from?.let { header(HttpHeaders.Origin, it) }
        token?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
    }

    private suspend fun HttpClient.me(token: String) = get("/api/me") { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$token") }

    // ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `deleting an account removes every linked row and its session, and leaves the other accounts alone`() {
        val env = env()
        val logs = captureLogs {
            flow(env) {
                assertNotNull(env.auth.bootstrapAdmin("admin@example.invalid", adminPassword))
                val admin = client.login("admin@example.invalid", adminPassword)
                val (friend, friendSource) = filled(env, "ami@example.invalid")
                val (other, otherSource) = filled(env, "autre@example.invalid")
                val token = client.login("ami@example.invalid", password)
                client.login("autre@example.invalid", password)

                // Chaque table est remplie avant : un zéro après ne prouve quelque chose que si la ligne existait.
                val before = counts(env, friend, friendSource)
                assertTrue(before.toString(), before.values.all { it > 0 })
                val otherBefore = counts(env, other, otherSource)
                assertTrue(otherBefore.toString(), otherBefore.values.all { it > 0 })

                val response = client.remove(friend, admin)
                assertEquals(HttpStatusCode.NoContent, response.status)
                assertEquals("aucune donnée du compte supprimé", "", response.bodyAsText())

                assertEquals(before.keys.associateWith { 0 }, counts(env, friend, friendSource))
                assertEquals("les autres comptes ne perdent rien", otherBefore, counts(env, other, otherSource))
                assertEquals("même cookie, compte supprimé", HttpStatusCode.Unauthorized, client.me(token).status)
                assertNull(env.auth.account(friend))
                assertNull(env.catalog.status(friend))
                assertEquals("déjà supprimé", HttpStatusCode.NotFound, client.remove(friend, admin).status)
                assertEquals(HttpStatusCode.NotFound, client.remove(999_999, admin).status)
                assertEquals(HttpStatusCode.NotFound, client.remove(-1, admin).status)
            }
        }
        // Le journal : seulement les lignes de requête habituelles, sans adresse e-mail.
        assertTrue(logs.toString(), logs.none { it.contains("@example.invalid") })
        assertTrue(logs.toString(), logs.any { it.startsWith("DELETE /api/admin/accounts/") })
        assertTrue(logs.toString(), logs.filter { it.contains("/api/admin/accounts") }.all { Regex("^DELETE /api/admin/accounts/-?\\d+ -> \\d{3}$").matches(it) })
    }

    @Test
    fun `a simple account, another site or no session cannot delete`() {
        val env = env()
        flow(env) {
            val adminId = env.auth.bootstrapAdmin("admin@example.invalid", adminPassword)!!
            val admin = client.login("admin@example.invalid", adminPassword)
            val friend = active(env, "ami@example.invalid")
            val other = active(env, "autre@example.invalid")
            val token = client.login("ami@example.invalid", password)

            assertEquals("compte simple", HttpStatusCode.Forbidden, client.remove(other, token).status)
            assertEquals("compte simple, lui-même", HttpStatusCode.Forbidden, client.remove(friend, token).status)
            assertEquals(HttpStatusCode.Forbidden, client.remove(adminId, token).status)
            assertEquals("autre site", HttpStatusCode.Forbidden, client.remove(other, admin, from = "https://autre.example.invalid").status)
            assertEquals("cookie sans origine", HttpStatusCode.Forbidden, client.remove(other, admin, from = null).status)
            assertEquals("sans session", HttpStatusCode.Unauthorized, client.remove(other, null).status)

            listOf(adminId, friend, other).forEach { assertNotNull(env.auth.account(it)) }
            assertEquals(HttpStatusCode.OK, client.me(token).status)
        }
    }

    @Test
    fun `the last active admin cannot be deleted, another admin can`() {
        val env = env()
        flow(env) {
            val first = env.auth.bootstrapAdmin("admin@example.invalid", adminPassword)!!
            val firstToken = client.login("admin@example.invalid", adminPassword)
            val self = client.remove(first, firstToken)
            assertEquals(HttpStatusCode.Conflict, self.status)
            assertEquals("""{"error":"last_admin"}""", self.bodyAsText())
            assertEquals(HttpStatusCode.OK, client.me(firstToken).status)

            // Un deuxième administrateur actif : le premier peut partir, puis le deuxième devient le dernier.
            val second = env.auth.bootstrapAdmin("second@example.invalid", adminPassword)!!
            val secondToken = client.login("second@example.invalid", adminPassword)
            assertEquals(HttpStatusCode.NoContent, client.remove(first, secondToken).status)
            assertEquals(HttpStatusCode.Unauthorized, client.me(firstToken).status)
            assertEquals(HttpStatusCode.Conflict, client.remove(second, secondToken).status)
            assertNotNull(env.auth.account(second))

            // Un administrateur suspendu ne compte pas comme actif : il peut être supprimé.
            val third = env.auth.bootstrapAdmin("troisieme@example.invalid", adminPassword)!!
            assertEquals(Decision.DONE, env.auth.decide(third, AccountStatus.SUSPENDED))
            assertEquals(HttpStatusCode.NoContent, client.remove(third, secondToken).status)
            assertNull(env.auth.account(third))
        }
    }

    @Test
    fun `two admins deleting each other at the same time leave exactly one`() {
        val (_, dataSource) = fr.swisaif.tayef.server.TestDatabase.fresh()
        fr.swisaif.tayef.server.Database.migrate(dataSource)
        val store = AccountStore(dataSource)
        val auth = AuthService(store, PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(TestClock()), TestClock())
        var survivor = auth.bootstrapAdmin("admin0@example.invalid", adminPassword)!!
        repeat(10) { round ->
            val other = auth.bootstrapAdmin("admin${round + 1}@example.invalid", adminPassword)!!
            val barrier = java.util.concurrent.CyclicBarrier(2)
            val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
            try {
                // Chacun supprime l'autre au même moment : les administrateurs actifs sont verrouillés, l'un attend l'autre.
                val results = listOf(survivor to other, other to survivor).map { (_, target) ->
                    pool.submit<Decision> { barrier.await(); store.delete(target) }
                }.map { it.get(30, java.util.concurrent.TimeUnit.SECONDS) }
                assertEquals("tour $round : $results", setOf(Decision.DONE, Decision.LAST_ADMIN), results.toSet())
            } finally {
                pool.shutdownNow()
            }
            val admins = runBlocking { auth.accounts(AccountStatus.ACTIVE).items.filter { it.role == AccountRole.ADMIN } }
            assertEquals("tour $round", 1, admins.size)
            survivor = admins.single().id
        }
    }

    @Test
    fun `a slow catalog sync is stopped first, the deletion is not held up`() {
        // Délais très longs : seul l'arrêt de la synchronisation peut libérer la ligne de l'abonnement avant 20 s.
        val env = env(GuardedClient(TestResolver, allowLoopback = true, readTimeoutMs = 60_000, callTimeoutMs = 120_000))
        val logs = captureLogs { flow(env) {
            env.auth.bootstrapAdmin("admin@example.invalid", adminPassword)!!
            val admin = client.login("admin@example.invalid", adminPassword)
            val (friend, source) = filled(env, "ami@example.invalid")

            // Le fournisseur devient lent : la synchronisation tient la transaction pendant le téléchargement.
            provider.answer("get_live_streams") { delay(20_000); respondText(liveJson(1, 99), ContentType.Application.Json) }
            assertTrue(env.catalog.request(friend))
            delay(500)
            assertTrue(env.catalog.isRunning(friend))

            val start = System.nanoTime()
            assertEquals(HttpStatusCode.NoContent, client.remove(friend, admin).status)
            val elapsedMs = (System.nanoTime() - start) / 1_000_000
            assertTrue("suppression rapide : $elapsedMs ms", elapsedMs < 5_000)
            assertFalse(env.catalog.isRunning(friend))
            assertTrue(counts(env, friend, source).toString(), counts(env, friend, source).values.all { it == 0 })
        } }
        // La synchronisation coupée ne laisse aucune trace : ni échec, ni adresse e-mail ; seulement la ligne de requête.
        assertTrue(logs.toString(), logs.any { Regex("^DELETE /api/admin/accounts/\\d+ -> 204$").matches(it) })
        assertTrue(logs.toString(), logs.none { it.contains("Synchronisation du catalogue") || it.contains("@example.invalid") })
    }
}
