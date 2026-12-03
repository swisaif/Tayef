package fr.swisaif.tayef.data

import fr.swisaif.tayef.BuildConfig
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit

@Serializable
data class DeviceCodeRequest(val name: String)

@Serializable
data class DeviceCodeResponse(val deviceCode: String, val userCode: String, val expiresIn: Int, val interval: Int)

@Serializable
data class DeviceTokenRequest(val deviceCode: String)

@Serializable
data class DeviceTokenResponse(val token: String)

@Serializable
data class DeviceMeResponse(val accountId: Long, val email: String, val device: String)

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
    fun toRecord(sourceId: String) = ProgressRecord(
        sourceId, type, contentId, seriesId, season, episode, positionMs, durationMs, completed, updatedAt, title, image, extension, next,
    )

    companion object {
        fun from(record: ProgressRecord) = TayefProgressChange(
            record.type, record.contentId, record.seriesId, record.season, record.episode, record.positionMs, record.durationMs,
            record.completed, record.updatedAt, record.title, record.image, record.extension, record.next, record.sourceId,
        )
    }
}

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
    companion object {
        fun from(change: FavoriteSyncChange) = TayefFavoriteChange(
            change.type, change.id, change.title, change.image, change.extension, change.updatedAt, change.deleted, change.sourceId,
        )
    }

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

data class TayefApiException(val code: String, val statusCode: Int? = null) : Exception(code) {
    override fun toString(): String = "TayefApiException($code)"
}

sealed interface DeviceTokenPoll {
    data class Granted(val token: String) : DeviceTokenPoll
    data object Pending : DeviceTokenPoll
    data object SlowDown : DeviceTokenPoll
    data object Expired : DeviceTokenPoll
    data object Denied : DeviceTokenPoll
}

/** Client réseau dédié, à délais courts, pour que l'API du compte ne retarde jamais le lecteur Xtream. */
class TayefAccountApi(
    configuredBaseUrl: String = BuildConfig.TAYEF_SERVER_BASE_URL,
    private val json: Json,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val baseUrl = configuredBaseUrl.toTayefBaseUrl()
    val serverAddress: String? = baseUrl?.toString()?.removeSuffix("/")

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun createDeviceCode(): DeviceCodeResponse {
        val response = post("/api/device/code", DeviceCodeRequest("Tayef Android TV"))
        response.requireSuccess()
        val code = decode<DeviceCodeResponse>(response.body)
        if (code.deviceCode.isBlank() || code.userCode.isBlank() || code.expiresIn !in 1..3600 || code.interval !in 1..60) {
            throw TayefApiException("invalid_response", response.status)
        }
        return code
    }

    suspend fun pollDeviceToken(deviceCode: String): DeviceTokenPoll {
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

    suspend fun deviceMe(token: String): DeviceMeResponse {
        val response = get("/api/device/me", token)
        response.requireSuccess()
        return decode(response.body)
    }

    suspend fun unlinkDevice(token: String) {
        val response = execute(
            Request.Builder().url(url("/api/device/me")).header("Authorization", "Bearer $token").delete().build(),
        )
        response.requireSuccess()
    }

    suspend fun putProgress(token: String, records: List<ProgressRecord>): TayefWriteResult {
        val body = TayefProgressBatch(records.map(TayefProgressChange::from))
        val response = put("/api/me/progress", token, body)
        response.requireSuccess()
        return decode<TayefWriteResult>(response.body).validateWriteResult(records.size)
    }

    suspend fun getProgress(token: String, after: Long): TayefProgressPage {
        val response = get("/api/me/progress", token, after)
        response.requireSuccess()
        return decode(response.body)
    }

    suspend fun putFavorites(token: String, changes: List<FavoriteSyncChange>): TayefWriteResult {
        val body = TayefFavoriteBatch(changes.map(TayefFavoriteChange::from))
        val response = put("/api/me/favorites", token, body)
        response.requireSuccess()
        return decode<TayefWriteResult>(response.body).validateWriteResult(changes.size)
    }

    suspend fun getFavorites(token: String, after: Long): TayefFavoritePage {
        val response = get("/api/me/favorites", token, after)
        response.requireSuccess()
        return decode(response.body)
    }

    private suspend inline fun <reified T> post(path: String, body: T): ResponseText =
        execute(Request.Builder().url(url(path)).post(encode(body)).build())

    private suspend inline fun <reified T> put(path: String, token: String, body: T): ResponseText =
        execute(
            Request.Builder().url(url(path)).header("Authorization", "Bearer $token")
                .put(encode(body)).build(),
        )

    private suspend fun get(path: String, token: String, after: Long? = null): ResponseText {
        val target = url(path).newBuilder().apply {
            after?.let {
                addQueryParameter("after", it.toString())
                addQueryParameter("limit", "200")
            }
        }.build()
        return execute(Request.Builder().url(target).header("Authorization", "Bearer $token").get().build())
    }

    private suspend fun execute(request: Request): ResponseText = withContext(io) {
        client.newCall(request).execute().use { response ->
            ResponseText(response.code, response.body?.string().orEmpty())
        }
    }

    private fun url(path: String): HttpUrl =
        (baseUrl ?: throw TayefApiException("not_configured")).newBuilder().addPathSegments(path.removePrefix("/")).build()

    private suspend inline fun <reified T> encode(value: T) = withContext(io) {
        json.encodeToString(kotlinx.serialization.serializer<T>(), value).toRequestBody(JSON_MEDIA_TYPE)
    }

    private suspend inline fun <reified T> decode(raw: String): T = withContext(io) {
        try {
            json.decodeFromString<T>(raw)
        } catch (_: kotlinx.serialization.SerializationException) {
            throw TayefApiException("invalid_response")
        }
    }

    private fun TayefWriteResult.validateWriteResult(requested: Int): TayefWriteResult {
        if (accepted < 0 || ignored < 0 || accepted.toLong() + ignored != requested.toLong()) {
            throw TayefApiException("invalid_response")
        }
        return this
    }

    private data class ResponseText(val status: Int, val body: String) {
        fun errorCode(): String? = try {
            kotlinx.serialization.json.Json.decodeFromString<TayefApiError>(body).error
        } catch (_: kotlinx.serialization.SerializationException) {
            null
        }

        fun toException() = TayefApiException(errorCode() ?: "http_error", status)

        fun requireSuccess() {
            if (status !in 200..299) throw toException()
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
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
