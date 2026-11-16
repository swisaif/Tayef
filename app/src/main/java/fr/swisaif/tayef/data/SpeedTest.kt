package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.player.StreamLabels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Test de débit (ticket #91) : téléchargement du **début d'un film du serveur de l'utilisateur** (aucun service tiers),
 * pendant [MAX_MS] ou jusqu'à [MAX_BYTES], puis arrêt. Le temps de réponse est l'attente des en-têtes ; le débit est
 * mesuré sur le transfert du corps seulement. Rien n'est enregistré ni journalisé (ni adresse ni identifiant).
 * Annuler la coroutine arrête aussitôt le téléchargement.
 */
class SpeedTest(private val client: OkHttpClient, private val clock: Clock) {

    data class Progress(val bytes: Long, val transferMs: Long, val latencyMs: Long)

    data class Result(val bytes: Long, val transferMs: Long, val latencyMs: Long) {
        /** Débit mesuré en bits par seconde, ou `null` si le transfert n'a pas duré assez pour être mesuré. */
        val bitsPerSecond: Long? get() = StreamLabels.bitsPerSecond(bytes, transferMs)
    }

    suspend fun run(
        url: String,
        maxMs: Long = MAX_MS,
        maxBytes: Long = MAX_BYTES,
        onProgress: (Progress) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        val call = client.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build())
        val cancelOnStop = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        try {
            val start = clock.elapsedMs()
            call.execute().use { response ->
                val answered = clock.elapsedMs()
                val latency = answered - start
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                val input = response.body?.byteStream() ?: throw IOException("Réponse vide du serveur.")
                val buffer = ByteArray(BUFFER_BYTES)
                var bytes = 0L
                var lastReport = answered
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val elapsed = clock.elapsedMs() - answered
                    if (elapsed >= maxMs || bytes >= maxBytes) break
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), maxBytes - bytes).toInt())
                    if (n < 0) break
                    bytes += n
                    val now = clock.elapsedMs()
                    if (now - lastReport >= REPORT_EVERY_MS) {
                        lastReport = now
                        onProgress(Progress(bytes, now - answered, latency))
                    }
                }
                Result(bytes, clock.elapsedMs() - answered, latency)
            }
        } finally {
            cancelOnStop?.dispose()
        }
    }

    companion object {
        const val MAX_MS = 10_000L
        const val MAX_BYTES = 200L * 1024 * 1024
        const val REPORT_EVERY_MS = 250L
        private const val BUFFER_BYTES = 64 * 1024
    }
}
