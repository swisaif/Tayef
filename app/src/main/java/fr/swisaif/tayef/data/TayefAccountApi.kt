package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.sync.SyncLimits
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
data class DeviceCodeRequest(val name: String)

/** Les deux codes sont des secrets de courte durée : jamais dans un journal. */
@Serializable
data class DeviceCodeResponse(val deviceCode: String, val userCode: String, val expiresIn: Int, val interval: Int) {
    override fun toString(): String = "DeviceCodeResponse(<masqué>)"
}

@Serializable
data class DeviceTokenRequest(val deviceCode: String) {
    override fun toString(): String = "DeviceTokenRequest(<masqué>)"
}

@Serializable
data class DeviceTokenResponse(val token: String) {
    override fun toString(): String = "DeviceTokenResponse(<masqué>)"
}

@Serializable
data class DeviceMeResponse(val accountId: Long, val email: String, val device: String)

/** Une reprise échangée avec le serveur (format de `ProgressRecord` ; le serveur ignore [sourceId] et ne le renvoie pas). */
@Serializable
data class TayefProgressChange(
    val type: ProgressType,
    val contentId: String,
    val seriesId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val completed: Boolean = false,
    val updatedAt: Long = 0L,
    val title: String? = null,
    val image: String? = null,
    val extension: String? = null,
    val next: EpisodeRef? = null,
    val sourceId: String? = null,
) {
    /** Rangé sous la source **locale** de la box, quel que soit ce que le serveur a envoyé. */
    fun toRecord(sourceId: String) = ProgressRecord(
        sourceId, type, contentId, seriesId, season, episode, positionMs, durationMs, completed, updatedAt, title, image, extension, next,
    )

    /** Dans les limites du serveur ([SyncLimits]) : sinon il refuse **tout** l'envoi qui le contient (#230). */
    fun withinLimits(): Boolean =
        SyncLimits.progress(contentId, seriesId, season, episode, positionMs, durationMs, updatedAt, title, image, extension, next)

    companion object {
        fun from(record: ProgressRecord) = TayefProgressChange(
            record.type, record.contentId, record.seriesId, record.season, record.episode, record.positionMs, record.durationMs,
            record.completed, record.updatedAt, record.title, record.image, record.extension, record.next, record.sourceId,
        )

        /**
         * Ce qui part au serveur (#230) : affiche, extension, saison, épisode ou épisode suivant hors limites retirés de
         * l'envoi (la box garde les siens), titre sans caractère nul et coupé ; `null` si la reprise elle-même ne peut pas partir (identifiant,
         * position, durée ou heure hors limites). Aucune valeur n'est inventée ni ramenée dans les limites.
         */
        fun forUpload(record: ProgressRecord): TayefProgressChange? = from(record).let { raw ->
            raw.copy(
                season = raw.season?.takeIf { SyncLimits.number(it) },
                episode = raw.episode?.takeIf { SyncLimits.number(it) },
                title = raw.title?.let(SyncLimits::cleanTitle),
                image = raw.image?.takeIf { SyncLimits.image(it) },
                extension = raw.extension?.takeIf { SyncLimits.extension(it) },
                next = raw.next?.takeIf { SyncLimits.next(it) },
            )
        }.takeIf { it.withinLimits() }
    }
}

/** Un favori échangé avec le serveur : champs de [FavoriteItem], heure de l'appareil et suppression. */
@Serializable
data class TayefFavoriteChange(
    val type: ContentType,
    val id: String,
    val title: String = "",
    val image: String? = null,
    val extension: String? = null,
    val updatedAt: Long = 0L,
    val deleted: Boolean = false,
    val sourceId: String? = null,
) {
    /** Dans les limites du serveur ([SyncLimits]) : sinon il refuse **tout** l'envoi qui le contient (#230). */
    fun withinLimits(): Boolean = SyncLimits.favorite(id, title, deleted, updatedAt, image, extension)

    companion object {
        fun from(change: FavoriteSyncChange) = TayefFavoriteChange(
            change.type, change.id, change.title, change.image, change.extension, change.updatedAt, change.deleted, change.sourceId,
        )

        /**
         * Ce qui part au serveur (#230) : affiche ou extension hors limites retirées de l'envoi, titre sans caractère nul et
         * coupé ; `null` si le favori ne peut pas partir (identifiant hors limites, favori sans titre).
         */
        fun forUpload(change: FavoriteSyncChange): TayefFavoriteChange? = from(change).let { raw ->
            raw.copy(
                title = SyncLimits.cleanTitle(raw.title),
                image = raw.image?.takeIf { SyncLimits.image(it) },
                extension = raw.extension?.takeIf { SyncLimits.extension(it) },
            )
        }.takeIf { it.withinLimits() }
    }

    /** Rangé sous la source **locale** de la box. */
    fun toLocal(sourceId: String) = FavoriteSyncChange(
        sourceId, type, id, title, image, extension, updatedAt, deleted, pending = false,
    )
}

