package fr.swisaif.tayef.data

import kotlinx.coroutines.Dispatchers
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

    /** Grosses listes : lecture en flux, les éléments mal formés sont ignorés. */
    suspend fun <T : Any> list(
        creds: Credentials,
        action: String,
        serializer: KSerializer<T>,
        vararg params: Pair<String, String>,
    ): List<T> = request(creds, action, params) { body ->
        json.decodeFromStream(ListSerializer(Lenient(serializer)), body.byteStream()).filterNotNull()
    }

    private suspend fun <R> request(
        creds: Credentials,
        action: String?,
        params: Array<out Pair<String, String>>,
        parse: (ResponseBody) -> R,
    ): R = runInterruptible(Dispatchers.IO) {
        val url = "${creds.server}/player_api.php".toHttpUrl().newBuilder().apply {
            addQueryParameter("username", creds.username)
            addQueryParameter("password", creds.password)
            if (action != null) addQueryParameter("action", action)
            params.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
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
