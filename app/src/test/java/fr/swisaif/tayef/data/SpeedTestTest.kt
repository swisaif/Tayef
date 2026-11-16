package fr.swisaif.tayef.data

import fr.swisaif.tayef.testutil.FakeClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException

/**
 * Ticket #91 : test de débit sur un serveur factice dont chaque lecture fait avancer une horloge factice (aucune attente
 * réelle) : temps de réponse, débit sur le transfert seul, arrêt à 10 s ou à la taille maximale, progression, annulation
 * propre, erreur HTTP. Adresse fictive `example.invalid`.
 */
class SpeedTestTest {

    private val clock = FakeClock()
    private val url = "https://example.invalid/movie/fixture_user/fixture_password_not_real/1.mkv"

    /** Corps infini : 64 Kio par lecture, [stepMs] d'horloge par lecture ; [closed] devient vrai à la fermeture. */
    private class SlowBody(private val clock: FakeClock, private val stepMs: Long, val closed: AtomicBoolean = AtomicBoolean(false)) : Source {
        var reads = 0
        override fun read(sink: Buffer, byteCount: Long): Long {
            reads++
            clock.advance(stepMs)
            val n = minOf(byteCount, 65_536L)
            sink.write(ByteArray(n.toInt()))
            return n
        }

        override fun timeout(): Timeout = Timeout.NONE
        override fun close() = closed.set(true)
    }

    private fun client(code: Int = 200, latencyMs: Long = 150, body: Source): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                clock.advance(latencyMs)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("fictif")
                    .body(body.buffer().asResponseBody("video/x-matroska".toMediaType(), -1))
                    .build()
            },
        ).build()

    @Test
    fun `latency is the wait for headers and the rate is measured on the transfer`() = runBlocking<Unit> {
        val progress = mutableListOf<SpeedTest.Progress>()
        val result = SpeedTest(client(latencyMs = 180, body = SlowBody(clock, stepMs = 50)), clock).run(url) { progress += it }

        assertEquals(180L, result.latencyMs)
        assertTrue("arrêt à 10 s de transfert : ${result.transferMs}", result.transferMs in 10_000L..10_100L)
        assertEquals(result.bytes * 8_000 / result.transferMs, result.bitsPerSecond)
        assertTrue("progression régulière", progress.size >= 30)
        assertTrue(progress.zipWithNext().all { (a, b) -> b.bytes >= a.bytes && b.transferMs >= a.transferMs })
    }

    @Test
    fun `the test stops at the maximum size`() = runBlocking<Unit> {
        val result = SpeedTest(client(body = SlowBody(clock, stepMs = 1)), clock).run(url, maxBytes = 1_000_000)
        assertEquals(1_000_000L, result.bytes)
    }

    @Test
    fun `an http error is reported`() = runBlocking<Unit> {
        val error = assertThrows(HttpStatusException::class.java) {
            runBlocking { SpeedTest(client(code = 404, body = SlowBody(clock, stepMs = 1)), clock).run(url) }
        }
        assertEquals(404, error.code)
    }

    @Test
    fun `cancelling stops the download and closes the connection`() = runBlocking<Unit> {
        val body = SlowBody(clock, stepMs = 0)
        val test = async(Dispatchers.Default) {
            SpeedTest(client(body = body), clock).run(url, maxMs = Long.MAX_VALUE, maxBytes = Long.MAX_VALUE)
        }
        withTimeout(10_000) {
            while (body.reads < 50) kotlinx.coroutines.delay(1)
        }
        test.cancel()
        assertThrows(CancellationException::class.java) { runBlocking { test.await() } }
        withTimeout(5_000) {
            while (!body.closed.get()) kotlinx.coroutines.delay(1)
        }
        val readsAfter = body.reads
        kotlinx.coroutines.delay(50)
        assertEquals("plus aucune lecture après l'annulation", readsAfter, body.reads)
    }
}
