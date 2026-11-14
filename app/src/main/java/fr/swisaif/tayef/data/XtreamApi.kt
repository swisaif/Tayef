package fr.swisaif.tayef.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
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
import kotlinx.serialization.json.decodeToSequence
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
     * Grosses listes en flux, par lots : les éléments sont décodés un par un et rendus par groupes de [batchSize], de sorte
     * que seul un lot est en mémoire (catalogues de dizaines de Mo sur un boîtier de 2 Go). Les éléments mal formés sont
     * ignorés. Annuler la collecte annule l'appel réseau.
     */
    fun <T : Any> streamList(
        creds: Credentials,
        action: String,
        serializer: KSerializer<T>,
        batchSize: Int = STREAM_BATCH,
    ): Flow<List<T>> = flow {
        val call = client.newCall(Request.Builder().url(urlFor(creds, action, emptyArray())).header("User-Agent", USER_AGENT).build())
        val cancelOnStop = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code)
                val body = response.body ?: throw IOException("Réponse vide du serveur.")
                val items = try {
                    json.decodeToSequence(body.byteStream(), Lenient(serializer))
                } catch (e: SerializationException) {
                    throw IOException("Réponse inattendue du serveur.", e)
                }
                val batch = ArrayList<T>(batchSize)
                val iterator = items.iterator()
                while (true) {
                    val next = try {
                        if (iterator.hasNext()) iterator.next() else break
                    } catch (e: SerializationException) {
                        throw IOException("Réponse inattendue du serveur.", e)
                    }
                    if (next != null) batch += next
                    if (batch.size >= batchSize) {
                        emit(batch.toList())
                        batch.clear()
                    }
                }
                if (batch.isNotEmpty()) emit(batch.toList())
            }
        } finally {
            cancelOnStop?.dispose()
        }
    }.flowOn(Dispatchers.IO)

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
        const val STREAM_BATCH = 500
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
