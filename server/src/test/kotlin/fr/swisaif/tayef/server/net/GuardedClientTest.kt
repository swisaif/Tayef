package fr.swisaif.tayef.server.net

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

/**
 * Ticket #163 : client sortant gardé, contre un vrai faux serveur HTTP local. Chaque adresse refusée est jugée par le
 * vrai client (pas seulement par `AddressGuard`) et doit répondre `Blocked`, jamais `Unreachable` : un test qui
 * vérifierait seulement « rien n'a été lu » passerait aussi si la garde manquait et que la connexion échouait.
 */
class GuardedClientTest {

    private val fake = FakeXtream()
    private val strict = GuardedClient(TestResolver)
    private fun local() = GuardedClient(TestResolver, allowLoopback = true)

    @After
    fun stop() = fake.close()

    private fun url(host: String = "example.invalid", path: String = "/x") = "http://$host:${fake.port}$path".toHttpUrl()

    @Test
    fun `every internal address, in every spelling, is blocked by the real client before any connection`() {
        listOf(
            "http://127.0.0.1:${fake.port}/x", "http://localhost:${fake.port}/x", "http://10.0.0.1/x", "http://169.254.169.254/latest/meta-data/",
            "http://[::1]:${fake.port}/x", "http://[::ffff:10.0.0.1]/x", "http://[::ffff:127.0.0.1]:${fake.port}/x",
            "http://2130706433:${fake.port}/x", "http://0.0.0.0:${fake.port}/x", "http://192.168.1.1/x", "http://100.64.0.1/x",
            "http://172.16.0.1/x", "http://[fc00::1]/x", "http://[fe80::1]/x", "http://[64:ff9b::7f00:1]/x",
            "http://private.example.invalid/x", "http://metadata.example.invalid/x", "http://mixed.example.invalid/x",
            "http://unique-local.example.invalid/x",
        ).forEach { raw ->
            assertSame(raw, FetchResult.Blocked, strict.fetch(raw.toHttpUrl(), 1024))
        }
        assertTrue("aucune connexion n'a été tentée : ${fake.requests}", fake.requests.isEmpty())
    }

