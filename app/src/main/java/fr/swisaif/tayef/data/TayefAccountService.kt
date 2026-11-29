package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import java.io.IOException
import kotlin.math.min
import java.util.concurrent.atomic.AtomicInteger

sealed interface TayefAccountUiState {
    data object Loading : TayefAccountUiState
    data object Unconfigured : TayefAccountUiState
    data object Unlinked : TayefAccountUiState
    data object Linking : TayefAccountUiState
    data class Pairing(val userCode: String, val serverAddress: String, val expiresAtMs: Long) : TayefAccountUiState
    data class Linked(val email: String, val device: String) : TayefAccountUiState
    data class Failed(val code: String) : TayefAccountUiState
}

data class TayefSyncStatus(
    val running: Boolean = false,
    val lastCompletedAtMs: Long? = null,
    val errorCode: String? = null,
)

/** Device-code linking and best-effort synchronization. All network calls use the account client's short IO timeouts. */
class TayefAccountService(
    private val scope: CoroutineScope,
    private val api: TayefAccountApi,
    private val store: TayefAccountStore,
    private val repository: XtreamRepository,
    private val progress: ProgressRepository,
    private val favorites: DataStoreFavoritesRepository,
    private val playbackActive: StateFlow<Boolean>,
    private val clock: Clock,
) {
    private val _state = MutableStateFlow<TayefAccountUiState>(TayefAccountUiState.Loading)
    val state: StateFlow<TayefAccountUiState> = _state.asStateFlow()

    private val _syncStatus = MutableStateFlow(TayefSyncStatus())
    val syncStatus: StateFlow<TayefSyncStatus> = _syncStatus.asStateFlow()
    private val syncMutex = Mutex()
    private val pairingGeneration = AtomicInteger()
    private var observedSourceId: String? = null

    init {
        scope.launch {
            combine(store.link, repository.sourceIdFlow) { link, sourceId -> link to sourceId }
                .collect { (link, sourceId) ->
                    if (sourceId != null && observedSourceId != null && sourceId != observedSourceId) pairingGeneration.incrementAndGet()
                    if (sourceId != null) observedSourceId = sourceId
                    when {
                        link == null -> _state.value = if (api.serverAddress == null) TayefAccountUiState.Unconfigured else TayefAccountUiState.Unlinked
                        sourceId != null && sourceId != link.sourceId -> {
                            unlink()
                            _state.value = if (api.serverAddress == null) TayefAccountUiState.Unconfigured else TayefAccountUiState.Unlinked
                        }
                        else -> _state.value = TayefAccountUiState.Linked(link.email, link.device)
                    }
                }
        }
    }

    val serverAddress: String? get() = api.serverAddress

    suspend fun startLink() {
        val generation = pairingGeneration.incrementAndGet()
        val sourceId = repository.sourceId?.takeIf(String::isNotBlank)
        if (sourceId == null) {
            _state.value = TayefAccountUiState.Failed("no_source")
            return
        }
        if (api.serverAddress == null) {
            _state.value = TayefAccountUiState.Unconfigured
            return
        }

        _state.value = TayefAccountUiState.Linking
        try {
            val code = api.createDeviceCode()
            if (pairingGeneration.get() != generation) return
            val expiresAtElapsed = clock.elapsedMs() + code.expiresIn * 1000L
            _state.value = TayefAccountUiState.Pairing(code.userCode, api.serverAddress, clock.nowMs() + code.expiresIn * 1000L)
            var intervalSeconds = code.interval
            while (clock.elapsedMs() < expiresAtElapsed) {
                if (pairingGeneration.get() != generation) return
                if (repository.sourceId != sourceId) {
                    _state.value = TayefAccountUiState.Failed("source_changed")
                    return
                }
                delay(min(intervalSeconds * 1000L, expiresAtElapsed - clock.elapsedMs()))
                if (clock.elapsedMs() >= expiresAtElapsed) break
                if (pairingGeneration.get() != generation) return
                when (val poll = api.pollDeviceToken(code.deviceCode)) {
                    DeviceTokenPoll.Pending -> Unit
                    DeviceTokenPoll.SlowDown -> intervalSeconds += 5
                    DeviceTokenPoll.Expired -> {
                        if (pairingGeneration.get() == generation) _state.value = TayefAccountUiState.Failed("expired_token")
                        return
                    }
                    DeviceTokenPoll.Denied -> {
                        if (pairingGeneration.get() == generation) _state.value = TayefAccountUiState.Failed("access_denied")
                        return
                    }
                    is DeviceTokenPoll.Granted -> {
                        if (pairingGeneration.get() != generation) return
                        if (repository.sourceId != sourceId) {
                            _state.value = TayefAccountUiState.Failed("source_changed")
                            return
                        }
                        val me = api.deviceMe(poll.token)
                        if (pairingGeneration.get() != generation) return
                        if (repository.sourceId != sourceId) {
                            _state.value = TayefAccountUiState.Failed("source_changed")
                            return
                        }
                        store.saveLink(TayefAccountLink(poll.token, sourceId, me.email, me.device))
                        _state.value = TayefAccountUiState.Linked(me.email, me.device)
                        syncNow()
                        return
                    }
                }
            }
            if (pairingGeneration.get() == generation) _state.value = TayefAccountUiState.Failed("expired_token")
        } catch (e: CancellationException) {
            throw e
        } catch (e: TayefApiException) {
            if (pairingGeneration.get() == generation) _state.value = TayefAccountUiState.Failed(e.code)
        } catch (e: IOException) {
            if (pairingGeneration.get() == generation) _state.value = TayefAccountUiState.Failed("network_error")
        } catch (e: Exception) {
            if (pairingGeneration.get() == generation) _state.value = TayefAccountUiState.Failed("unexpected_error")
        }
    }

    suspend fun unlink() {
        pairingGeneration.incrementAndGet()
        val link = store.currentLink()
        store.clear()
        var unlinkError: String? = null
        try {
            if (link != null && api.serverAddress != null) api.unlinkDevice(link.token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TayefApiException) {
            unlinkError = "unlink_${e.code}"
        } catch (e: IOException) {
            unlinkError = "unlink_network_error"
        } catch (e: Exception) {
            unlinkError = "unlink_unexpected_error"
        }
        _syncStatus.value = unlinkError?.let { TayefSyncStatus(errorCode = it) } ?: TayefSyncStatus()
        _state.value = if (api.serverAddress == null) TayefAccountUiState.Unconfigured else TayefAccountUiState.Unlinked
    }

    fun requestSync() {
        scope.launch { syncNow() }
    }

    suspend fun syncNow() {
        if (playbackActive.value || api.serverAddress == null || !syncMutex.tryLock()) return
        _syncStatus.value = _syncStatus.value.copy(running = true, errorCode = null)
        try {
            val completed = withContext(Dispatchers.IO) {
                val sourceId = repository.sourceId?.takeIf(String::isNotBlank) ?: return@withContext false
                val link = store.currentLink() ?: return@withContext false
                if (link.sourceId != sourceId) {
                    store.clear()
                    return@withContext false
                }
                syncProgress(link.token, sourceId) && syncFavorites(link.token, sourceId)
            }
            if (completed) _syncStatus.value = TayefSyncStatus(lastCompletedAtMs = clock.nowMs())
        } catch (e: CancellationException) {
            throw e
        } catch (e: TayefApiException) {
            if (e.statusCode == 401) {
                store.clear()
                _state.value = TayefAccountUiState.Unlinked
                _syncStatus.value = TayefSyncStatus(errorCode = "unauthorized")
            } else {
                _syncStatus.value = TayefSyncStatus(errorCode = e.code)
            }
        } catch (e: IOException) {
            _syncStatus.value = TayefSyncStatus(errorCode = "network_error")
        } catch (e: Exception) {
            _syncStatus.value = TayefSyncStatus(errorCode = "unexpected_error")
        } finally {
            _syncStatus.value = _syncStatus.value.copy(running = false)
            syncMutex.unlock()
        }
    }

    private suspend fun syncProgress(token: String, sourceId: String): Boolean {
        val local = progress.observe(sourceId).first().values.toList()
        val watermark = store.progressWatermark()
        var ignored = false
        local.filter { it.updatedAt >= watermark }.chunked(MAX_BATCH_SIZE).forEach { batch ->
            if (!stillCurrent(sourceId, token)) return false
            if (batch.isNotEmpty() && api.putProgress(token, batch).ignored > 0) ignored = true
        }
        if (!stillCurrent(sourceId, token)) return false
        if (local.isNotEmpty()) store.saveProgressWatermark(maxOf(watermark, local.maxOf(ProgressRecord::updatedAt)))
        if (ignored) store.saveProgressCursor(0L)

        var cursor = store.progressCursor()
        do {
            if (!stillCurrent(sourceId, token)) return false
            val page = api.getProgress(token, cursor)
            validatePage(cursor, page.next, page.more)
            if (!stillCurrent(sourceId, token)) return false
            val current = progress.observe(sourceId).first().values.associateBy { it.key }
            val newer = page.items.map { it.toRecord(sourceId) }
                .filter { incoming -> current[incoming.key]?.updatedAt?.let { it < incoming.updatedAt } ?: true }
            if (newer.isNotEmpty()) progress.upsertAll(newer)
            cursor = page.next
            store.saveProgressCursor(cursor)
        } while (page.more)
        return true
    }

    private suspend fun syncFavorites(token: String, sourceId: String): Boolean {
        val pending = favorites.pendingSyncChanges(sourceId)
        var ignored = false
        pending.chunked(MAX_BATCH_SIZE).forEach { batch ->
            if (!stillCurrent(sourceId, token)) return false
            if (batch.isNotEmpty()) {
                val result = api.putFavorites(token, batch)
                if (result.ignored > 0) {
                    ignored = true
                } else {
                    favorites.acknowledgeSyncChanges(sourceId, batch)
                }
            }
        }
        if (!stillCurrent(sourceId, token)) return false
        if (ignored) store.saveFavoritesCursor(0L)

        var cursor = store.favoritesCursor()
        do {
            if (!stillCurrent(sourceId, token)) return false
            val page = api.getFavorites(token, cursor)
            validatePage(cursor, page.next, page.more)
            if (!stillCurrent(sourceId, token)) return false
            favorites.mergeRemoteChanges(sourceId, page.items.map { it.toLocal(sourceId) })
            cursor = page.next
            store.saveFavoritesCursor(cursor)
        } while (page.more)
        return true
    }

    private suspend fun stillCurrent(sourceId: String, token: String): Boolean {
        if (playbackActive.value || repository.sourceId != sourceId) return false
        val current = store.currentLink()
        return current?.sourceId == sourceId && current.token == token
    }

    private fun validatePage(cursor: Long, next: Long, more: Boolean) {
        if (next < cursor || (more && next == cursor)) throw TayefApiException("invalid_response")
    }

    companion object {
        private const val MAX_BATCH_SIZE = 200
    }
}
