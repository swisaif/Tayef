package fr.swisaif.tayef.server.playtest

import fr.swisaif.tayef.server.Database
import fr.swisaif.tayef.server.TestDatabase
import fr.swisaif.tayef.server.auth.AccountStore
import fr.swisaif.tayef.server.auth.Argon2Params
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.LoginThrottle
import fr.swisaif.tayef.server.auth.PasswordHasher
import fr.swisaif.tayef.server.auth.TestClock
import fr.swisaif.tayef.server.net.FakeXtream
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.TestResolver
import fr.swisaif.tayef.server.stream.PlaybackLimiter
import fr.swisaif.tayef.server.stream.StreamRelay
import fr.swisaif.tayef.server.subscription.SubscriptionSource
import fr.swisaif.tayef.server.subscription.XtreamCredentials
import fr.swisaif.tayef.server.tayefModule
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Ticket #175, étape 2 : la page de test ouverte dans un vrai navigateur (Chromium, Playwright), qui lit un film **à
 * travers le relais** (#169) depuis un faux fournisseur local, puis avance au milieu.
 *
 * Lancé seulement avec `TAYEF_BROWSER=1` (il faut `ffmpeg`, Node et Playwright) :
 * `TAYEF_BROWSER=1 bash ./gradlew -p server test --tests "*BrowserPlaybackTest*"`. Le Chromium de Playwright ne lit pas le
 * H.264 : le film d'essai est en WebM (VP8), et le Direct (MPEG-TS, H.264) n'est pas essayé ici.
 */
class BrowserPlaybackTest {

    /** Source de l'abonnement du compte, lue en base comme `SubscriptionService.sourceId`. */
    private fun sourceOf(dataSource: javax.sql.DataSource, accountId: Long): String? = dataSource.connection.use { c ->
        c.prepareStatement("SELECT source_id FROM xtream_subscription WHERE account_id = ?").use { st ->
            st.setLong(1, accountId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    @Test
    fun `a relayed film plays and seeks in Chromium`() {
        assumeTrue("essai navigateur seulement avec TAYEF_BROWSER=1", System.getenv("TAYEF_BROWSER") == "1")
        val dir = Files.createTempDirectory("tayef-lecture").toFile()
        val film = File(dir, "film.webm")
        val ffmpeg = ProcessBuilder(
            "ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=size=320x240:rate=25",
            "-t", "8", "-c:v", "libvpx", "-b:v", "400k", "-g", "25", film.path,
        ).inheritIO().start()
        assertTrue(ffmpeg.waitFor(60, TimeUnit.SECONDS) && ffmpeg.exitValue() == 0)
        val bytes = film.readBytes()
        // Direct : MPEG-TS en H.264, lu par mpegts.js si le fichier officiel est donné (TAYEF_MPEGTS_JS, dist/mpegts.js du paquet npm).
        val mpegtsFile = System.getenv("TAYEF_MPEGTS_JS")?.takeIf { File(it).isFile }
        val live = File(dir, "direct.ts")
        if (mpegtsFile != null) {
            val encode = ProcessBuilder(
                "ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=size=320x240:rate=25", "-t", "30",
                "-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency", "-g", "25", "-f", "mpegts", live.path,
            ).inheritIO().start()
            assertTrue(encode.waitFor(60, TimeUnit.SECONDS) && encode.exitValue() == 0)
        }

        val clock = TestClock()
        val (_, dataSource) = TestDatabase.fresh()
        Database.migrate(dataSource)
        val auth = AuthService(AccountStore(dataSource), PasswordHasher(Argon2Params(64, 1, 1)), LoginThrottle(clock), clock)
        val adminId = auth.bootstrapAdmin("admin@example.invalid", "fixture_admin_password_not_real")!!
        dataSource.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO xtream_subscription (account_id, key_version, nonce, ciphertext, created_at, updated_at, source_id) VALUES (?, 1, ?, ?, now(), now(), 'src-1')",
            ).use { st ->
                st.setLong(1, adminId)
                st.setBytes(2, ByteArray(12))
                st.setBytes(3, ByteArray(16))
                st.executeUpdate()
            }
            c.createStatement().use {
                it.executeUpdate("INSERT INTO vod_stream (source_id, stream_id, position, name, extension) VALUES ('src-1', '21', 0, 'Film WebM', 'webm')")
                it.executeUpdate("INSERT INTO live_stream (source_id, stream_id, position, name) VALUES ('src-1', '11', 0, 'Chaîne test')")
            }
        }

        val fake = FakeXtream()
        fake.handler = {
            if (request.path() == "/live/${FakeXtream.USER}/${FakeXtream.PASSWORD}/11.ts" && live.isFile) {
                respondOutputStream(ContentType.parse("video/mp2t")) {
                    live.inputStream().use { input ->
                        val chunk = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(chunk)
                            if (n < 0) break
                            write(chunk, 0, n)
                            flush()
                            Thread.sleep(15)
                        }
                    }
                }
            } else if (request.path() != "/movie/${FakeXtream.USER}/${FakeXtream.PASSWORD}/21.webm") {
                respondText("inconnu", status = HttpStatusCode.NotFound)
            } else {
                response.header(HttpHeaders.AcceptRanges, "bytes")
                val range = request.headers[HttpHeaders.Range]
                if (range == null) {
                    respondBytes(bytes, ContentType.parse("video/webm"))
                } else {
                    val (start, end) = range.removePrefix("bytes=").split('-').let { it[0].toInt() to (it[1].toIntOrNull() ?: (bytes.size - 1)) }
                    response.header(HttpHeaders.ContentRange, "bytes $start-$end/${bytes.size}")
                    respondBytes(bytes.copyOfRange(start, end + 1), ContentType.parse("video/webm"), HttpStatusCode.PartialContent)
                }
            }
        }
        val credentials = XtreamCredentials.restore("http://example.invalid:${fake.port}", FakeXtream.USER, FakeXtream.PASSWORD)
        val relay = StreamRelay(
            source = { id -> if (id == adminId) SubscriptionSource(credentials, "src-1") else null },
            dataSource = dataSource,
            http = GuardedClient(TestResolver, allowLoopback = true, readTimeoutMs = 10_000, callTimeoutMs = 0, maxConcurrent = 16),
            limiter = PlaybackLimiter(clock),
        )
        // Port fixé avant le démarrage : l'origine du site (vérifiée à la connexion) doit le contenir.
        val port = java.net.ServerSocket(0).use { it.localPort }
        val origin = "http://localhost:$port"
        val server = embeddedServer(Netty, port = port, host = "127.0.0.1") {
            tayefModule(dataSource, auth, origin, stream = relay, playTestSource = { id -> sourceOf(dataSource, id) })
        }.start(wait = false)
        try {
            val args = mutableListOf("node", "src/test/browser/playtest.cjs", origin, "admin@example.invalid", "fixture_admin_password_not_real", "21")
            if (mpegtsFile != null) args += listOf("11", mpegtsFile)
            val node = ProcessBuilder(args).redirectErrorStream(true).start()
            val output = node.inputStream.bufferedReader().readText()
            assertTrue(node.waitFor(90, TimeUnit.SECONDS))
            File("build/essai-navigateur.txt").writeText(output)
            assertEquals(output, 0, node.exitValue())
            assertTrue(output, output.contains("WebM : "))
            // Connexion par la page : refus d'abord, puis cookie de session protégé.
            assertTrue(output, output.contains("REFUS Adresse ou mot de passe refusé."))
            assertTrue(output, output.contains("COOKIE __Host-tayef_session httpOnly=true secure=true sameSite=Strict"))
            assertTrue(output, Regex("→ lit \\(première image en \\d+ ms, 320×240\\)").containsMatchIn(output))
            assertTrue(output, Regex("film webm : avance au milieu en \\d+ ms").containsMatchIn(output))
            // Le résumé copié pour le ticket : le navigateur, les résultats, jamais d'adresse ni d'identifiant.
            val copy = output.substringAfter("COPIE\n").substringBefore("CAPACITES")
            assertTrue(copy, copy.startsWith("Navigateur : ") && copy.contains("film webm : lit (première image en"))
            assertFalse(copy, listOf(FakeXtream.USER, FakeXtream.PASSWORD, "example.invalid", ":${fake.port}", "fixture_admin_password_not_real").any { copy.contains(it) })
            if (mpegtsFile != null) {
                // Empreinte exacte (sinon le navigateur refuse le fichier) et Direct lu par mpegts.js à travers le relais.
                assertTrue(output, output.contains("mpegts.js : chargé, utilisable"))
                assertTrue(output, Regex("Direct ts \\(mpegts.js\\) : lit \\(première image en \\d+ ms, 320×240\\)").containsMatchIn(copy))
            }
            // Sans abonnement : le formulaire, essayé avec des réponses simulées (refus, puis succès et attente du catalogue).
            dataSource.connection.use { c -> c.createStatement().use { it.executeUpdate("DELETE FROM xtream_subscription") } }
            val form = ProcessBuilder("node", "src/test/browser/playtest-abonnement.cjs", origin, "admin@example.invalid", "fixture_admin_password_not_real")
                .redirectErrorStream(true).start()
            val formOutput = form.inputStream.bufferedReader().readText()
            assertTrue(form.waitFor(60, TimeUnit.SECONDS))
            File("build/essai-navigateur-abonnement.txt").writeText(formOutput)
            assertEquals(formOutput, 0, form.exitValue())
            assertTrue(formOutput, formOutput.contains("REFUS Identifiants refusés par le fournisseur."))
            assertTrue(formOutput, Regex("RECHARGE après [2-9] lectures").containsMatchIn(formOutput))
            assertTrue(formOutput, formOutput.contains("""ENVOI PUT {"serverUrl":"http://example.invalid:8080","username":"fixture_user","password":"fixture_password_not_real"}"""))
            // Aucune violation de la politique de contenu (seul le chargement de mpegts.js depuis jsDelivr peut échouer ici, sans réseau).
            assertFalse(output, output.contains("Content Security Policy"))
            // Le navigateur a bien demandé des plages, relayées jusqu'au faux fournisseur.
            assertTrue(fake.requests.toString(), fake.requests.isNotEmpty())
        } finally {
            server.stop(0, 0)
            fake.close()
            dir.deleteRecursively()
        }
    }
}
