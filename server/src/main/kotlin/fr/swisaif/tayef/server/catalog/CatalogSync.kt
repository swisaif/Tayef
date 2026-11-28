package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.JsonListReader
import fr.swisaif.tayef.data.ListFields
import fr.swisaif.tayef.data.StreamFields
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.catalog.CatchUp
import fr.swisaif.tayef.server.net.CancelHandle
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.ReadResult
import fr.swisaif.tayef.server.subscription.CredentialException
import fr.swisaif.tayef.server.subscription.SubscriptionChangeListener
import fr.swisaif.tayef.server.subscription.SubscriptionSource
import fr.swisaif.tayef.server.subscription.playerApiUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.InputStream

/** État de la copie du catalogue d'un compte, sans aucune adresse ni message du fournisseur. */
class CatalogStatus(val state: String, val lastSyncAtMs: Long?, val liveCount: Int, val lastFailure: String?)

sealed interface RefreshResult {
    data object Started : RefreshResult

    /** Une synchronisation est déjà en cours : la demande s'y joint. */
    data object AlreadyRunning : RefreshResult

    class TooSoon(val retryAfterMs: Long) : RefreshResult

    data object NoSubscription : RefreshResult
}

/**
 * Synchronisation de la copie du catalogue du Direct (ticket #164, ADR-151-05) : catégories puis chaînes du fournisseur de
 * l'abonnement, lues **en flux** par le [GuardedClient] (adresse gardée, délais, taille bornée) avec `JsonListReader` et
 * `StreamFields.LIVE` de `shared` (les mêmes règles que la box), écrites par lots dans **une transaction** qui remplace
 * l'ancienne copie : un échec la laisse intacte.
 *
 * - Une seule synchronisation à la fois par compte ; au plus [maxConcurrentSyncs] en tout (la base a un nombre limité de
 *   connexions : une synchronisation en garde une pendant le téléchargement).
 * - Lancée par le serveur, jamais par la requête (la requête est annulée quand sa réponse est partie) : portée propre, fermée à
 *   l'arrêt.
 * - Déclenchée après l'enregistrement de l'abonnement, par [syncDue] (au plus toutes les [refreshMs], un échec n'est retenté
 *   qu'après [retryAfterFailureMs]) et par [refresh] (au plus une fois par [minManualIntervalMs] et par compte).
 * - Seuls les comptes **actifs** sont synchronisés.
 * - Tout échec est attrapé dans la tâche : seul le type de l'exception est journalisé (le message de PostgreSQL peut contenir
 *   des valeurs, donc l'adresse d'un logo) ; l'état « en cours » reste en mémoire, un redémarrage ne le laisse jamais bloqué.
 */
