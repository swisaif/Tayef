package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.progress.ProgressRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import kotlin.math.min

/** Ce que l'écran « Compte Tayef » affiche. */
sealed interface TayefAccountUiState {
    /** Liaison pas encore lue (premier instant après le démarrage). */
    data object Loading : TayefAccountUiState

    /** Aucun serveur pour cette compilation : l'écran est masqué et la box ne fait aucun appel. */
    data object Unconfigured : TayefAccountUiState
    data object Unlinked : TayefAccountUiState
    data object Linking : TayefAccountUiState

    /** Code à saisir sur le site (secret de courte durée : affiché, jamais journalisé). */
    data class Pairing(val userCode: String, val serverAddress: String) : TayefAccountUiState {
        override fun toString(): String = "Pairing(<masqué>)"
    }

    data class Linked(val email: String, val device: String) : TayefAccountUiState
    data class Failed(val code: String) : TayefAccountUiState
}

data class TayefSyncStatus(
    val running: Boolean = false,
    val lastCompletedAtMs: Long? = null,
    val errorCode: String? = null,
)

/** Clé d'une reprise dans une source : type et identifiant (comme le stockage de la progression). */
internal val ProgressRecord.syncKey: String get() = "${type.name}:$contentId"

/**
 * Compte Tayef de la box (#172) : liaison par code affiché (#171) et synchronisation de la reprise et des favoris (#170,
 * jeton de box #203). La box **reste autonome** : sans serveur, sans compte ou sans réseau, tout marche comme avant et
 * aucune erreur n'apparaît ailleurs que dans cet écran.
 *
 * - **Jamais pendant la lecture** : une synchronisation ne démarre pas pendant une lecture et s'arrête entre deux appels
 *   dès qu'une lecture commence ; tout le travail est hors du fil principal ([io]).
 * - **Une seule à la fois** : les demandes ([requestSync]) sont regroupées ; une demande pendant une synchronisation en
 *   relance une seule après.
 * - **Source confirmée à la liaison** : la box n'envoie que la source liée et range ce qu'elle reçoit sous son
 *   `sourceId` local ; changer de source délie la box.
 * - **Reprise** : on envoie ce que le serveur n'a pas encore (version par contenu, [TayefAccountStore.progressKnown]),
 *   puis on lit ses changements depuis le curseur ; « la plus récente gagne » s'applique dans le stockage
 *   ([DataStoreProgressRepository.upsertNewer]). Un envoi ignoré par le serveur (il a plus récent) fait relire depuis le
 *   début, pour que sa version redescende.
 */
