package fr.swisaif.tayef.server

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import fr.swisaif.tayef.domain.catalog.CatchUp
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ticket #155 : squelette du serveur contre une vraie base PostgreSQL ; rien de secret dans les réponses ni le journal. */
class ServerTest {

    private companion object {
        const val ORIGIN = "https://example.invalid"

        fun testAuth(dataSource: javax.sql.DataSource) = fr.swisaif.tayef.server.auth.AuthService(
            fr.swisaif.tayef.server.auth.AccountStore(dataSource),
            fr.swisaif.tayef.server.auth.PasswordHasher(fr.swisaif.tayef.server.auth.Argon2Params(64, 1, 1)),
            fr.swisaif.tayef.server.auth.LoginThrottle(fr.swisaif.tayef.domain.SystemWallClock),
            fr.swisaif.tayef.domain.SystemWallClock,
        )
    }

    private val secret = "fixture_password_not_real"
    private val KEY = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })

    @Test
    fun `health is ok with the database, and the site is never indexed`() {
        val (_, dataSource) = TestDatabase.fresh()
        testApplication {
            application { tayefModule(dataSource, testAuth(dataSource), ORIGIN) }
            val response = client.get("/api/health")
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("""{"status":"ok","database":"ok"}""", response.bodyAsText())
            assertEquals("noindex, nofollow", response.headers["X-Robots-Tag"])
            assertEquals("nosniff", response.headers["X-Content-Type-Options"])
            assertEquals("DENY", response.headers["X-Frame-Options"])
            assertEquals("no-referrer", response.headers["Referrer-Policy"])

            val robots = client.get("/robots.txt")
            assertEquals("User-agent: *\nDisallow: /\n", robots.bodyAsText())
        }
    }

    @Test
    fun `health says the database is unavailable, without detail`() {
        val (name, _) = TestDatabase.fresh()
        val closed = HikariDataSource(HikariConfig().apply { jdbcUrl = TestDatabase.config(name).url; username = "postgres" }).also { it.close() }
        testApplication {
            application { tayefModule(closed, testAuth(closed), ORIGIN) }
            val response = client.get("/api/health")
            assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
            assertEquals("""{"status":"degraded","database":"unavailable"}""", response.bodyAsText())
        }
    }

    @Test
    fun `an error answers briefly and neither the answer nor the log repeat its message`() {
        val (_, dataSource) = TestDatabase.fresh()
        val logs = captureLogs {
            testApplication {
                application {
                    tayefModule(dataSource, testAuth(dataSource), ORIGIN)
                    routing { get("/boom") { throw IllegalStateException("http://example.invalid/fixture_user/$secret/42.ts") } }
                }
                val response = client.get("/boom")
                assertEquals(HttpStatusCode.InternalServerError, response.status)
                assertEquals("""{"error":"internal"}""", response.bodyAsText())
            }
        }
        assertTrue("erreur journalisée : $logs", logs.any { it.contains("Erreur interne (IllegalStateException) sur /boom") })
        assertTrue("identifiant dans le journal : $logs", logs.none { it.contains(secret) })
    }

    @Test
    fun `a malformed request gets 400, not an internal error`() {
        val (_, dataSource) = TestDatabase.fresh()
        testApplication {
            application {
                tayefModule(dataSource, testAuth(dataSource), ORIGIN)
                routing { post("/echo") { call.respond(call.receive<Health>()) } }
            }
            val malformed = client.post("/echo") {
                contentType(ContentType.Application.Json)
                setBody("""{"status": "ok", "database": """)
            }
            assertEquals(HttpStatusCode.BadRequest, malformed.status)
            assertEquals("""{"error":"bad_request"}""", malformed.bodyAsText())
            val wellFormed = client.post("/echo") {
                contentType(ContentType.Application.Json)
                setBody("""{"status":"ok","database":"ok"}""")
            }
            assertEquals(HttpStatusCode.OK, wellFormed.status)
        }
    }

    @Test
    fun `the request log keeps the path, never the query string`() {
        val (_, dataSource) = TestDatabase.fresh()
        val logs = captureLogs {
            testApplication {
                application { tayefModule(dataSource, testAuth(dataSource), ORIGIN) }
                client.get("/api/health?username=fixture_user&password=$secret")
            }
        }
        assertTrue("ligne de requête : $logs", logs.any { it.contains("GET /api/health -> 200") })
        assertTrue("paramètres dans le journal : $logs", logs.none { it.contains(secret) || it.contains("fixture_user") })
    }

    @Test
    fun `opening the database applies the migrations and gives a working pool`() {
        val (name, _) = TestDatabase.fresh()
        Database.open(TestDatabase.config(name), maxConnections = 2).use { pool ->
            pool.connection.use { assertTrue(it.isValid(2)) }
            assertEquals("aucune migration en attente au second passage", 0, Database.migrate(pool))
        }
    }

    @Test
    fun `configuration comes from the environment, with safe defaults, and is never printed`() {
        val env = mapOf(
            "TAYEF_DB_URL" to "jdbc:postgresql://example.invalid/tayef", "TAYEF_DB_USER" to "fixture_user",
            "TAYEF_DB_PASSWORD" to secret, "TAYEF_PUBLIC_ORIGIN" to "https://example.invalid",
            "TAYEF_CREDENTIALS_KEY" to KEY,
        )
        val config = ServerConfig.fromEnvironment(env)
        assertEquals("127.0.0.1", config.host)
        assertEquals(8080, config.port)
        assertEquals(secret, config.database.password)
        // L'adresse publique du site n'est pas un secret ; l'accès à la base, si.
        assertFalse(config.toString().contains(secret) || config.toString().contains("fixture_user") || config.toString().contains("jdbc:"))
        assertFalse("clé de chiffrement affichée", config.toString().contains(KEY))
        // Sans clé de chiffrement des abonnements, le serveur refuse de démarrer (#160) ; l'erreur ne répète pas la valeur.
        assertEquals("Variable d'environnement manquante : TAYEF_CREDENTIALS_KEY", assertThrows(IllegalStateException::class.java) { ServerConfig.fromEnvironment(env - "TAYEF_CREDENTIALS_KEY") }.message)
        val badKey = assertThrows(IllegalStateException::class.java) { ServerConfig.fromEnvironment(env + ("TAYEF_CREDENTIALS_KEY" to "fixture_key_not_real")) }
        assertFalse(badKey.message!!.contains("fixture_key_not_real"))

        assertEquals(9000, ServerConfig.fromEnvironment(env + ("TAYEF_PORT" to "9000") + ("TAYEF_HOST" to "0.0.0.0")).port)
        val missing = assertThrows(IllegalStateException::class.java) { ServerConfig.fromEnvironment(env - "TAYEF_DB_PASSWORD") }
        assertEquals("Variable d'environnement manquante : TAYEF_DB_PASSWORD", missing.message)
        assertThrows(IllegalStateException::class.java) { ServerConfig.fromEnvironment(env + ("TAYEF_PORT" to "99999")) }
        assertEquals("https://example.invalid", config.publicOrigin)
        assertEquals("12 heures par défaut (#164)", 12, config.catalogRefreshHours)
        assertEquals(6, ServerConfig.fromEnvironment(env + ("TAYEF_CATALOG_REFRESH_HOURS" to "6")).catalogRefreshHours)
        listOf("0", "169", "x", "").forEach { bad ->
            assertThrows(bad, IllegalStateException::class.java) { ServerConfig.fromEnvironment(env + ("TAYEF_CATALOG_REFRESH_HOURS" to bad)) }
        }
        // Cache des images réduites (#168) : facultatif, avec des valeurs sûres par défaut.
        assertEquals(listOf("/tmp/tayef-images", 512), listOf(config.imageCacheDir, config.imageCacheMb))
        val tuned = ServerConfig.fromEnvironment(env + ("TAYEF_IMAGE_CACHE_DIR" to "/var/cache/tayef") + ("TAYEF_IMAGE_CACHE_MB" to "2048"))
        assertEquals(listOf("/var/cache/tayef", 2048), listOf(tuned.imageCacheDir, tuned.imageCacheMb))
        listOf("0", "15", "100001", "x", "").forEach { bad ->
            assertThrows(bad, IllegalStateException::class.java) { ServerConfig.fromEnvironment(env + ("TAYEF_IMAGE_CACHE_MB" to bad)) }
        }
        assertThrows(IllegalStateException::class.java) { ServerConfig.fromEnvironment(env + ("TAYEF_IMAGE_CACHE_DIR" to " ")) }
        listOf("http://example.invalid", "https://example.invalid/", "https://example.invalid/chemin", "example.invalid").forEach { bad ->
            assertThrows(bad, IllegalStateException::class.java) { ServerConfig.fromEnvironment(env + ("TAYEF_PUBLIC_ORIGIN" to bad)) }
        }
        assertEquals("http://localhost:8080", ServerConfig.fromEnvironment(env + ("TAYEF_PUBLIC_ORIGIN" to "http://localhost:8080")).publicOrigin)
    }

    @Test
    fun `the shared rules of the box run on the server`() {
        assertEquals(7, CatchUp.archiveDays("1", "7"))
        assertEquals(null, CatchUp.archiveDays("0", "7"))
    }
}