@Serializable
data class TayefProgressBatch(val items: List<TayefProgressChange>)

@Serializable
data class TayefFavoriteBatch(val items: List<TayefFavoriteChange>)

@Serializable
data class TayefProgressPage(val items: List<TayefProgressChange>, val next: Long, val more: Boolean)

@Serializable
data class TayefFavoritePage(val items: List<TayefFavoriteChange>, val next: Long, val more: Boolean)

@Serializable
data class TayefWriteResult(val accepted: Int, val ignored: Int)

@Serializable
private data class TayefApiError(val error: String)

/** Réponse refusée ou illisible : [code] est le code d'erreur du serveur (`no_subscription`…), jamais un secret. */
data class TayefApiException(val code: String, val statusCode: Int? = null) : Exception(code) {
    override fun toString(): String = "TayefApiException($code, $statusCode)"
}

sealed interface DeviceTokenPoll {
    data class Granted(val token: String) : DeviceTokenPoll {
        override fun toString(): String = "Granted(<masqué>)"
    }
    data object Pending : DeviceTokenPoll
    data object SlowDown : DeviceTokenPoll
    data object Expired : DeviceTokenPoll
    data object Denied : DeviceTokenPoll
}

/**
 * Appels de la box au serveur Tayef (#171, #170, #203). Interface pour les tests : la vraie mise en œuvre est
 * [TayefAccountApi]. Chaque appel lève [TayefApiException] (réponse refusée ou illisible) ou `IOException` (réseau).
 */
interface TayefAccountClient {
    /** Adresse du site (origine `https://…`) à ouvrir sur un téléphone ou un ordinateur pour valider le code. */
    val serverAddress: String
    suspend fun createDeviceCode(): DeviceCodeResponse
    suspend fun pollDeviceToken(deviceCode: String): DeviceTokenPoll
    suspend fun deviceMe(token: String): DeviceMeResponse
    suspend fun unlinkDevice(token: String)
    suspend fun putProgress(token: String, items: List<TayefProgressChange>): TayefWriteResult
    suspend fun getProgress(token: String, after: Long): TayefProgressPage
    suspend fun putFavorites(token: String, items: List<TayefFavoriteChange>): TayefWriteResult
    suspend fun getFavorites(token: String, after: Long): TayefFavoritePage
}

/**
 * Client réseau du compte Tayef, à délais courts, pour que le serveur ne retarde jamais l'application. Le client OkHttp
 * est dérivé de celui de l'application (même réserve de connexions) ; aucun jeton ni code n'est journalisé.
 */