    @Test
    fun `other schemes and credentials in the address are refused`() {
        assertNull("ftp n'est pas une adresse http", "ftp://example.invalid/x".toHttpUrlOrNull())
        assertNull("file n'est pas une adresse http", "file:///etc/passwd".toHttpUrlOrNull())
        assertSame(FetchResult.Blocked, local().fetch("http://fixture_user:fixture_password_not_real@example.invalid:${fake.port}/x".toHttpUrl(), 1024))
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun `an allowed address is read`() {
        fake.handler = { respondText("bonjour") }
        val result = local().fetch(url(), 1024) as FetchResult.Ok
        assertEquals(200, result.status)
        assertEquals("bonjour", String(result.body))
        assertEquals("FetchResult.Ok(<masqué>)", result.toString())
    }

    @Test
    fun `a redirect to an internal address is refused, even though the first address was allowed`() {
        listOf(
            "http://private.example.invalid/x", "http://169.254.169.254/latest/meta-data/", "http://[::ffff:10.0.0.1]/x", "http://10.0.0.1/x",
            "http://2886729729/x", "http://fixture_user:fixture_password_not_real@example.invalid/x",
        ).forEach { target ->
            fake.requests.clear()
            fake.handler = { response.header(HttpHeaders.Location, target); respond(HttpStatusCode.Found) }
            assertSame(target, FetchResult.Blocked, local().fetch(url(), 1024))
            assertEquals("seule la première adresse a été lue : ${fake.requests}", 1, fake.requests.size)
        }
    }

    @Test
    fun `a redirect to an allowed address is followed, a loop is not`() {
        fake.handler = {
            if (request.local.uri == "/x") { response.header(HttpHeaders.Location, "/y"); respond(HttpStatusCode.Found) } else respondText("fin")
        }
        assertEquals("fin", String((local().fetch(url(), 1024) as FetchResult.Ok).body))
        fake.requests.clear()
        fake.handler = { response.header(HttpHeaders.Location, "/boucle"); respond(HttpStatusCode.Found) }
        assertSame(FetchResult.Unreachable, local().fetch(url(), 1024))
        assertEquals("1 lecture + 3 redirections", 4, fake.requests.size)
    }

    @Test
    fun `a response that is too large is cut, also when compressed`() {
        fake.handler = { respondBytes(ByteArray(2 * 1024 * 1024) { 'a'.code.toByte() }) }
        assertSame(FetchResult.TooLarge, local().fetch(url(), 1024 * 1024))
        // 8 Mio de zéros ne pèsent que quelques Kio compressés : la limite porte sur les octets décompressés.
        val gzip = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(ByteArray(8 * 1024 * 1024)) } }.toByteArray()
        assertTrue("fichier compressé petit : ${gzip.size}", gzip.size < 100 * 1024)
        fake.handler = { response.header(HttpHeaders.ContentEncoding, "gzip"); respondBytes(gzip) }
        assertSame(FetchResult.TooLarge, local().fetch(url(), 1024 * 1024))
        fake.handler = { respondText("petit") }
        assertEquals("petit", String((local().fetch(url(), 1024 * 1024) as FetchResult.Ok).body))
    }

    @Test
    fun `a server that never stops sending is cut at the limit, without reading it all`() {
        fake.handler = { respondTextWriter { while (true) { write("x".repeat(8192)); flush() } } }
        val start = System.nanoTime()
        val result = GuardedClient(TestResolver, allowLoopback = true, callTimeoutMs = 4_000).fetch(url(), 64 * 1024)
        assertSame(FetchResult.TooLarge, result)
        assertTrue("coupé tout de suite, pas à la fin du délai", System.nanoTime() - start < 2_500_000_000L)
    }

    @Test
    fun `a slow server is abandoned, by read time and by total time`() {
        fake.handler = { delay(3_000); respondText("tard") }
        var start = System.nanoTime()
        assertSame(FetchResult.Unreachable, GuardedClient(TestResolver, allowLoopback = true, readTimeoutMs = 300).fetch(url(), 1024))
        assertTrue("délai de lecture", System.nanoTime() - start < 2_500_000_000L)

        // Un octet toutes les 150 ms ne dépasse jamais le délai de lecture : seule la durée totale l'arrête.
        fake.handler = {
            respondTextWriter {
                repeat(40) { write("x"); flush(); delay(150) }
            }
        }
        start = System.nanoTime()
        val result = GuardedClient(TestResolver, allowLoopback = true, readTimeoutMs = 5_000, callTimeoutMs = 700).fetch(url(), 1024)
        assertSame(FetchResult.Unreachable, result)
        assertTrue("durée totale", System.nanoTime() - start < 3_000_000_000L)
    }

    @Test
    fun `reads in progress are limited`() {
        val entered = CountDownLatch(1)
        fake.handler = { entered.countDown(); delay(1_500); respondText("ok") }
        val client = GuardedClient(TestResolver, allowLoopback = true, maxConcurrent = 1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val first = pool.submit<FetchResult> { client.fetch(url(), 1024) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertSame(FetchResult.Busy, client.fetch(url(), 1024))
            assertTrue(first.get(10, TimeUnit.SECONDS) is FetchResult.Ok)
            assertTrue("la place est rendue", client.fetch(url(), 1024) is FetchResult.Ok)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `system proxy settings are ignored, a proxy would resolve names itself and bypass the guard`() {
        val keys = listOf("http.proxyHost", "http.proxyPort", "http.nonProxyHosts")
        val saved = keys.associateWith { System.getProperty(it) }
        try {
            System.setProperty("http.proxyHost", "127.0.0.1")
            System.setProperty("http.proxyPort", "9") // personne n'écoute : un client qui l'utiliserait échouerait
            System.setProperty("http.nonProxyHosts", "")
            fake.handler = { respondText("direct") }
            assertEquals("direct", String((local().fetch(url(), 1024) as FetchResult.Ok).body))
        } finally {
            saved.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) }
        }
    }

    @Test
    fun `the name is resolved once, and the connection goes to the address that was checked`() {
        // Un nom qui change de réponse (« DNS rebinding ») : permis la première fois, interne la seconde.
        var calls = 0
        val flipping = HostResolver { host ->
            calls++
            if (host == "rebind.example.invalid") listOf(java.net.InetAddress.getByName(if (calls == 1) "127.0.0.1" else "10.0.0.1")) else TestResolver.resolve(host)
        }
        fake.handler = { respondText("verifiée") }
        val result = GuardedClient(flipping, allowLoopback = true, connectTimeoutMs = 500).fetch("http://rebind.example.invalid:${fake.port}/x".toHttpUrl(), 1024)
        assertEquals("verifiée", String((result as FetchResult.Ok).body))
        assertEquals("une seule résolution : la connexion ne refait pas de requête DNS", 1, calls)
        // Avec une redirection : une résolution par adresse lue, pas plus.
        calls = 0
        fake.handler = { if (request.local.uri == "/x") { response.header(HttpHeaders.Location, "/y"); respond(HttpStatusCode.Found) } else respondText("fin") }
        GuardedClient(flipping, allowLoopback = true, connectTimeoutMs = 500).fetch("http://example.invalid:${fake.port}/x".toHttpUrl(), 1024)
        assertEquals(2, calls)
    }

    @Test
    fun `a streamed read hands the body over as it comes, within the limit, and names itself`() {
        var agent: String? = null
        fake.handler = { agent = request.headers[HttpHeaders.UserAgent]; respondText("a".repeat(10_000)) }
        val ok = local().read(url(), 64 * 1024) { status, input -> status to input.readBytes().size }
        assertEquals(200 to 10_000, (ok as ReadResult.Done).status to ok.value.second)
        assertEquals("Tayef/1.0 (Linux; Web)", agent)
        assertSame(ReadResult.TooLarge, local().read(url(), 1_000) { _, input -> input.readBytes().size })
        // Une erreur de lecture (JSON coupé…) n'est pas un refus : injoignable ; une erreur du lecteur lui-même ressort telle quelle.
        assertSame(ReadResult.Unreachable, local().read(url(), 64 * 1024) { _, _ -> throw java.io.IOException("illisible") })
        val boom = org.junit.Assert.assertThrows(IllegalStateException::class.java) { local().read(url(), 64 * 1024) { _, _ -> throw IllegalStateException("bug") } }
        assertEquals("bug", boom.message)
    }

    @Test
    fun `a read in progress is cut on the network by its handle, a blocked thread would never wake up`() {
        fake.handler = { respondTextWriter { repeat(600) { write("x"); flush(); delay(50) } } }
        val handle = CancelHandle()
        val pool = Executors.newSingleThreadExecutor()
        try {
            val start = System.nanoTime()
            val result = pool.submit<ReadResult<Int>> { GuardedClient(TestResolver, allowLoopback = true, callTimeoutMs = 60_000, readTimeoutMs = 60_000).read(url(), 1024 * 1024, handle) { _, input -> input.readBytes().size } }
            Thread.sleep(500)
            handle.cancel()
            assertSame(ReadResult.Unreachable, result.get(10, TimeUnit.SECONDS))
            assertTrue("coupée tout de suite", System.nanoTime() - start < 5_000_000_000L)
            // Un handle déjà annulé : rien n'est lu du tout.
            fake.requests.clear()
            assertSame(ReadResult.Unreachable, local().read(url(), 1024, handle) { _, input -> input.readBytes().size })
            assertTrue(fake.requests.isEmpty())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `a name that does not resolve is unreachable, not blocked`() {
        assertSame(FetchResult.Unreachable, local().fetch("http://inconnu.example.invalid/x".toHttpUrl(), 1024))
    }
}
