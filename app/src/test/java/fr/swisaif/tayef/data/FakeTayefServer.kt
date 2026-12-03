package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.sync.SyncLimits
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * Serveur Tayef en mémoire pour les tests de la box (#172), avec les règles du vrai serveur (#170, #171, #203) :
 * la plus récente gagne (`updatedAt` strictement plus grand), heure plus de 5 min dans le futur ramenée à [nowMs],
 * curseur = numéro d'écriture, pages de [pageSize], `sourceId` envoyé ignoré et jamais renvoyé, envoi entier refusé
 * (`400 invalid_item`) dès qu'une valeur sort des limites partagées ([SyncLimits], #230).
 */
class FakeTayefServer(
    var nowMs: Long = 1_000_000L,
    private val pageSize: Int = 200,
) : TayefAccountClient {

    override val serverAddress = "https://example.invalid"

    private class Row<T>(val value: T, val updatedAt: Long, val seq: Long)

    private var seq = 0L
    private val progress = LinkedHashMap<String, Row<TayefProgressChange>>()
    private val favorites = LinkedHashMap<String, Row<TayefFavoriteChange>>()
    private val validTokens: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private var tokenCount = 0

    /** Appels reçus, dans l'ordre (`PUT progress`, `GET progress after=3`…). */
    val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Réponses du sondage du code, dans l'ordre ; la dernière se répète. */
    var polls: MutableList<DeviceTokenPoll> = mutableListOf()
    var offline = false
    var failDeviceMe = false

    /**
     * Refus plus strict que la règle partagée (#230) : un élément pour lequel il rend vrai fait refuser **tout** l'envoi,
     * comme un serveur dont les limites auraient changé.
     */
    var refuseProgress: (TayefProgressChange) -> Boolean = { false }
    var refuseFavorite: (TayefFavoriteChange) -> Boolean = { false }

    /** Erreur rendue par tout envoi (`PUT`), lecture inchangée. */
    var putFailure: TayefApiException? = null

    /** Au-delà, l'envoi est trop gros : `413 payload_too_large`, comme la limite de taille du vrai serveur. */
    var maxItemsPerSend = Int.MAX_VALUE

    /** Identifiants de chaque envoi de reprise reçu, dans l'ordre. */
    val progressBatches: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())

    /** Appelé au début de chaque appel (pour déclencher une lecture en plein milieu, par exemple). */
    var onCall: (String) -> Unit = {}
    val unlinkCalls = AtomicInteger()

    fun grantNextToken(): DeviceTokenPoll.Granted {
        val token = "fixture_device_token_${++tokenCount}_not_real"
        validTokens += token
        return DeviceTokenPoll.Granted(token)
    }

    fun revokeAll() = validTokens.clear()

    /** Un autre compte, ou un serveur remis à zéro : plus aucune reprise ni aucun favori. */
    fun wipe() {
        progress.clear()
        favorites.clear()
    }

    /** Écriture faite depuis le web (même règle que la box). */
    fun webWriteProgress(change: TayefProgressChange): Boolean = writeProgress(change)

    fun webWriteFavorite(change: TayefFavoriteChange): Boolean = writeFavorite(change)

    fun progressOf(contentId: String): TayefProgressChange? = progress.values.firstOrNull { it.value.contentId == contentId }?.value

    fun favoriteOf(id: String): TayefFavoriteChange? = favorites.values.firstOrNull { it.value.id == id }?.value

    private fun call(name: String, token: String? = null) {
        calls += name
        onCall(name)
        if (offline) throw IOException("hors ligne (test)")
        if (token != null && token !in validTokens) throw TayefApiException("unauthorized", 401)
    }

    private fun clamp(updatedAt: Long) = if (updatedAt > nowMs + 5 * 60_000L) nowMs else updatedAt

    private fun writeProgress(change: TayefProgressChange): Boolean {
        val key = "${change.type}:${change.contentId}"
        val clean = change.copy(updatedAt = clamp(change.updatedAt), sourceId = null)
        val previous = progress[key]
        if (previous != null && clean.updatedAt <= previous.updatedAt) return false
        progress.remove(key)
        progress[key] = Row(clean, clean.updatedAt, ++seq)
        return true
    }

    private fun writeFavorite(change: TayefFavoriteChange): Boolean {
        val key = "${change.type}:${change.id}"
        val clean = change.copy(updatedAt = clamp(change.updatedAt), sourceId = null)
        val previous = favorites[key]
        if (previous != null && clean.updatedAt <= previous.updatedAt) return false
        favorites.remove(key)
        favorites[key] = Row(clean, clean.updatedAt, ++seq)
        return true
    }

    override suspend fun createDeviceCode(): DeviceCodeResponse {
        call("POST code")
        return DeviceCodeResponse("fixture_device_code", "ABCDEFGH", expiresIn = 600, interval = 5)
    }

    override suspend fun pollDeviceToken(deviceCode: String): DeviceTokenPoll {
        call("POST token")
        return if (polls.size > 1) polls.removeAt(0) else polls.firstOrNull() ?: DeviceTokenPoll.Pending
    }

    override suspend fun deviceMe(token: String): DeviceMeResponse {
        call("GET me", token)
        if (failDeviceMe) throw IOException("coupure (test)")
        return DeviceMeResponse(1, "ami@example.invalid", "Salon")
    }

    override suspend fun unlinkDevice(token: String) {
        unlinkCalls.incrementAndGet()
        call("DELETE me", token)
        validTokens -= token
    }

    /** Comme le vrai serveur (`SyncService`) : une seule valeur hors limites refuse tout l'envoi, rien n'est écrit. */
    private fun refuseWholeSend(size: Int, valid: Boolean) {
        putFailure?.let { throw it }
        if (size > maxItemsPerSend) throw TayefApiException("payload_too_large", 413)
        if (!valid) throw TayefApiException("invalid_item", 400)
    }

    private fun TayefProgressChange.valid() = !refuseProgress(this) &&
        SyncLimits.progress(contentId, seriesId, season, episode, positionMs, durationMs, updatedAt, title, image, extension, next)

    private fun TayefFavoriteChange.valid() =
        !refuseFavorite(this) && SyncLimits.favorite(id, title, deleted, updatedAt, image, extension)

    override suspend fun putProgress(token: String, items: List<TayefProgressChange>): TayefWriteResult {
        call("PUT progress", token)
        progressBatches += items.map { it.contentId }
        refuseWholeSend(items.size, items.all { it.valid() })
        val accepted = items.count { writeProgress(it) }
        return TayefWriteResult(accepted, items.size - accepted)
    }

    override suspend fun getProgress(token: String, after: Long): TayefProgressPage {
        call("GET progress after=$after", token)
        val rows = progress.values.filter { it.seq > after }.sortedBy { it.seq }
        val page = rows.take(pageSize)
        return TayefProgressPage(page.map { it.value }, page.lastOrNull()?.seq ?: after, rows.size > page.size)
    }

    override suspend fun putFavorites(token: String, items: List<TayefFavoriteChange>): TayefWriteResult {
        call("PUT favorites", token)
        refuseWholeSend(items.size, items.all { it.valid() })
        val accepted = items.count { writeFavorite(it) }
        return TayefWriteResult(accepted, items.size - accepted)
    }

    override suspend fun getFavorites(token: String, after: Long): TayefFavoritePage {
        call("GET favorites after=$after", token)
        val rows = favorites.values.filter { it.seq > after }.sortedBy { it.seq }
        val page = rows.take(pageSize)
        return TayefFavoritePage(page.map { it.value }, page.lastOrNull()?.seq ?: after, rows.size > page.size)
    }
}