class TayefAccountApi private constructor(
    private val baseUrl: HttpUrl,
    private val json: Json,
    baseClient: OkHttpClient,
    private val io: CoroutineDispatcher,
) : TayefAccountClient {

    override val serverAddress: String = baseUrl.toString().removeSuffix("/")

    private val client = baseClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    override suspend fun createDeviceCode(): DeviceCodeResponse {
        val response = post("/api/device/code", DeviceCodeRequest(DEVICE_NAME))
        response.requireSuccess()
        val code = decode<DeviceCodeResponse>(response.body)
        if (code.deviceCode.isBlank() || code.userCode.isBlank() || code.expiresIn !in 1..3600 || code.interval !in 1..60) {
            throw TayefApiException("invalid_response", response.status)
        }
        return code
    }

    override suspend fun pollDeviceToken(deviceCode: String): DeviceTokenPoll {
        val response = post("/api/device/token", DeviceTokenRequest(deviceCode))
        if (response.status in 200..299) {
            val token = decode<DeviceTokenResponse>(response.body).token
            if (token.isBlank()) throw TayefApiException("invalid_response", response.status)
            return DeviceTokenPoll.Granted(token)
        }
        return when (response.errorCode()) {
            "authorization_pending" -> DeviceTokenPoll.Pending
            "slow_down" -> DeviceTokenPoll.SlowDown
            "expired_token" -> DeviceTokenPoll.Expired
            "access_denied" -> DeviceTokenPoll.Denied
            else -> throw response.toException()
        }
    }

    override suspend fun deviceMe(token: String): DeviceMeResponse {
        val response = get("/api/device/me", token)
        response.requireSuccess()
        return decode(response.body)
    }

    override suspend fun unlinkDevice(token: String) {
        execute(Request.Builder().url(url("/api/device/me")).header(AUTHORIZATION, "Bearer $token").delete().build())
            .requireSuccess()
    }

    override suspend fun putProgress(token: String, items: List<TayefProgressChange>): TayefWriteResult {
        val response = put("/api/me/progress", token, TayefProgressBatch(items))
        response.requireSuccess()
        return decode<TayefWriteResult>(response.body).validateWriteResult(items.size)
    }

    override suspend fun getProgress(token: String, after: Long): TayefProgressPage {
        val response = get("/api/me/progress", token, after)
        response.requireSuccess()
        return decode(response.body)
    }

    override suspend fun putFavorites(token: String, items: List<TayefFavoriteChange>): TayefWriteResult {
        val response = put("/api/me/favorites", token, TayefFavoriteBatch(items))
        response.requireSuccess()
        return decode<TayefWriteResult>(response.body).validateWriteResult(items.size)
    }

    override suspend fun getFavorites(token: String, after: Long): TayefFavoritePage {
        val response = get("/api/me/favorites", token, after)
        response.requireSuccess()
        return decode(response.body)
    }

    private suspend inline fun <reified T> post(path: String, body: T): ResponseText =
        execute(Request.Builder().url(url(path)).post(encode(body)).build())

    private suspend inline fun <reified T> put(path: String, token: String, body: T): ResponseText =
        execute(Request.Builder().url(url(path)).header(AUTHORIZATION, "Bearer $token").put(encode(body)).build())

    private suspend fun get(path: String, token: String, after: Long? = null): ResponseText {
        val target = url(path).newBuilder().apply {
            after?.let {
                addQueryParameter("after", it.toString())
                addQueryParameter("limit", PAGE_SIZE.toString())
            }
        }.build()
        return execute(Request.Builder().url(target).header(AUTHORIZATION, "Bearer $token").get().build())
    }

    private suspend fun execute(request: Request): ResponseText = withContext(io) {
        client.newCall(request).execute().use { response ->
            ResponseText(response.code, response.body?.string().orEmpty())
        }
    }

    private fun url(path: String): HttpUrl = baseUrl.newBuilder().addPathSegments(path.removePrefix("/")).build()

    private inline fun <reified T> encode(value: T) =
        json.encodeToString(kotlinx.serialization.serializer<T>(), value).toRequestBody(JSON_MEDIA_TYPE)

    private suspend inline fun <reified T> decode(raw: String): T = withContext(io) {
        try {
            json.decodeFromString<T>(raw)
        } catch (_: SerializationException) {
            throw TayefApiException("invalid_response")
        } catch (_: IllegalArgumentException) {
            throw TayefApiException("invalid_response")
        }
    }

    private fun TayefWriteResult.validateWriteResult(requested: Int): TayefWriteResult {
        if (accepted < 0 || ignored < 0 || accepted.toLong() + ignored != requested.toLong()) {
            throw TayefApiException("invalid_response")
        }
        return this
    }

    private class ResponseText(val status: Int, val body: String) {
        fun errorCode(): String? = try {
            ERROR_JSON.decodeFromString<TayefApiError>(body).error
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        fun toException() = TayefApiException(errorCode() ?: "http_error", status)

        fun requireSuccess() {
            if (status !in 200..299) throw toException()
        }
    }

    companion object {
        /** Nom proposé au serveur, affiché à l'utilisateur au moment de valider le code. */
        const val DEVICE_NAME = "Tayef Android TV"
        const val PAGE_SIZE = 200
        private const val AUTHORIZATION = "Authorization"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val ERROR_JSON = Json { ignoreUnknownKeys = true }

        /**
         * `null` si [configuredBaseUrl] n'est pas une origine `https://` sans chemin ni identifiants (aucun serveur
         * choisi pour cette compilation) : la box ne fait alors **aucun** appel et l'écran « Compte Tayef » est masqué.
         */
        fun create(
            configuredBaseUrl: String,
            json: Json,
            baseClient: OkHttpClient,
            io: CoroutineDispatcher = Dispatchers.IO,
        ): TayefAccountApi? = configuredBaseUrl.toTayefBaseUrl()?.let { TayefAccountApi(it, json, baseClient, io) }
    }
}

private fun String.toTayefBaseUrl(): HttpUrl? {
    val parsed = trim().toHttpUrlOrNull() ?: return null
    return parsed.takeIf {
        it.isHttps &&
            it.encodedPath == "/" &&
            it.encodedQuery == null &&
            it.encodedFragment == null &&
            it.username.isEmpty() &&
            it.password.isEmpty()
    }
}