class TayefAccountService(
    private val scope: CoroutineScope,
    private val client: TayefAccountClient?,
    private val store: TayefAccountStore,
    sourceIdFlow: Flow<String?>,
    private val currentSourceId: () -> String?,
    private val progress: DataStoreProgressRepository,
    private val favorites: DataStoreFavoritesRepository,
    private val playbackActive: StateFlow<Boolean>,
    private val clock: Clock,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    /** `false` : aucun serveur pour cette compilation. */
    val configured: Boolean get() = client != null

    private val pairing = MutableStateFlow<TayefAccountUiState?>(null)
    private val lock = Any()
    private var pairingJob: Job? = null
    private val syncMutex = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)

    /**
     * Liaison telle qu'enregistrée, gardée en mémoire : ce service est le seul à l'écrire, et chaque écriture la relit
     * ([changeLink]). L'écran ne dépend donc pas du flux du DataStore, qui peut manquer une écriture faite juste après
     * son abonnement (même phénomène que #149, mesuré ici : 1 essai sur 6 sans cette copie).
     */
    private val linkState = MutableStateFlow<TayefAccountLink?>(null)
    private val linkLoaded = MutableStateFlow(false)
    private val linkMutex = Mutex()

    val state: StateFlow<TayefAccountUiState> =
        if (client == null) {
            MutableStateFlow(TayefAccountUiState.Unconfigured)
        } else {
            combine(linkLoaded, linkState, pairing) { loaded, link, pairingState ->
                when {
                    !loaded -> TayefAccountUiState.Loading
                    link != null -> TayefAccountUiState.Linked(link.email, link.device)
                    else -> pairingState ?: TayefAccountUiState.Unlinked
                }
            }.stateIn(scope, SharingStarted.Eagerly, TayefAccountUiState.Loading)
        }

    private val _syncStatus = MutableStateFlow(TayefSyncStatus())
    val syncStatus: StateFlow<TayefSyncStatus> = _syncStatus.asStateFlow()

    init {
        if (client != null) {
            scope.launch(io) {
                changeLink { }
                for (request in requests) runCatchingSync()
            }
            // Changer de source délie la box : ce qu'elle a confirmé à la liaison ne vaut plus.
            scope.launch(io) {
                combine(linkState, sourceIdFlow) { link, sourceId -> link to sourceId }.collect { (link, sourceId) ->
                    if (link != null && sourceId != null && sourceId != link.sourceId) unlinkNow()
                }
            }
        }
    }

    /** Demande une synchronisation en arrière-plan (sans effet sans serveur, sans liaison ou pendant une lecture). */
    fun requestSync() {
        if (client != null) requests.trySend(Unit)
    }

    /** Affiche un code et attend sa validation sur le site ; continue même si l'écran est quitté. */
    fun startLink() {
        val api = client ?: return
        synchronized(lock) {
            pairingJob?.cancel()
            pairingJob = scope.launch(io) { pair(api) }
        }
    }

    /** Abandonne une liaison en cours (le code affiché ne sert plus). */
    fun cancelLink() {
        synchronized(lock) {
            pairingJob?.cancel()
            pairingJob = null
        }
        pairing.value = null
    }

    /** « Délier » depuis l'écran : effacé sur la box tout de suite, serveur prévenu en arrière-plan. */
    fun unlink() {
        scope.launch(io) { unlinkNow() }
    }

    /**
     * Délie la box : la liaison est effacée ici avant de rendre la main ; le serveur est prévenu ensuite, en arrière-plan,
     * sans jamais être attendu (suppression de la source, changement de source).
     */
    suspend fun unlinkNow() {
        cancelLink()
        val removed = changeLink { store.clear() } ?: return
        _syncStatus.value = TayefSyncStatus()
        val api = client ?: return
        scope.launch(io) {
            try {
                api.unlinkDevice(removed.token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: TayefApiException) {
                // 401 : le jeton n'était déjà plus valable (box révoquée ou compte suspendu), rien à défaire.
                if (e.statusCode != 401) _syncStatus.value = TayefSyncStatus(errorCode = UNLINK_FAILED)
            } catch (e: Exception) {
                _syncStatus.value = TayefSyncStatus(errorCode = UNLINK_FAILED)
            }
        }
    }

    private suspend fun pair(api: TayefAccountClient) {
        val sourceId = currentSourceId()
        if (sourceId == null) {
            pairing.value = TayefAccountUiState.Failed("no_source")
            return
        }
        pairing.value = TayefAccountUiState.Linking
        try {
            val code = api.createDeviceCode()
            pairing.value = TayefAccountUiState.Pairing(code.userCode, api.serverAddress)
            val deadline = clock.elapsedMs() + code.expiresIn * 1000L
            var intervalMs = code.interval * 1000L
            while (true) {
                val left = deadline - clock.elapsedMs()
                if (left <= 0) {
                    pairing.value = TayefAccountUiState.Failed("expired_token")
                    return
                }
                sleep(min(intervalMs, left))
                if (currentSourceId() != sourceId) {
                    pairing.value = TayefAccountUiState.Failed("source_changed")
                    return
                }
                when (val poll = api.pollDeviceToken(code.deviceCode)) {
                    DeviceTokenPoll.Pending -> Unit
                    DeviceTokenPoll.SlowDown -> intervalMs += SLOW_DOWN_STEP_MS
                    DeviceTokenPoll.Expired -> {
                        pairing.value = TayefAccountUiState.Failed("expired_token")
                        return
                    }
                    DeviceTokenPoll.Denied -> {
                        pairing.value = TayefAccountUiState.Failed("access_denied")
                        return
                    }
                    is DeviceTokenPoll.Granted -> {
                        // Le jeton n'est rendu qu'une fois : gardé tout de suite, avant tout autre appel. Le compte et le
                        // nom de l'appareil sont lus ensuite, à la synchronisation.
                        changeLink { store.saveLink(TayefAccountLink(poll.token, sourceId)) }
                        favorites.markAllPending(sourceId)
                        _syncStatus.value = TayefSyncStatus()
                        pairing.value = null
                        requestSync()
                        return
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TayefApiException) {
            pairing.value = TayefAccountUiState.Failed(e.code)
        } catch (e: IOException) {
            pairing.value = TayefAccountUiState.Failed(NETWORK_ERROR)
        } catch (e: Exception) {
            pairing.value = TayefAccountUiState.Failed(UNEXPECTED_ERROR)
        }
    }

    /** Une synchronisation complète (reprise puis favoris) ; ne lève jamais, l'issue va dans [syncStatus]. */
    internal suspend fun syncNow() = runCatchingSync()

    private suspend fun runCatchingSync() = syncMutex.withLock {
        val api = client ?: return@withLock
        if (playbackActive.value) return@withLock
        val sourceId = currentSourceId() ?: return@withLock
        val link = store.currentLink() ?: return@withLock
        if (link.sourceId != sourceId) return@withLock
        _syncStatus.value = _syncStatus.value.copy(running = true)
        var next = _syncStatus.value.copy(running = false)
        try {
            if (link.email.isBlank()) {
                val me = api.deviceMe(link.token)
                changeLink { store.updateAccount(link.token, me.email, me.device) }
            }
            // Une section refusée par le serveur (hors 401 et 429) n'empêche pas l'autre ; l'erreur est montrée ensuite.
            var refused: TayefApiException? = null
            suspend fun section(block: suspend () -> Boolean): Boolean = try {
                block()
            } catch (e: TayefApiException) {
                if (e.stopsSync()) throw e
                refused = refused ?: e
                true
            }
            val completed = section { syncProgress(api, link, sourceId) } && section { syncFavorites(api, link, sourceId) }
            refused?.let { throw it }
            if (completed) next = TayefSyncStatus(lastCompletedAtMs = clock.nowMs())
        } catch (e: CancellationException) {
            throw e
        } catch (e: TayefApiException) {
            if (e.statusCode == 401) {
                // Box révoquée ou compte suspendu : la liaison ne sert plus, rien à prévenir côté serveur.
                changeLink { store.clear(link.token) }
                next = TayefSyncStatus(errorCode = "unauthorized")
            } else {
                next = next.copy(errorCode = e.code)
            }
        } catch (e: IOException) {
            next = next.copy(errorCode = NETWORK_ERROR)
        } catch (e: Exception) {
            next = next.copy(errorCode = UNEXPECTED_ERROR)
        } finally {
            _syncStatus.value = next
        }
    }

    private suspend fun syncProgress(api: TayefAccountClient, link: TayefAccountLink, sourceId: String): Boolean {
        val local = progress.observe(sourceId).first().values
        val known = store.progressKnown().toMutableMap()
        known.keys.retainAll(local.mapTo(HashSet()) { it.syncKey })
        var cursor = store.progressCursor()

        // Ce que le serveur refuserait de toute façon (identifiant hors limites…) ne part pas (#230).
        val pending = local.filter { known[it.syncKey] != it.updatedAt }.sortedBy { it.updatedAt }
            .mapNotNull { record -> TayefProgressChange.forUpload(record)?.let { record to it } }
        val sent = Upload<Pair<ProgressRecord, TayefProgressChange>>()
        var sendRefused: TayefApiException? = null
        try {
            val going = upload(pending, sent, { stillCurrent(link, sourceId) }) { batch -> api.putProgress(link.token, batch.map { it.second }) }
            if (!going) return false
        } catch (e: TayefApiException) {
            if (e.stopsSync()) throw e
            sendRefused = e // la lecture continue : ce que le web a écrit arrive quand même
        } finally {
            // Envoyé ou mis de côté : plus renvoyé tant qu'il ne change pas, même si un appel a échoué ensuite.
            sent.settled.forEach { (record, _) -> known[record.syncKey] = record.updatedAt }
            // Ignoré = le serveur a plus récent : relire depuis le début pour que sa version redescende.
            if (sent.ignored > 0) cursor = 0L
            store.saveProgressState(link.token, cursor, known)
        }

        do {
            if (!stillCurrent(link, sourceId)) return false
            val page = api.getProgress(link.token, cursor)
            validatePage(cursor, page.next, page.more)
            if (!stillCurrent(link, sourceId)) return false
            val incoming = page.items.map { it.toRecord(sourceId) }
            val merged = progress.upsertNewer(incoming)
            incoming.forEach { remote ->
                val mine = merged[remote.key]
                // Une heure de la box en avance est ramenée par le serveur à la sienne : notre version, déjà envoyée,
                // reste la plus récente ici ; ne pas la renvoyer à chaque fois.
                val ownClampedEcho = mine != null && mine.updatedAt > remote.updatedAt && known[remote.syncKey] == mine.updatedAt
                if (!ownClampedEcho) known[remote.syncKey] = remote.updatedAt
            }
            cursor = page.next
            store.saveProgressState(link.token, cursor, known)
        } while (page.more)
        sendRefused?.let { throw it }
        return true
    }

    private suspend fun syncFavorites(api: TayefAccountClient, link: TayefAccountLink, sourceId: String): Boolean {
        // Favori sans titre ou à l'identifiant hors limites : ne part pas (#230).
        val pending = favorites.pendingSyncChanges(sourceId)
            .mapNotNull { change -> TayefFavoriteChange.forUpload(change)?.let { change to it } }
        val sent = Upload<Pair<FavoriteSyncChange, TayefFavoriteChange>>()
        var sendRefused: TayefApiException? = null
        try {
            val going = upload(pending, sent, { stillCurrent(link, sourceId) }) { batch -> api.putFavorites(link.token, batch.map { it.second }) }
            if (!going) return false
        } catch (e: TayefApiException) {
            if (e.stopsSync()) throw e
            sendRefused = e
        } finally {
            favorites.acknowledgeSyncChanges(sourceId, sent.settled.map { it.first })
            if (sent.ignored > 0) store.saveFavoritesCursor(link.token, 0L)
        }

        var cursor = store.favoritesCursor()
        do {
            if (!stillCurrent(link, sourceId)) return false
            val page = api.getFavorites(link.token, cursor)
            validatePage(cursor, page.next, page.more)
            if (!stillCurrent(link, sourceId)) return false
            favorites.mergeRemoteChanges(sourceId, page.items.map { it.toLocal(sourceId) })
            cursor = page.next
            store.saveFavoritesCursor(link.token, cursor)
        } while (page.more)
        sendRefused?.let { throw it }
        return true
    }

    /** Ce qu'un envoi a réglé : parti (accepté ou ignoré par le serveur) ou mis de côté (refusé seul). */
    private class Upload<T> {
        val settled = ArrayList<T>()
        var ignored = 0
    }

    /**
     * Envoie [items] par lots de [TayefAccountApi.PAGE_SIZE]. Un lot refusé pour son contenu (`400 invalid_item` : une
     * valeur hors des limites du serveur ; `413` : trop gros) est coupé en deux jusqu'à isoler l'élément refusé, mis de
     * côté (#230) : le reste passe, rien n'est renvoyé en boucle. Faux si la synchronisation doit s'arrêter (lecture,
     * source ou liaison changées) ; ce qui est réglé reste dans [out] même si un appel lève.
     */
    private suspend fun <T> upload(
        items: List<T>,
        out: Upload<T>,
        current: () -> Boolean,
        put: suspend (List<T>) -> TayefWriteResult,
    ): Boolean = items.chunked(TayefAccountApi.PAGE_SIZE).all { batch -> uploadIsolating(batch, out, current, put) }

    private suspend fun <T> uploadIsolating(
        batch: List<T>,
        out: Upload<T>,
        current: () -> Boolean,
        put: suspend (List<T>) -> TayefWriteResult,
    ): Boolean {
        if (!current()) return false
        val result = try {
            put(batch)
        } catch (e: TayefApiException) {
            if (!e.refusesContent()) throw e
            if (batch.size == 1) {
                out.settled += batch
                return true
            }
            val half = batch.size / 2
            return uploadIsolating(batch.subList(0, half), out, current, put) &&
                uploadIsolating(batch.subList(half, batch.size), out, current, put)
        }
        out.settled += batch
        out.ignored += result.ignored
        return true
    }

    private fun TayefApiException.refusesContent() = (statusCode == 400 && code == "invalid_item") || statusCode == 413

    /** Box déliée (401) ou trop d'appels (429) : plus aucun appel dans cette synchronisation. */
    private fun TayefApiException.stopsSync() = statusCode == 401 || statusCode == 429

    private fun stillCurrent(link: TayefAccountLink, sourceId: String): Boolean =
        !playbackActive.value && currentSourceId() == sourceId && linkState.value?.token == link.token

    /** Toute écriture de la liaison passe ici : écrite, relue, puis publiée, dans l'ordre des écritures. */
    private suspend fun <T> changeLink(change: suspend () -> T): T = linkMutex.withLock {
        val result = change()
        linkState.value = store.currentLink()
        linkLoaded.value = true
        result
    }

    private fun validatePage(cursor: Long, next: Long, more: Boolean) {
        if (next < cursor || (more && next == cursor)) throw TayefApiException("invalid_response")
    }

    companion object {
        const val NETWORK_ERROR = "network_error"
        const val UNEXPECTED_ERROR = "unexpected_error"
        const val UNLINK_FAILED = "unlink_failed"
        private const val SLOW_DOWN_STEP_MS = 5_000L
    }
}
