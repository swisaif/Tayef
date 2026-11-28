package fr.swisaif.tayef.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromStream
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.IOException

/** Réponse HTTP d'erreur du serveur (le code permet de distinguer un refus d'authentification). */
class HttpStatusException(val code: Int) : IOException("Le serveur a répondu avec l’erreur $code.")

/** Refus d'authentification explicite de la source : seul cas qui propose « Modifier la source ». */
class AuthRefusedException(message: String = "Identifiants refusés par le serveur.") : IOException(message)

/** Client bas niveau de l'API Xtream Codes (player_api.php). */
class XtreamApi(private val client: OkHttpClient, private val json: Json) {

    /** Petites réponses (compte, fiche film/série, EPG) : on garde l'arbre JSON. */
    suspend fun element(
        creds: Credentials,
        action: String? = null,
        vararg params: Pair<String, String>,
    ): JsonElement = request(creds, action, params) { body -> json.parseToJsonElement(body.string()) }

    /** Comme [element], avec la taille de la réponse en octets (test du guide, ticket #88). */
    suspend fun measuredElement(
        creds: Credentials,
        action: String,
        vararg params: Pair<String, String>,
    ): Pair<JsonElement, Long> = request(creds, action, params) { body ->
        val bytes = body.bytes()
        json.parseToJsonElement(bytes.decodeToString()) to bytes.size.toLong()
    }

    /** Grosses listes : lecture en flux, les éléments mal formés sont ignorés. */
    suspend fun <T : Any> list(
        creds: Credentials,
        action: String,
        serializer: KSerializer<T>,
        vararg params: Pair<String, String>,
    ): List<T> = request(creds, action, params) { body ->
        json.decodeFromStream(ListSerializer(Lenient(serializer)), body.byteStream()).filterNotNull()
    }

    /**
     * Grosses listes en flux, par lots : les éléments sont décodés un par un et rendus par groupes de [batchSize] (le premier
     * de [firstBatchSize] seulement, pour qu'un catalogue vide affiche vite ses premiers contenus). Le décodage garde au plus
     * [STREAM_AHEAD_BATCHES] lots d'avance sur l'écriture (catalogues de dizaines de Mo sur un boîtier de 2 Go). Seuls les
     * champs [fields] sont lus, sans arbre JSON ([JsonListReader], ticket #136) ; les éléments mal formés sont ignorés.
     * Annuler la collecte annule l'appel réseau.
     */
    fun <T : Any> streamList(
        creds: Credentials,
        action: String,
        fields: ListFields<T>,
        batchSize: Int = STREAM_BATCH,
        firstBatchSize: Int = minOf(batchSize, STREAM_FIRST_BATCH),
        /** Ticket #123 : attente du serveur, octets lus, durée de lecture ; `null` = aucune mesure. */
        stats: StreamStats? = null,
    ): Flow<List<T>> = flow {
        val call = client.newCall(Request.Builder().url(urlFor(creds, action, emptyArray())).header("User-Agent", USER_AGENT).build())
        val cancelOnStop = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        try {
            val requested = System.nanoTime()
            call.execute().use { response ->
                val answered = System.nanoTime()
                stats?.onResponse((answered - requested) / NANOS_PER_MS)
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                val body = response.body ?: throw IOException("Réponse vide du serveur.")
                val input = if (stats == null) body.byteStream() else CountingInput(body.byteStream(), stats)
                val reader = JsonListReader(input, fields.names)
                val batch = ArrayList<T>(firstBatchSize)
                var limit = firstBatchSize
                while (true) {
                    val values = reader.next() ?: break
                    batch += fields.build(values)
                    if (batch.size >= limit) {
                        emit(batch.toList())
                        batch.clear()
                        limit = batchSize
                    }
                }
                if (batch.isNotEmpty()) emit(batch.toList())
                if (input is CountingInput) input.report()
                stats?.onStreamEnd((System.nanoTime() - answered) / NANOS_PER_MS)
            }
        } finally {
            cancelOnStop?.dispose()
        }
    }.buffer(STREAM_AHEAD_BATCHES).flowOn(Dispatchers.IO)

    private fun urlFor(creds: Credentials, action: String?, params: Array<out Pair<String, String>>) =
        "${creds.server}/player_api.php".toHttpUrl().newBuilder().apply {
            addQueryParameter("username", creds.username)
            addQueryParameter("password", creds.password)
            if (action != null) addQueryParameter("action", action)
            params.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

    private suspend fun <R> request(
        creds: Credentials,
        action: String?,
        params: Array<out Pair<String, String>>,
        parse: (ResponseBody) -> R,
    ): R = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url(urlFor(creds, action, params)).header("User-Agent", USER_AGENT).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            val body = response.body ?: throw IOException("Réponse vide du serveur.")
            try {
                parse(body)
            } catch (e: SerializationException) {
                throw IOException("Réponse inattendue du serveur.", e)
            }
        }
    }

    private companion object {
        /**
         * Éléments par lot, donc par transaction d'écriture et par calcul réparti sur les cœurs (tickets #128, #134) :
         * 10 000, cinq fois moins de lots qu'avec 2 000.
         */
        const val STREAM_BATCH = 10_000

        /** Premier lot, petit : un catalogue vide affiche ses premiers contenus sans attendre 10 000 éléments (#134). */
        const val STREAM_FIRST_BATCH = 1_000

        /**
         * Lots décodés d'avance au plus, en attente d'écriture (#134). Sans limite, le flux en gardait jusqu'à 64 (le tampon
         * par défaut de `flowOn`), soit toute une liste de films en mémoire avec des lots de 10 000.
         */
        const val STREAM_AHEAD_BATCHES = 2
        const val NANOS_PER_MS = 1_000_000L
    }

    /** Compte les octets lus du corps (ticket #123) et les signale tous les [STEP] octets, jamais à chaque lecture. */
    private class CountingInput(private val inner: java.io.InputStream, private val stats: StreamStats) : java.io.FilterInputStream(inner) {
        private var total = 0L
        private var reported = 0L

        override fun read(): Int = super.read().also { if (it >= 0) count(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it.toLong()) }

        private fun count(n: Long) {
            total += n
            if (total - reported >= STEP) report()
        }

        fun report() {
            reported = total
            stats.onBytes(total)
        }

        companion object {
            const val STEP = 512L * 1024L
        }
    }

    private class Lenient<T : Any>(private val delegate: KSerializer<T>) : KSerializer<T?> {
        override val descriptor: SerialDescriptor = delegate.descriptor

        override fun deserialize(decoder: Decoder): T? {
            val input = decoder as? JsonDecoder ?: return null
            val element = input.decodeJsonElement()
            return try {
                input.json.decodeFromJsonElement(delegate, element)
            } catch (e: Exception) {
                null
            }
        }

        override fun serialize(encoder: Encoder, value: T?) = throw UnsupportedOperationException()
    }
}
