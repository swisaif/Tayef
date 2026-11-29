package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.LiveStream
import fr.swisaif.tayef.data.SeriesStream
import fr.swisaif.tayef.data.VodStream
import fr.swisaif.tayef.data.JsonListReader
import fr.swisaif.tayef.data.ListFields
import fr.swisaif.tayef.data.StreamFields
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.catalog.AddedDate
import fr.swisaif.tayef.domain.catalog.CatchUp
import fr.swisaif.tayef.domain.catalog.ChannelVariants
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.catalog.MovieRating
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.catalog.TitleVersions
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
class CatalogStatus(
    val state: String,
    val lastSyncAtMs: Long?,
    val liveCount: Int,
    val movieCount: Int,
    val seriesCount: Int,
    val lastFailure: String?,
)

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
        CatalogStatus(
            state, record?.lastSyncAtMs, record?.liveCount ?: 0, record?.movieCount ?: 0, record?.seriesCount ?: 0,
            record?.lastFailure?.takeIf { state == "failed" },
        )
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
            blocking { handle -> replaceAll(src, handle) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log.warn("Synchronisation du catalogue en échec (${e::class.java.simpleName})")
            "internal"
        }
        // Réussite seulement si toutes les sections ont réussi ; sinon le premier code d'échec. Les compteurs de chaque section
        // réussie sont déjà écrits : une section en échec ne défait pas les autres.
        withContext(io) { if (failure == null) store.markSynced(src.sourceId, clock.nowMs()) else store.recordFailure(src.sourceId, failure, clock.nowMs()) }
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

    /**
     * Les trois sections l'une après l'autre, chacune dans sa propre transaction ; rend le premier code d'échec, ou `null`.
     * Un échec n'arrête pas les autres sections, sauf identifiants refusés ou adresse refusée (elles échoueraient pareil).
     */
    private fun replaceAll(src: SubscriptionSource, handle: CancelHandle): String? {
        var first: String? = null
        for (section in CatalogSection.entries) {
            val code = try {
                replace(section, src, handle)
            } catch (e: Exception) {
                // Jamais le message : il peut contenir des valeurs (adresse d'un logo) ; le type suffit.
                log.warn("Synchronisation du catalogue en échec (${e::class.java.simpleName}, ${section.name.lowercase()})")
                "internal"
            }
            if (code != null) {
                if (first == null) first = code
                if (code == "invalid_credentials" || code == "blocked_address" || handle.cancelled) break
            }
        }
        return first
    }

    /** Remplace la copie d'une section ; rend `null` si elle l'a été, ou un code d'échec neutre. */
    private fun replace(section: CatalogSection, src: SubscriptionSource, handle: CancelHandle): String? {
        val credentials = src.credentials
        val categoriesUrl = credentials.playerApiUrl(section.categoriesAction) ?: return "unreachable"
        val streamsUrl = credentials.playerApiUrl(section.streamsAction) ?: return "unreachable"

        // Les catégories d'abord (petite liste) : un refus du fournisseur se voit avant d'ouvrir la transaction.
        val categories = when (val result = http.read(categoriesUrl, MAX_CATEGORY_BYTES, handle) { status, input -> readCategories(status, input) }) {
            is ReadResult.Done -> result.value ?: return failureOf(result.status)
            else -> return failureOf(result)
        }
        val now = clock.nowMs()
        return store.replaceSection(src.sourceId, section, categories, batchSize, onBatchWritten) { sink ->
            when (val result = http.read(streamsUrl, section.maxBytes, handle) { status, input -> readItems(section, status, input, sink, now) }) {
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

    /** Lit les éléments un à un et les confie au [sink] ; rend `null` si tout va bien, ou un code d'échec. */
    private fun readItems(section: CatalogSection, status: Int, input: InputStream, sink: RowSink, now: Long): String? {
        if (status != HTTP_OK) return failureOf(status)
        return when (section) {
            CatalogSection.LIVE -> readRows(input, StreamFields.LIVE.names, section, sink) { v -> liveRow(StreamFields.LIVE.build(v)) }
            CatalogSection.MOVIE -> readRows(input, StreamFields.VOD.names, section, sink) { v -> movieRow(StreamFields.VOD.build(v), now) }
            CatalogSection.SERIES -> readRows(input, StreamFields.SERIES.names, section, sink) { v -> seriesRow(StreamFields.SERIES.build(v), now) }
        }
    }

    private inline fun readRows(input: InputStream, names: List<String>, section: CatalogSection, sink: RowSink, map: (Array<String?>) -> CatalogRow?): String? {
        val reader = JsonListReader(input, names)
        while (true) {
            val values = reader.next() ?: return null
            val row = map(values) ?: continue
            sink.add(row)
            if (sink.count > section.maxItems) return "too_large"
        }
    }

    // Même règle que la box : un élément sans identifiant est ignoré ; rien n'est inventé (note, date et extension absentes → null).

    private fun liveRow(s: LiveStream): CatalogRow? {
        if (s.streamId.isBlank() || s.streamId.length > MAX_ID) return null
        val searchKey = searchKeyOf(s.name)
        return LiveRow(
            id = s.streamId,
            name = s.name.clean(MAX_NAME),
            icon = s.icon?.clean(MAX_URL),
            categoryId = s.categoryId?.clean(MAX_ID),
            num = s.num?.clean(MAX_ID),
            archiveDays = CatchUp.archiveDays(s.tvArchive, s.tvArchiveDuration),
            epgChannelId = s.epgChannelId?.trim()?.takeIf { it.isNotEmpty() }?.clean(MAX_ID),
            searchKey = searchKey,
            variantKey = ChannelVariants.keyOfNormalized(searchKey),
        )
    }

    private fun movieRow(v: VodStream, now: Long): CatalogRow? {
        if (v.streamId.isBlank() || v.streamId.length > MAX_ID) return null
        return MovieRow(
            id = v.streamId,
            name = v.name.clean(MAX_NAME),
            icon = v.icon?.clean(MAX_URL),
            rating = v.rating?.clean(MAX_ID),
            ratingScore = MovieRating.score(v.rating),
            extension = v.extension?.trim()?.takeIf { it.isNotEmpty() }?.clean(MAX_ID),
            categoryId = v.categoryId?.clean(MAX_ID),
            addedAtMs = AddedDate.parse(v.added, now),
            searchKey = searchKeyOf(v.name),
            language = languageOf(v.name),
            variantKey = titleKeyOf(v.name),
        )
    }

    private fun seriesRow(s: SeriesStream, now: Long): CatalogRow? {
        if (s.seriesId.isBlank() || s.seriesId.length > MAX_ID) return null
        return SeriesRow(
            id = s.seriesId,
            name = s.name.clean(MAX_NAME),
            cover = s.cover?.clean(MAX_URL),
            rating = s.rating?.clean(MAX_ID),
            ratingScore = MovieRating.score(s.rating),
            categoryId = s.categoryId?.clean(MAX_ID),
            addedAtMs = AddedDate.forSeries(s.added, s.lastModified, now),
            searchKey = searchKeyOf(s.name),
            language = languageOf(s.name),
            variantKey = titleKeyOf(s.name),
        )
    }

    /** Titre normalisé comme la colonne indexée de la box (`SearchTextNormalizer`, sur le titre brut du fournisseur). */
    private fun searchKeyOf(name: String): String = SearchTextNormalizer.normalize(name.clean(MAX_NAME))

    /**
     * Colonnes calculées d'un titre, comme la box (`DerivedColumns.compute`, sur le titre gardé) : la langue d'abord, puis la clé
     * des versions, qui n'existe que pour un titre à langue reconnue (`TitleVersions`) ; pour une chaîne, la clé des variantes
     * (`ChannelVariants`) se tire du titre normalisé, le même que `search_key`.
     */
    private fun languageOf(name: String): String? = ContentLanguage.of(name.clean(MAX_NAME))

    private fun titleKeyOf(name: String): String? = name.clean(MAX_NAME).let { TitleVersions.keyOf(it, ContentLanguage.of(it)) }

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
        val CATEGORY_FIELDS = ListFields(listOf("category_id", "category_name", "parent_id")) { v ->
            Category(id = v[0] ?: "", name = v[1] ?: "", parentId = v[2])
        }
    }
}

const val MAX_ID = 64
const val MAX_NAME = 500
const val MAX_URL = 2048

/** Texte borné, sans le caractère nul que PostgreSQL refuse (un seul élément ne doit pas faire échouer toute la copie). */
internal fun String.clean(max: Int): String = take(max).replace("\u0000", "")