class CatalogSync(
    private val source: suspend (accountId: Long) -> SubscriptionSource?,
    private val store: CatalogStore,
    private val http: GuardedClient,
    private val clock: Clock,
    private val refreshMs: Long = 12L * 60 * 60 * 1000,
    private val retryAfterFailureMs: Long = 60L * 60 * 1000,
    private val minManualIntervalMs: Long = 5L * 60 * 1000,
    maxConcurrentSyncs: Int = 2,
    private val batchSize: Int = 500,
    private val maxStreamBytes: Long = 64L * 1024 * 1024,
    private val maxStreams: Int = 250_000,
    /** Appelé après chaque lot écrit (les tests s'en servent pour prouver la lecture en flux). */
    private val onBatchWritten: () -> Unit = {},
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : SubscriptionChangeListener {

    private val log = LoggerFactory.getLogger(CatalogSync::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val slots = Semaphore(maxConcurrentSyncs)
    private val jobs = HashMap<Long, Job>()
    private val lastManual = HashMap<Long, Long>()

    // ------------------------------------------------------------------ Déclenchement

    /** Lance une synchronisation du compte si aucune n'est en cours ; vrai si elle vient d'être lancée. */
    fun request(accountId: Long): Boolean = synchronized(jobs) {
        if (jobs[accountId]?.isActive == true) return false
        val job = scope.launch(start = CoroutineStart.LAZY) { runSafely(accountId) }
        jobs[accountId] = job
        job.invokeOnCompletion { synchronized(jobs) { if (jobs[accountId] === job) jobs.remove(accountId) } }
        job.start()
        true
    }

    /** « Rafraîchir » : une synchronisation maintenant, au plus une fois par [minManualIntervalMs] et par compte. */
    suspend fun refresh(accountId: Long): RefreshResult {
        if (withContext(io) { store.sourceId(accountId) } == null) return RefreshResult.NoSubscription
        if (isRunning(accountId)) return RefreshResult.AlreadyRunning
        val now = clock.nowMs()
        synchronized(lastManual) {
            val last = lastManual[accountId]
            if (last != null && now - last < minManualIntervalMs) return RefreshResult.TooSoon(minManualIntervalMs - (now - last))
            lastManual[accountId] = now
        }
        return if (request(accountId)) RefreshResult.Started else RefreshResult.AlreadyRunning
    }

    /** Lance les synchronisations dues (comptes actifs seulement) ; rend leur nombre. Les tests l'appellent directement. */
    suspend fun syncDue(): Int {
        val now = clock.nowMs()
        val due = withContext(io) { store.dueAccounts(now - refreshMs, now - retryAfterFailureMs) }
        return due.count { request(it) }
    }

    /** Vérifie les synchronisations dues toutes les [intervalMs], jusqu'à l'arrêt ([close]). */
    fun startScheduler(intervalMs: Long = 10L * 60 * 1000) {
        scope.launch {
            while (isActive) {
                try {
                    syncDue()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    log.warn("Synchronisation du catalogue : vérification des échéances en échec (${e::class.java.simpleName})")
                }
                delay(intervalMs)
            }
        }
    }

    /** Arrête les synchronisations en cours et la planification (arrêt du serveur). */
    fun close() = scope.cancel()

    override suspend fun beforeChange(accountId: Long) {
        val job = synchronized(jobs) { jobs[accountId] }
        job?.cancelAndJoin()
    }

    override fun afterSaved(accountId: Long) {
        request(accountId)
    }

    fun isRunning(accountId: Long): Boolean = synchronized(jobs) { jobs[accountId]?.isActive == true }

    /** État du compte, ou `null` sans abonnement. */
    suspend fun status(accountId: Long): CatalogStatus? = withContext(io) {
        val sourceId = store.sourceId(accountId) ?: return@withContext null
        val record = store.record(sourceId)
        val state = when {
            isRunning(accountId) -> "running"
            record?.lastSyncAtMs == null && record?.lastFailureAtMs == null -> "never"
            record.lastFailureAtMs != null && (record.lastSyncAtMs == null || record.lastFailureAtMs > record.lastSyncAtMs) -> "failed"
            else -> "ok"
        }
        CatalogStatus(state, record?.lastSyncAtMs, record?.liveCount ?: 0, record?.lastFailure?.takeIf { state == "failed" })
    }

    // ------------------------------------------------------------------ Synchronisation

    private suspend fun runSafely(accountId: Long) {
        try {
            slots.withPermit { sync(accountId) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Jamais le message : il peut contenir des valeurs (adresse d'un logo) ; le type suffit.
            log.warn("Synchronisation du catalogue en échec (${e::class.java.simpleName})")
        }
    }

    private suspend fun sync(accountId: Long) {
        if (withContext(io) { store.activeSourceId(accountId) } == null) return
        val src = try {
            source(accountId)
        } catch (e: CredentialException) {
            null
        } ?: return
        val failure = try {
            blocking { handle -> replace(src, handle) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log.warn("Synchronisation du catalogue en échec (${e::class.java.simpleName})")
            "internal"
        }
        if (failure != null) withContext(io) { store.recordFailure(src.sourceId, failure, clock.nowMs()) }
    }

    /**
     * Lecture et écriture bloquantes sur un fil d'entrées-sorties. Si la tâche est annulée, la lecture est coupée **sur le
     * réseau** (un fil interrompu ne quitte pas une lecture de socket) et la fin de la transaction est attendue.
     */
    private suspend fun <T> blocking(block: (CancelHandle) -> T): T {
        val handle = CancelHandle()
        return coroutineScope {
            val work = async(io) { block(handle) }
            try {
                work.await()
            } catch (e: CancellationException) {
                handle.cancel()
                throw e
            }
        }
    }

    /** Remplace la copie ; rend `null` si elle l'a été, ou un code d'échec neutre. */
    private fun replace(src: SubscriptionSource, handle: CancelHandle): String? {
        val credentials = src.credentials
        val categoriesUrl = credentials.playerApiUrl("get_live_categories") ?: return "unreachable"
        val streamsUrl = credentials.playerApiUrl("get_live_streams") ?: return "unreachable"

        // Les catégories d'abord (petite liste) : un refus du fournisseur se voit avant d'ouvrir la transaction.
        val categories = when (val result = http.read(categoriesUrl, MAX_CATEGORY_BYTES, handle) { status, input -> readCategories(status, input) }) {
            is ReadResult.Done -> result.value ?: return failureOf(result.status)
            else -> return failureOf(result)
        }
        return store.replaceLive(src.sourceId, categories, clock.nowMs(), batchSize, onBatchWritten) { sink ->
            when (val result = http.read(streamsUrl, maxStreamBytes, handle) { status, input -> readStreams(status, input, sink) }) {
                is ReadResult.Done -> result.value
                else -> failureOf(result)
            }
        }
    }

    private fun readCategories(status: Int, input: InputStream): List<Category>? {
        if (status != HTTP_OK) return null
        val reader = JsonListReader(input, CATEGORY_FIELDS.names)
        val seen = HashSet<String>()
        val out = ArrayList<Category>()
        while (true) {
            val values = reader.next() ?: break
            val category = CATEGORY_FIELDS.build(values)
            if (category.id.isBlank() || category.id.length > MAX_ID || !seen.add(category.id)) continue
            out += category.copy(name = category.name.clean(MAX_NAME), parentId = category.parentId?.clean(MAX_ID))
            if (out.size > MAX_CATEGORIES) break
        }
        return out
    }

    /** Lit les chaînes une à une et les confie au [sink] ; rend `null` si tout va bien, ou un code d'échec. */
    private fun readStreams(status: Int, input: InputStream, sink: LiveSink): String? {
        if (status != HTTP_OK) return failureOf(status)
        val reader = JsonListReader(input, StreamFields.LIVE.names)
        while (true) {
            val values = reader.next() ?: return null
            val stream = StreamFields.LIVE.build(values)
            // Même règle que la box : une chaîne sans identifiant est ignorée ; rien n'est inventé.
            if (stream.streamId.isBlank() || stream.streamId.length > MAX_ID) continue
            sink.add(
                LiveRow(
                    streamId = stream.streamId,
                    name = stream.name.clean(MAX_NAME),
                    icon = stream.icon?.clean(MAX_URL),
                    categoryId = stream.categoryId?.clean(MAX_ID),
                    num = stream.num?.clean(MAX_ID),
                    archiveDays = CatchUp.archiveDays(stream.tvArchive, stream.tvArchiveDuration),
                    epgChannelId = stream.epgChannelId?.trim()?.takeIf { it.isNotEmpty() }?.clean(MAX_ID),
                ),
            )
            if (sink.count > maxStreams) return "too_large"
        }
    }

    /** Texte borné, sans le caractère nul que PostgreSQL refuse (une seule chaîne ne doit pas faire échouer toute la copie). */
    private fun String.clean(max: Int): String = take(max).replace("\u0000", "")

    private fun failureOf(status: Int): String = if (status == 401 || status == 403) "invalid_credentials" else "unreachable"

    private fun failureOf(result: ReadResult<*>): String = when (result) {
        ReadResult.Blocked -> "blocked_address"
        ReadResult.TooLarge -> "too_large"
        ReadResult.Busy -> "busy"
        else -> "unreachable"
    }

    private companion object {
        const val HTTP_OK = 200
        const val MAX_CATEGORY_BYTES = 4L * 1024 * 1024
        const val MAX_CATEGORIES = 10_000
        const val MAX_ID = 64
        const val MAX_NAME = 500
        const val MAX_URL = 2048
        val CATEGORY_FIELDS = ListFields(listOf("category_id", "category_name", "parent_id")) { v ->
            Category(id = v[0] ?: "", name = v[1] ?: "", parentId = v[2])
        }
    }
}
