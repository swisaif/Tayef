package fr.swisaif.tayef.data

import android.net.Uri
import android.util.Base64
import fr.swisaif.tayef.data.paging.CatalogReader
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.SystemWallClock
import fr.swisaif.tayef.domain.catalog.AddedDate
import fr.swisaif.tayef.domain.catalog.ArchiveProgramme
import fr.swisaif.tayef.domain.catalog.CatchUp
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.catalog.CoverCandidate
import fr.swisaif.tayef.domain.catalog.DetailExtras
import fr.swisaif.tayef.domain.catalog.FuzzyMatcher
import fr.swisaif.tayef.domain.catalog.GuideQuality
import fr.swisaif.tayef.domain.catalog.GuideSample
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.progress.DurationHint
import fr.swisaif.tayef.domain.progress.EpisodeRef
import fr.swisaif.tayef.domain.progress.ProgressTarget
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.refresh.SectionRefresher
import fr.swisaif.tayef.domain.refresh.SyncFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/**
 * Point d'entrée unique vers le serveur Xtream : compte, catalogues, fiches détaillées, EPG, recherche et construction
 * des URLs de lecture.
 *
 * Catalogues (D17) : le catalogue vit dans un [CatalogStore] (Room en production), jamais en mémoire. L'affichage lit
 * des pages ; [refresh] récupère les métadonnées (jamais les vidéos) en flux, par lots, et les écrit au fur et à mesure :
 * un écran ouvert pendant la première actualisation voit les catégories dès qu'elles sont écrites, puis les éléments
 * arriver. En cas d'échec ou de réponse vide, le dernier contenu valide est conservé. La progression, les favoris et
 * les préférences ne sont jamais touchés par une actualisation.
 */
class XtreamRepository(
    private val api: XtreamApi,
    private val json: Json,
    private val store: CatalogStore,
    private val clock: Clock = SystemWallClock,
    /** Portée des premières actualisations, qui doivent survivre à l'écran qui les a déclenchées. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Langues affichées au départ dans les Films et les Séries (ticket #108) ; `null` = toutes. */
    languages: Set<String>? = null,
    /**
     * Ticket #86 : vrai si les verrous sont connus dès la création (tests, aucun contrôle parental) ; faux dans
     * l'application, où ils arrivent du réglage : les lectures par identifiant attendent alors leur première valeur.
     */
    locksKnown: Boolean = true,
    /** Ticket #123 : mesures de chaque synchronisation de section (Réglages → diagnostic) ; `null` = aucune. */
    private val diagnostics: SyncDiagnostics? = null,
) : SectionRefresher, CatalogReader {

    /** Langues affichées dans les Films et les Séries (ticket #108) ; langue inconnue toujours affichée ; `null` = toutes. */
    @Volatile
    private var shownLanguages: Set<String>? = languages

    /** Catégories masquées par l'utilisateur pour la source courante (ticket #85), section par section. */
    @Volatile
    private var hiddenCategories: Map<ContentType, Set<String>> = emptyMap()

    /** Catégories verrouillées par le code PIN **et** session non déverrouillée (ticket #86) ; vide sinon. */
    @Volatile
    private var lockedCategories: Map<ContentType, Set<String>> = emptyMap()

    private val _locks = MutableStateFlow<Map<ContentType, Set<String>>?>(if (locksKnown) emptyMap() else null)

    /**
     * Verrous actifs (ticket #86) : les écrans qui ne passent pas par le catalogue (Accueil) s'y abonnent ; `null` tant que
     * le réglage n'a pas encore été lu au démarrage.
     */
    val activeLocks: StateFlow<Map<ContentType, Set<String>>?> = _locks.asStateFlow()

    private val locksReady = kotlinx.coroutines.CompletableDeferred<Unit>().apply { if (locksKnown) complete(Unit) }

    /** Lectures par identifiant au démarrage : jamais avant les verrous (au plus [LOCKS_WAIT_MS], puis sans attendre). */
    private suspend fun awaitLocks() {
        if (!locksReady.isCompleted) kotlinx.coroutines.withTimeoutOrNull(LOCKS_WAIT_MS) { locksReady.await() }
    }

    private val credentialsState = MutableStateFlow<Credentials?>(null)

    private val _loadedItems = MutableStateFlow(0)

    /** Éléments reçus pour la section en cours d'actualisation (le serveur n'annonce pas de total). */
    val loadedItems: StateFlow<Int> = _loadedItems.asStateFlow()

    val credentials: Credentials? get() = credentialsState.value

    /** Identifiant interne stable de la source courante (UUID), `null` sans source. */
    val sourceId: String? get() = credentials?.sourceId?.takeIf { it.isNotBlank() }

    val sourceIdFlow: Flow<String?> =
        credentialsState.map { it?.sourceId?.takeIf { id -> id.isNotBlank() } }.distinctUntilChanged()

    @Volatile
    var userInfo: UserInfo? = null
        private set

    private val detailMutex = Mutex()
    private val details = HashMap<String, Any>()

    /** Une section du catalogue : actions du serveur et conversion d'un lot reçu en éléments du catalogue. */
    private inner class Section(
        val type: ContentType,
        val categoriesAction: String,
        val items: (Credentials, StreamStats?) -> Flow<List<CatalogItem>>,
    ) {
        /** Une seule récupération réseau à la fois par section. */
        val refreshMutex = Mutex()
        val version = MutableStateFlow(0L)

        /** Écritures en base (chaque lot, catégories, validation) : cohérence de la pagination, sans prévenir les écrans. */
        val dataVersion = java.util.concurrent.atomic.AtomicLong(0L)

        @Volatile
        var lastNotifyMs = 0L

        @Volatile
        var firstLoad: Deferred<Unit>? = null
    }

    private val live = Section(ContentType.LIVE, "get_live_categories") { c, stats ->
        api.streamList(c, "get_live_streams", StreamFields.LIVE, stats = stats).map { batch ->
            batch.filter { it.streamId.isNotBlank() }.map { s ->
                CatalogItem(
                    s.streamId, s.name, s.icon, ContentType.LIVE, categoryId = s.categoryId, num = s.num,
                    archiveDays = CatchUp.archiveDays(s.tvArchive, s.tvArchiveDuration),
                    epgChannelId = s.epgChannelId?.trim()?.takeIf { it.isNotEmpty() },
                )
            }
        }
    }

    private val vod = Section(ContentType.MOVIE, "get_vod_categories") { c, stats ->
        api.streamList(c, "get_vod_streams", StreamFields.VOD, stats = stats).map { batch ->
            val now = clock.nowMs()
            batch.filter { it.streamId.isNotBlank() }.map { v ->
                CatalogItem(
                    id = v.streamId,
                    title = v.name,
                    image = v.icon,
                    type = ContentType.MOVIE,
                    rating = v.rating,
                    extension = v.extension,
                    addedAt = AddedDate.parse(v.added, now),
                    categoryId = v.categoryId,
                )
            }
        }
    }

    private val series = Section(ContentType.SERIES, "get_series_categories") { c, stats ->
        api.streamList(c, "get_series", StreamFields.SERIES, stats = stats).map { batch ->
            val now = clock.nowMs()
            batch.filter { it.seriesId.isNotBlank() }.map { s ->
                CatalogItem(
                    id = s.seriesId,
                    title = s.name,
                    image = s.cover,
                    type = ContentType.SERIES,
                    rating = s.rating,
                    addedAt = AddedDate.forSeries(s.added, s.lastModified, now),
                    categoryId = s.categoryId,
                )
            }
        }
    }

    private fun section(type: ContentType): Section = when (type) {
        ContentType.LIVE -> live
        ContentType.MOVIE -> vod
        ContentType.SERIES -> series
    }

    // ---------------------------------------------------------------- Compte

    fun restore(saved: Credentials) {
        credentialsState.value = saved
    }

    fun logout() {
        credentialsState.value = null
        userInfo = null
        cancelFirstLoads()
    }

    /** Efface le catalogue de la source courante (identifiants conservés) ; les écrans se rechargent. */
    suspend fun clearCache() {
        detailMutex.withLock { details.clear() }
        val id = sourceId
        if (id != null) {
            cancelFirstLoads()
            store.clear(id)
        }
        ContentType.entries.forEach {
            section(it).dataVersion.incrementAndGet()
            notifyChanged(section(it), force = true)
        }
    }

    /** Efface le catalogue de toutes les sources (suppression de la source, après [logout]). */
    suspend fun purgeCatalog() {
        cancelFirstLoads()
        store.clearAll()
        ContentType.entries.forEach {
            section(it).dataVersion.incrementAndGet()
            notifyChanged(section(it), force = true)
        }
    }

    /** Date de la dernière actualisation réussie connue, disponible dès l'ouverture, même hors ligne. */
    suspend fun lastRefreshMs(): Long? {
        val id = sourceId ?: return null
        return store.lastFetchedAt(id)
    }

    suspend fun login(server: String, username: String, password: String): Credentials {
        val attempt = Credentials(normalizeServer(server), username.trim(), password.trim())
        val info = fetchUserInfo(attempt)
        if (info.auth != "1" && !info.auth.equals("true", ignoreCase = true)) {
            throw AuthRefusedException()
        }
        val status = info.status
        if (status != null && !status.equals("Active", ignoreCase = true)) {
            throw IOException("Ce compte n’est pas actif ($status).")
        }
        val formats = info.allowedOutputFormats
        val format = if (formats.isEmpty() || "m3u8" in formats) "m3u8" else "ts"
        val creds = attempt.copy(outputFormat = format)
        clearCache()
        credentialsState.value = creds
        userInfo = info
        return creds
    }

    suspend fun refreshUserInfo(): UserInfo = fetchUserInfo(creds()).also { userInfo = it }

    private suspend fun fetchUserInfo(c: Credentials): UserInfo {
        val root = api.element(c) as? JsonObject ?: throw IOException("Réponse inattendue du serveur.")
        val info = root["user_info"] as? JsonObject ?: throw AuthRefusedException()
        return json.decodeFromJsonElement(UserInfo.serializer(), info)
    }

    /** Seul un refus d'authentification explicite propose « Modifier la source » ; le reste se réessaie. */
    fun classifyFailure(error: Throwable): SyncFailure = when {
        error is AuthRefusedException -> SyncFailure.AUTH
        error is HttpStatusException && (error.code == 401 || error.code == 403) -> SyncFailure.AUTH
        else -> SyncFailure.NETWORK
    }

    // ------------------------------------------------------------ Catalogues

    /**
     * Incrémenté quand le contenu d'une section change (lot écrit, actualisation terminée, effacement) : les écrans se
     * rechargent sans perdre leur place. Pendant une première actualisation, l'incrément est limité à un par
     * [NOTIFY_INTERVAL_MS].
     */
    fun updates(type: ContentType): StateFlow<Long> = section(type).version.asStateFlow()

    /** Date de la dernière actualisation complète réussie de la section, enregistrée en base ; `null` sans cache (ticket #54). */
    suspend fun lastSuccessAt(type: ContentType): Long? {
        val id = sourceId ?: return null
        return store.meta(id, type)?.fetchedAtMs
    }

    /** Vrai quand une actualisation complète de la section a déjà abouti (le catalogue n'est plus partiel). */
    suspend fun isComplete(type: ContentType): Boolean {
        val id = sourceId ?: return false
        return store.meta(id, type) != null
    }

    /**
     * Vrai quand la section a de quoi s'afficher sans attendre le réseau : une actualisation complète a déjà abouti
     * (cache), ou la première actualisation a déjà écrit les catégories et un premier lot d'éléments. Deux lectures
     * locales bornées, jamais le catalogue entier ; utilisé par la préparation du démarrage (`StartupPreparation`).
     */
    suspend fun hasUsableData(type: ContentType): Boolean {
        val id = sourceId ?: return false
        if (store.meta(id, type) != null) return true
        return store.categories(id, type).isNotEmpty() && store.count(id, type, null) > 0
    }

    /**
     * Catégories de la section. Sans catalogue local, la première actualisation démarre et cette fonction rend la main
     * dès que les catégories sont écrites (les éléments arrivent ensuite) ; elle lève si cette actualisation échoue.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun categories(type: ContentType): List<Category> {
        val c = creds()
        val section = section(type)
        store.categories(c.sourceId, type).takeIf { it.isNotEmpty() }?.let { return it.withoutHidden(type) }
        val load = startFirstLoad(section)
        while (true) {
            ensureSameSource(c)
            store.categories(c.sourceId, type).takeIf { it.isNotEmpty() }?.let { return it.withoutHidden(type) }
            if (load.isCompleted) {
                load.getCompletionExceptionOrNull()?.let { throw it }
                return emptyList()
            }
            delay(FIRST_LOAD_POLL_MS)
        }
    }

    /**
     * Catégories déjà en base, sans jamais lancer d'actualisation ni attendre le réseau : vide tant qu'aucune n'a été
     * écrite. Sert aux raccourcis des autres sections, qui ne doivent pas déclencher leur téléchargement.
     */
    suspend fun localCategories(type: ContentType): List<Category> {
        val id = sourceId ?: return emptyList()
        return store.categories(id, type).withoutHidden(type)
    }

    /** Toutes les catégories déjà en base, masquées comprises (réglage « Catégories masquées », ticket #85). */
    suspend fun allLocalCategories(type: ContentType): List<Category> {
        val id = sourceId ?: return emptyList()
        return store.categories(id, type)
    }

    /**
     * Langues affichées dans les Films et les Séries (ticket #108) : [shown] `null` = toutes. Un changement réel invalide
     * les pages déjà lues et prévient les écrans de ces deux sections, qui se rechargent depuis la base, sans réseau.
     */
    fun setShownLanguages(shown: Set<String>?) {
        if (shown == shownLanguages) return
        shownLanguages = shown
        for (section in listOf(vod, series)) {
            section.dataVersion.incrementAndGet()
            notifyChanged(section, force = true)
        }
    }

    /** Filtre de langue d'une section : jamais pour les chaînes (le Direct a ses propres filtres). */
    private fun languagesOf(type: ContentType): Set<String>? = if (type == ContentType.LIVE) null else shownLanguages

    /**
     * Catégories masquées par l'utilisateur (ticket #85), pour la source courante. Un changement réel invalide les pages
     * déjà lues et recharge les écrans des sections concernées depuis la base, sans réseau.
     */
    fun setHiddenCategories(hidden: Map<ContentType, Set<String>>) {
        val previous = hiddenCategories
        if (hidden == previous) return
        hiddenCategories = hidden
        reloadChanged(previous, hidden)
    }

    /**
     * Catégories verrouillées actives (ticket #86) : celles de la source courante tant que la session n'est pas déverrouillée
     * par le code, vide sinon. Elles sortent du catalogue comme les masquées, **et** des lectures par identifiant
     * ([findItem], [findItems]) : un favori, l'historique ou un lien de reprise ne les ouvrent pas sans le code.
     */
    fun setLockedCategories(locked: Map<ContentType, Set<String>>) {
        val previous = lockedCategories
        // Verrous écrits d'abord, signal ensuite : une lecture par identifiant en attente (autre fil) ne voit jamais l'ancien
        // état. La première valeur lue au démarrage libère ces lectures, même si elle est vide.
        lockedCategories = locked
        _locks.value = locked
        locksReady.complete(Unit)
        if (locked != previous) reloadChanged(previous, locked)
    }

    private fun reloadChanged(previous: Map<ContentType, Set<String>>, next: Map<ContentType, Set<String>>) {
        for (type in ContentType.entries) {
            if (previous[type].orEmpty() == next[type].orEmpty()) continue
            val section = section(type)
            section.dataVersion.incrementAndGet()
            notifyChanged(section, force = true)
        }
    }

    /** Catégories masquées d'une section (ticket #85). */
    fun hiddenCategories(type: ContentType): Set<String> = hiddenCategories[type].orEmpty()

    /** Catégories verrouillées actives d'une section (ticket #86). */
    fun lockedCategories(type: ContentType): Set<String> = lockedCategories[type].orEmpty()

    /** Ce que le catalogue n'affiche pas : catégories masquées (#85) et verrouillées actives (#86). */
    private fun excludedOf(type: ContentType): Set<String> {
        val hidden = hiddenCategories(type)
        val locked = lockedCategories(type)
        return if (locked.isEmpty()) hidden else hidden + locked
    }

    private fun isHidden(type: ContentType, categoryId: String?): Boolean = categoryId != null && categoryId in excludedOf(type)

    private fun isLocked(type: ContentType, categoryId: String?): Boolean = categoryId != null && categoryId in lockedCategories(type)

    private fun List<Category>.withoutHidden(type: ContentType): List<Category> {
        val excluded = excludedOf(type)
        return if (excluded.isEmpty()) this else filter { it.id !in excluded }
    }

    private fun Map<String?, Int>.withoutHidden(type: ContentType): Map<String?, Int> {
        val excluded = excludedOf(type)
        return if (excluded.isEmpty()) this else filterKeys { it == null || it !in excluded }
    }

    /** Filtres de l'utilisateur appliqués à une lecture : langues affichées (#108), catégories masquées (#85) et verrouillées (#86). */
    private fun CatalogQuery.withShownLanguages(): CatalogQuery =
        copy(languages = languages ?: languagesOf(type), excludedCategories = excludedCategories + excludedOf(type))

    /** Nombre d'éléments par catégorie (clé `null` : sans catégorie), depuis l'index local, dans les langues affichées. */
    suspend fun categoryCounts(type: ContentType): Map<String?, Int> =
        store.categoryCounts(creds().sourceId, type, languagesOf(type)).withoutHidden(type)

    /** Comme [categoryCounts] mais sans compte connecté : vide plutôt qu'une exception (raccourcis, restauration). */
    suspend fun localCategoryCounts(type: ContentType): Map<String?, Int> {
        val id = sourceId ?: return emptyMap()
        return store.categoryCounts(id, type, languagesOf(type)).withoutHidden(type)
    }

    /**
     * Miniature candidate (élément illustré le mieux noté, puis le plus récent) de chacune des catégories [categoryIds],
     * depuis l'index local, sans réseau. Les catégories sans élément illustré sont absentes.
     */
    suspend fun categoryCovers(type: ContentType, categoryIds: Collection<String>): Map<String, CoverCandidate> =
        store.categoryCovers(creds().sourceId, type, categoryIds, languagesOf(type))

    /** Une page d'éléments d'une catégorie (ou de toute la section si [categoryId] est `null`). */
    suspend fun catalogPage(
        type: ContentType,
        categoryId: String?,
        order: ItemOrder = ItemOrder.RECENT,
        limit: Int = PAGE_SIZE,
        offset: Int = 0,
    ): List<CatalogItem> {
        val id = creds().sourceId
        val hidden = excludedOf(type)
        // Chaînes : toutes les entrées ; films et séries : une carte par œuvre (#109), dans les langues affichées (#108).
        if (type == ContentType.LIVE && hidden.isEmpty()) return store.page(id, type, categoryId, order, limit, offset)
        val query = CatalogQuery(
            id, type, scopeOf(categoryId), order = order,
            collapseVariants = type != ContentType.LIVE, languages = languagesOf(type), excludedCategories = hidden,
        )
        return store.query(query, limit, offset)
    }

    suspend fun catalogCount(type: ContentType, categoryId: String?): Int {
        val id = creds().sourceId
        val hidden = excludedOf(type)
        if (type == ContentType.LIVE && hidden.isEmpty()) return store.count(id, type, categoryId)
        return store.queryCount(
            CatalogQuery(
                id, type, scopeOf(categoryId),
                collapseVariants = type != ContentType.LIVE, languages = languagesOf(type), excludedCategories = hidden,
            ),
        )
    }

    private fun scopeOf(categoryId: String?): CategoryScope =
        categoryId?.let { CategoryScope.Only(setOf(it)) } ?: CategoryScope.All

    /** Une page de chaînes d'une catégorie, dans l'ordre de la source. */
    suspend fun liveStreams(categoryId: String?, limit: Int = PAGE_SIZE, offset: Int = 0): List<LiveStream> =
        store.page(creds().sourceId, ContentType.LIVE, categoryId, ItemOrder.SOURCE, limit, offset).map { it.toLiveStream() }

    /** Un élément du catalogue par identifiant (validation de la restauration), `null` s'il n'est pas (encore) connu. */
    suspend fun findItem(type: ContentType, id: String): CatalogItem? {
        awaitLocks()
        return store.item(creds().sourceId, type, id)?.takeUnless { isLocked(type, it.categoryId) }
    }

    /** Éléments par identifiants (cartes « Continuer la lecture »), sans rien charger d'autre ; jamais un contenu verrouillé (#86). */
    suspend fun findItems(type: ContentType, ids: Collection<String>): List<CatalogItem> {
        if (ids.isEmpty()) return emptyList()
        awaitLocks()
        return store.itemsByIds(creds().sourceId, type, ids).filterNot { isLocked(type, it.categoryId) }
    }

    /**
     * Parmi [ids], ceux d'une catégorie verrouillée active (ticket #86) : l'Accueil retire ces cartes (favoris, reprise) tant
     * que la session n'est pas déverrouillée. Une lecture locale seulement s'il y a des verrous.
     */
    suspend fun lockedAmong(type: ContentType, ids: Collection<String>): Set<String> {
        if (ids.isEmpty()) return emptySet()
        awaitLocks()
        if (lockedCategories(type).isEmpty()) return emptySet()
        val id = sourceId ?: return emptySet()
        return store.itemsByIds(id, type, ids).filter { isLocked(type, it.categoryId) }.mapTo(HashSet()) { it.id }
    }

    /**
     * Actualisation d'une section (métadonnées seulement), écrite par lots ; lève en cas d'échec, le contenu valide
     * précédent est alors conservé.
     */
    override suspend fun refresh(type: ContentType) {
        refreshSection(section(type))
    }

    suspend fun movieDetail(id: String): MovieDetail = cached("movie_$id") {
        parseMovie(id, api.element(creds(), "get_vod_info", "vod_id" to id))
    }

    suspend fun seriesDetail(id: String): SeriesDetail = cached("series_$id") {
        parseSeries(id, api.element(creds(), "get_series_info", "series_id" to id))
    }

    /** Programme en cours et suivants d'une chaîne (pas de cache : ça change vite). */
    suspend fun shortEpg(streamId: String): List<EpgEntry> =
        parseEpg(api.element(creds(), "get_short_epg", "stream_id" to streamId, "limit" to "6"))

    // ------------------------------------------------------------- Rattrapage (ticket #87)

    /** Chaînes qui annoncent un rattrapage par catégorie (index local, groupe « Replay », ticket #146), catégories masquées exclues. */
    suspend fun catchUpCounts(): Map<String?, Int> {
        val id = sourceId ?: return emptyMap()
        return store.catchUpCounts(id).withoutHidden(ContentType.LIVE)
    }

    /** Jours de rattrapage annoncés par la chaîne (index local), `null` sans rattrapage ou chaîne verrouillée. */
    suspend fun replayDays(channelId: String): Int? = findItem(ContentType.LIVE, channelId)?.archiveDays

    /**
     * Test du guide (ticket #88), avant toute grille : [sampleSize] chaînes réparties dans toute la liste du Direct
     * (catégories masquées et verrouillées exclues), le guide de chacune lu une fois (`get_simple_data_table`), l'une
     * après l'autre ; [onProgress] après chaque chaîne. Rien n'est enregistré ni journalisé.
     */
    suspend fun guideCheck(sampleSize: Int = GUIDE_SAMPLE, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): GuideCheck {
        val c = creds()
        val all = CatalogQuery(c.sourceId, ContentType.LIVE, order = ItemOrder.SOURCE)
        val channels = queryCount(all)
        val withGuideId = queryCount(all.copy(guideIdOnly = true))
        val sample = GuideQuality.sampleOffsets(channels, sampleSize).mapNotNull { queryPage(all, 1, it).firstOrNull() }
        val samples = sample.mapIndexed { index, channel ->
            val started = clock.elapsedMs()
            val result = try {
                val (element, bytes) = api.measuredElement(c, "get_simple_data_table", "stream_id" to channel.id)
                GuideSample(channel.title, parseArchiveGuide(element), bytes, clock.elapsedMs() - started)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                GuideSample(channel.title, emptyList(), 0, clock.elapsedMs() - started, failed = true)
            }
            onProgress(index + 1, sample.size)
            result
        }
        return GuideCheck(channels, withGuideId, GuideQuality.summarize(samples, clock.nowMs()))
    }

    /** Guide de la chaîne avec l'heure de début écrite par le serveur et son drapeau d'archive (`get_simple_data_table`). */
    suspend fun archiveGuide(streamId: String): List<ArchiveProgramme> =
        parseArchiveGuide(api.element(creds(), "get_simple_data_table", "stream_id" to streamId))

    /**
     * Lecture d'un programme passé : adresse d'archive composée dans Tayef ([CatchUp.urls]), forme de secours si la
     * première échoue. Ni progression, ni favori, ni historique : l'adresse d'une archive expire. `null` sans heure de
     * début lisible.
     */
    fun replayItem(streamId: String, channelName: String, programme: ArchiveProgramme): PlayItem? {
        val (url, fallback) = replayUrls(streamId, programme, 0) ?: return null
        return PlayItem(
            title = programme.title.ifBlank { channelName },
            url = url,
            fallbackUrl = fallback,
            subtitle = channelName,
            replay = ReplaySource(streamId, programme),
        )
    }

    /**
     * Adresses d'archive (forme « chemin », puis « requête » de secours) commençant à la minute [offsetMinutes] du
     * programme : avance, retour et reprise d'un programme revu (ticket #87). `null` sans compte ou sans heure lisible.
     */
    fun replayUrls(streamId: String, programme: ArchiveProgramme, offsetMinutes: Int): Pair<String, String>? {
        val c = credentials ?: return null
        return CatchUp.urls(c.server, Uri.encode(c.username), Uri.encode(c.password), streamId, programme, offsetMinutes)
    }

    // ------------------------------------------------------------- Recherche

    /**
     * Recherche locale : pour chacun des trois catalogues, une requête plein texte indexée (FTS4, mots et préfixes, titre
     * égal puis titre commençant par la requête d'abord, puis le plus récent), bornée à [MAX_RESULTS] ; si elle en rend peu,
     * une recherche approximative (fautes de frappe) sur un ensemble **borné** de candidats ([CANDIDATES]). Les trois
     * catalogues sont interrogés en parallèle et chacun publie dès qu'il a fini : le flux émet des résultats cumulés. Rien
     * n'est envoyé à un tiers, et aucune recherche distante n'existe dans l'API Xtream (pas de point d'accès de recherche) :
     * la couverture dépend de l'actualisation des catalogues, indiquée par `isComplete`.
     */
    fun search(query: String, scope: SearchScope? = null): Flow<SearchResults> = channelFlow {
        val q = SearchTextNormalizer.normalize(query)
        val id = sourceId
        if (q.length < MIN_QUERY_LENGTH || id == null) {
            send(SearchResults())
            return@channelFlow
        }
        val lock = Mutex()
        var current = SearchResults()
        suspend fun publish(update: (SearchResults) -> SearchResults) = lock.withLock {
            current = update(current)
            send(current)
        }
        send(current)
        // Périmètre « groupe courant » : une seule section, restreinte aux catégories du groupe ; sinon tout le catalogue.
        val sections = scope?.let { listOf(it.type) } ?: ContentType.entries
        sections.forEach { type ->
            launch {
                val found = attempt { searchSection(id, type, q, scope?.categories ?: CategoryScope.All) }.getOrDefault(emptyList())
                if (found.isEmpty()) return@launch
                publish { results ->
                    when (type) {
                        ContentType.LIVE -> results.copy(live = found.map { it.toLiveStream() })
                        ContentType.MOVIE -> results.copy(movies = found)
                        ContentType.SERIES -> results.copy(series = found)
                    }
                }
            }
        }
    }

    /** Vrai si l'un des catalogues demandés n'a pas encore abouti à une actualisation complète (résultats possibles à venir). */
    suspend fun isCatalogIncomplete(types: Collection<ContentType> = ContentType.entries): Boolean =
        sourceId != null && types.any { !(attempt { isComplete(it) }.getOrDefault(true)) }

    private suspend fun searchSection(
        sourceId: String,
        type: ContentType,
        normalized: String,
        categories: CategoryScope,
    ): List<CatalogItem> {
        val exact = store.query(
            CatalogQuery(
                sourceId,
                type,
                categories = categories,
                text = normalized,
                collapseVariants = true,
                languages = languagesOf(type),
                excludedCategories = excludedOf(type),
            ),
            MAX_RESULTS,
            0,
        )
        val tokens = SearchTextNormalizer.tokens(normalized)
        val longest = tokens.maxByOrNull { it.length } ?: return exact
        if (exact.size >= FUZZY_BELOW || longest.length < FUZZY_MIN_LENGTH) return exact
        val known = exact.mapTo(HashSet()) { it.id }
        val approximate = store.candidates(sourceId, type, longest.take(CANDIDATE_PREFIX), CANDIDATES, languagesOf(type))
            .filter { it.id !in known && categories.accepts(it.categoryId) && !isHidden(type, it.categoryId) && FuzzyMatcher.matches(tokens, SearchTextNormalizer.normalize(it.title)) }
        return (exact + approximate).take(MAX_RESULTS)
    }

    // ----------------------------------------------- Lectures composées (écrans)

    /** Une page de [query] ; la source de la requête doit être la source courante. */
    override suspend fun queryPage(query: CatalogQuery, limit: Int, offset: Int): List<CatalogItem> =
        store.query(query.withShownLanguages(), limit, offset)

    override fun dataVersion(type: ContentType): Long = section(type).dataVersion.get()

    override suspend fun queryCount(query: CatalogQuery): Int = store.queryCount(query.withShownLanguages())

    /** Variantes (comprise la chaîne elle-même) d'une chaîne LIVE, dans l'ordre de la source. */
    suspend fun channelVariants(streamId: String): List<CatalogItem> = store.variants(creds().sourceId, streamId)

    /**
     * Versions (comprise l'œuvre elle-même) d'un film ou d'une série (ticket #109), dans l'ordre de la source, dans les
     * langues affichées (#108) ; vide sans autre version.
     */
    suspend fun titleVersions(type: ContentType, id: String): List<CatalogItem> {
        val versions = store.variants(creds().sourceId, id, type)
        val languages = languagesOf(type) ?: return versions
        return versions.filter { version -> ContentLanguage.of(version.title).let { it == null || it in languages } }
    }

    // ------------------------------------------------------- URLs de lecture

    fun liveItem(streamId: String, name: String, icon: String?, number: Int? = null): PlayItem {
        val c = creds()
        val base = "${c.server}/live/${Uri.encode(c.username)}/${Uri.encode(c.password)}/$streamId"
        val favorite = FavoriteItem(ContentType.LIVE, streamId, name, icon, sourceId = c.sourceId)
        return if (c.outputFormat == "m3u8") {
            PlayItem(
                name, "$base.m3u8", fallbackUrl = "$base.ts", image = icon, liveStreamId = streamId,
                number = number, favorite = favorite,
            )
        } else {
            PlayItem(name, "$base.ts", image = icon, liveStreamId = streamId, number = number, favorite = favorite)
        }
    }

    /**
     * Adresse du film le plus récent du catalogue local (catégories masquées et verrouillées exclues), pour le test de
     * débit (ticket #91) ; `null` sans film. L'adresse n'est jamais affichée ni journalisée.
     */
    suspend fun speedTestUrl(): String? =
        catalogPage(ContentType.MOVIE, null, ItemOrder.RECENT, limit = 1).firstOrNull()?.let { movieItem(it.id, it.title, it.extension, it.image).url }

    fun movieItem(id: String, title: String, extension: String?, image: String?, info: PlayInfo? = null): PlayItem {
        val c = creds()
        val url = "${c.server}/movie/${Uri.encode(c.username)}/${Uri.encode(c.password)}/$id.${ext(extension)}"
        return PlayItem(
            title = title,
            url = url,
            image = image,
            progress = progressTarget(c, ProgressType.MOVIE, id, durationText = info?.duration, title = title, image = image, extension = extension),
            favorite = FavoriteItem(ContentType.MOVIE, id, title, image, extension, c.sourceId),
            info = info,
        )
    }

    /**
     * Élément de lecture d'un épisode. [next] est l'épisode suivant **dans la liste de la source** (ou `null` pour le
     * dernier) : il est enregistré avec la progression pour proposer l'épisode suivant quand celui-ci est terminé.
     */
    fun episodeItem(
        episode: Episode,
        seriesId: String,
        seriesTitle: String,
        seriesImage: String?,
        next: Episode? = null,
    ): PlayItem {
        val c = creds()
        val url = "${c.server}/series/${Uri.encode(c.username)}/${Uri.encode(c.password)}/${episode.id}.${ext(episode.extension)}"
        return PlayItem(
            title = episode.title,
            url = url,
            subtitle = seriesTitle,
            image = episode.image,
            progress = progressTarget(
                c, ProgressType.EPISODE, episode.id, seriesId, episode.season, episode.number, durationText = episode.duration,
                title = seriesTitle, image = seriesImage, extension = episode.extension,
                next = next?.let { EpisodeRef(it.id, it.season, it.number) },
            ),
            favorite = FavoriteItem(ContentType.SERIES, seriesId, seriesTitle, seriesImage, sourceId = c.sourceId),
            info = PlayInfo(plot = episode.plot, duration = episode.duration),
        )
    }

    /** Tous les épisodes d'une série dans l'ordre de lecture, chacun avec son épisode suivant identifié. */
    fun episodePlaylist(series: SeriesDetail): List<PlayItem> {
        val ordered = orderedEpisodes(series)
        return ordered.mapIndexed { index, episode ->
            episodeItem(episode, series.id, series.title, series.cover, next = ordered.getOrNull(index + 1))
        }
    }

    /** Épisodes dans l'ordre de lecture (saison puis numéro) : l'épisode suivant démarre tout seul, y compris au changement de saison. */
    fun orderedEpisodes(series: SeriesDetail): List<Episode> =
        series.seasons.toSortedMap().values.flatMap { list -> list.sortedBy { it.number } }

    // -------------------------------------------------------------- Interne

    private fun progressTarget(
        c: Credentials,
        type: ProgressType,
        contentId: String,
        seriesId: String? = null,
        season: Int? = null,
        episode: Int? = null,
        durationText: String? = null,
        title: String? = null,
        image: String? = null,
        extension: String? = null,
        next: EpisodeRef? = null,
    ): ProgressTarget? =
        if (c.sourceId.isBlank()) {
            null
        } else {
            ProgressTarget(
                c.sourceId, type, contentId, seriesId, season, episode, DurationHint.parseMs(durationText),
                title = title, image = image, extension = extension, next = next,
            )
        }

    private fun creds(): Credentials = credentials ?: throw IllegalStateException("Aucun compte connecté.")

    private fun ext(raw: String?): String = raw?.trim()?.trimStart('.')?.takeIf { it.isNotBlank() } ?: "mp4"

    private fun CatalogItem.toLiveStream() = LiveStream(num = num, name = title, streamId = id, icon = image, categoryId = categoryId)

    /** Première actualisation d'une section : une seule en vol, dans la portée du dépôt (survit à l'écran appelant). */
    private fun startFirstLoad(section: Section): Deferred<Unit> = synchronized(section) {
        section.firstLoad?.takeIf { it.isActive } ?: scope.async { refreshSection(section) }.also { section.firstLoad = it }
    }

    private fun cancelFirstLoads() {
        listOf(live, vod, series).forEach { section ->
            synchronized(section) {
                section.firstLoad?.cancel(CancellationException("Source modifiée."))
                section.firstLoad = null
            }
        }
    }

    private suspend fun refreshSection(section: Section) {
        val c = creds()
        val type = section.type
        val requestedAt = clock.nowMs()
        section.refreshMutex.withLock {
            val previous = store.meta(c.sourceId, type)
            // Une actualisation complète terminée pendant l'attente du verrou suffit ; un horodatage futur (horloge de
            // l'appareil fausse) ne compte jamais comme récent.
            if (previous != null && previous.fetchedAtMs in requestedAt..clock.nowMs()) return@withLock
            val writer = store.beginSync(c.sourceId, type)
            _loadedItems.value = 0
            // Ticket #123 : chaque étape est chronométrée (durées et tailles seulement, rien de la source).
            val recorder = diagnostics?.begin(type)
            try {
                val categoriesStart = clock.elapsedMs()
                val categories = api.list(c, section.categoriesAction, Category.serializer())
                    .filter { it.id.isNotBlank() }
                    .map { if (it.name.isBlank()) it.copy(name = "Sans nom") else it }
                    .distinctBy { it.id }
                recorder?.categories(clock.elapsedMs() - categoriesStart)
                if (categories.isEmpty() && (previous?.itemCount ?: 0) > 0) throw IOException(EMPTY_CATALOG)
                // Ticket #54 : seule une **première** actualisation (aucun catalogue complet en base) prévient les écrans au fil
                // des lots, pour que les contenus apparaissent dès leur arrivée. Une mise à jour d'un catalogue déjà en base
                // reste invisible jusqu'à sa fin : aucune grille rechargée ni groupe recalculé pendant la navigation.
                val progressive = previous == null
                ensureSameSource(c)
                writer.putCategories(categories)
                section.dataVersion.incrementAndGet()
                if (progressive && notifyChanged(section, force = true)) recorder?.screenUpdate()
                section.items(c, recorder).collect { batch ->
                    ensureSameSource(c)
                    val writeStart = clock.elapsedMs()
                    writer.putItems(batch)
                    recorder?.wrote(clock.elapsedMs() - writeStart, writer.itemCount, writer.counts, writer.phases)
                    // Ticket #87 : rattrapage annoncé par le serveur, compté pour le diagnostic (aucune autre donnée).
                    if (type == ContentType.LIVE) recorder?.archive(batch.mapNotNull { it.archiveDays })
                    _loadedItems.value = writer.itemCount
                    section.dataVersion.incrementAndGet()
                    if (progressive && notifyChanged(section, force = false)) recorder?.screenUpdate()
                }
                if (writer.itemCount == 0 && (previous?.itemCount ?: 0) > 0) throw IOException(EMPTY_CATALOG)
                ensureSameSource(c)
                val commitStart = clock.elapsedMs()
                writer.commit(clock.nowMs())
                recorder?.committed(clock.elapsedMs() - commitStart, writer.counts, writer.phases)
                section.dataVersion.incrementAndGet()
            } catch (e: CancellationException) {
                writer.abort()
                recorder?.finish(e)
                throw e
            } catch (e: Throwable) {
                writer.abort()
                val refined = refineFailure(c, e)
                recorder?.finish(refined)
                throw refined
            }
            invalidateDetails(type)
            if (notifyChanged(section, force = true)) recorder?.screenUpdate()
            recorder?.finish(null)
        }
    }

    /** Prévient les écrans de [section] (au plus une fois par [NOTIFY_INTERVAL_MS] sauf [force]) ; vrai si c'est fait. */
    private fun notifyChanged(section: Section, force: Boolean): Boolean {
        val now = clock.elapsedMs()
        if (force || now - section.lastNotifyMs >= NOTIFY_INTERVAL_MS) {
            section.lastNotifyMs = now
            section.version.update { it + 1 }
            return true
        }
        return false
    }

    /**
     * Un panel qui refuse les identifiants répond souvent « 200 » avec un corps inattendu : ce cas, et lui seul, est
     * confirmé par la lecture du compte. Les erreurs réseau, de délai ou de statut HTTP restent telles quelles.
     */
    private suspend fun refineFailure(c: Credentials, error: Throwable): Throwable {
        if (error.javaClass != IOException::class.java) return error
        return try {
            val info = fetchUserInfo(c)
            if (info.auth != "1" && !info.auth.equals("true", ignoreCase = true)) AuthRefusedException() else error
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthRefusedException) {
            e
        } catch (e: Throwable) {
            error
        }
    }

    private fun ensureSameSource(c: Credentials) {
        if (credentials?.sourceId != c.sourceId) throw CancellationException("Source modifiée pendant l'actualisation.")
    }

    /** Une actualisation réussie rend caduques les fiches en cache (nouveaux épisodes, fiches modifiées). */
    private suspend fun invalidateDetails(type: ContentType) {
        val prefix = when (type) {
            ContentType.MOVIE -> "movie_"
            ContentType.SERIES -> "series_"
            ContentType.LIVE -> return
        }
        detailMutex.withLock { details.keys.removeAll { it.startsWith(prefix) } }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> cached(key: String, load: suspend () -> T): T {
        detailMutex.withLock { details[key] }?.let { return it as T }
        val value = load()
        detailMutex.withLock { details[key] = value }
        return value
    }

    private fun normalizeServer(raw: String): String {
        var s = raw.trim()
        if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            s = "http://$s"
        }
        s = s.trimEnd('/').removeSuffix("/player_api.php").removeSuffix("/get.php").trimEnd('/')
        s.toHttpUrlOrNull() ?: throw IllegalArgumentException("Adresse du serveur invalide.")
        return s
    }

    private fun parseMovie(id: String, element: JsonElement): MovieDetail {
        val root = element as? JsonObject ?: throw IOException("Fiche du film introuvable.")
        val info = root["info"] as? JsonObject ?: JsonObject(emptyMap())
        val data = root["movie_data"] as? JsonObject ?: JsonObject(emptyMap())
        return MovieDetail(
            id = id,
            title = data.str("name") ?: info.str("name") ?: "",
            poster = info.str("movie_image") ?: info.str("cover_big"),
            backdrop = info.firstString("backdrop_path"),
            plot = info.str("plot") ?: info.str("description"),
            genre = info.str("genre"),
            cast = info.str("cast") ?: info.str("actors"),
            director = info.str("director"),
            year = (info.str("releasedate") ?: info.str("release_date") ?: info.str("year"))?.take(4),
            duration = info.str("duration"),
            rating = info.str("rating"),
            extension = data.str("container_extension"),
            trailer = DetailExtras.trailerId(info.str("youtube_trailer") ?: info.str("trailer")),
            badges = DetailExtras.techBadges(info.fields("video"), info.fields("audio")),
        )
    }

    /** Champs simples d'un sous-objet de la fiche (`info.video`, `info.audio`) ; vide s'il est absent ou d'une autre forme. */
    private fun JsonObject.fields(key: String): Map<String, String?> =
        (this[key] as? JsonObject)?.mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull } ?: emptyMap()

    private fun parseSeries(id: String, element: JsonElement): SeriesDetail {
        val root = element as? JsonObject ?: throw IOException("Fiche de la série introuvable.")
        val info = root["info"] as? JsonObject ?: JsonObject(emptyMap())
        val episodes = mutableListOf<Episode>()

        fun addEpisode(seasonKey: Int?, raw: JsonElement) {
            val o = raw as? JsonObject ?: return
            val episodeId = o.str("id") ?: return
            val episodeInfo = o["info"] as? JsonObject
            val number = o.str("episode_num")?.toIntOrNull() ?: 0
            episodes += Episode(
                id = episodeId,
                season = o.str("season")?.toIntOrNull() ?: seasonKey ?: 1,
                number = number,
                title = o.str("title") ?: "Épisode $number",
                plot = episodeInfo?.str("plot"),
                image = episodeInfo?.str("movie_image"),
                duration = episodeInfo?.str("duration"),
                extension = o.str("container_extension"),
            )
        }

        // Selon les panels, "episodes" est un objet {"1": [...]} ou un tableau.
        when (val raw = root["episodes"]) {
            is JsonObject -> raw.forEach { (season, list) ->
                (list as? JsonArray)?.forEach { addEpisode(season.toIntOrNull(), it) }
            }
            is JsonArray -> raw.forEach { entry ->
                if (entry is JsonArray) entry.forEach { addEpisode(null, it) } else addEpisode(null, entry)
            }
            else -> Unit
        }

        val seasons = episodes
            .groupBy { it.season }
            .toSortedMap()
            .mapValues { (_, list) -> list.sortedBy { it.number } }

        return SeriesDetail(
            id = id,
            title = info.str("name") ?: "",
            cover = info.str("cover"),
            backdrop = info.firstString("backdrop_path"),
            plot = info.str("plot"),
            genre = info.str("genre"),
            cast = info.str("cast"),
            year = (info.str("releaseDate") ?: info.str("release_date"))?.take(4),
            rating = info.str("rating"),
            seasons = seasons,
            trailer = DetailExtras.trailerId(info.str("youtube_trailer")),
            director = info.str("director"),
            episodeMinutes = DetailExtras.episodeMinutes(info.str("episode_run_time")),
        )
    }

    private fun parseEpg(element: JsonElement): List<EpgEntry> {
        val listings = (element as? JsonObject)?.get("epg_listings") as? JsonArray ?: return emptyList()
        val now = System.currentTimeMillis()
        return listings.mapNotNull { raw ->
            val o = raw as? JsonObject ?: return@mapNotNull null
            val start = o.str("start_timestamp")?.toLongOrNull()?.times(1000) ?: return@mapNotNull null
            val end = (o.str("stop_timestamp") ?: o.str("end_timestamp"))?.toLongOrNull()?.times(1000)
                ?: return@mapNotNull null
            EpgEntry(decodeBase64(o.str("title")), decodeBase64(o.str("description")), start, end)
        }.filter { it.end > now }.sortedBy { it.start }
    }

    private fun parseArchiveGuide(element: JsonElement): List<ArchiveProgramme> {
        val listings = (element as? JsonObject)?.get("epg_listings") as? JsonArray ?: return emptyList()
        return listings.mapNotNull { raw ->
            val o = raw as? JsonObject ?: return@mapNotNull null
            val start = o.str("start_timestamp")?.toLongOrNull()?.times(1000) ?: return@mapNotNull null
            val end = (o.str("stop_timestamp") ?: o.str("end_timestamp"))?.toLongOrNull()?.times(1000)
                ?: return@mapNotNull null
            ArchiveProgramme(
                title = decodeBase64(o.str("title")),
                description = decodeBase64(o.str("description")),
                startMs = start,
                endMs = end,
                serverStart = o.str("start"),
                hasArchive = o.str("has_archive")?.let { it == "1" || it.equals("true", ignoreCase = true) },
            )
        }
    }

    private fun decodeBase64(value: String?): String {
        if (value.isNullOrBlank()) return ""
        return runCatching { String(Base64.decode(value, Base64.DEFAULT), Charsets.UTF_8) }
            .getOrDefault(value)
            .trim()
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    private fun JsonObject.firstString(key: String): String? = when (val value = this[key]) {
        is JsonArray -> (value.firstOrNull() as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        is JsonPrimitive -> value.contentOrNull?.takeIf { it.isNotBlank() }
        else -> null
    }

    companion object {
        /** Chaînes lues par le test du guide (ticket #88) : assez pour une tendance, une requête chacune. */
        const val GUIDE_SAMPLE = 20

        /** Attente maximale des verrous au démarrage (ticket #86) : le réglage est lu en quelques dizaines de millisecondes. */
        const val LOCKS_WAIT_MS = 2_000L

        /** Taille d'une page d'éléments : assez pour remplir l'écran, assez petit pour s'afficher aussitôt. */
        const val PAGE_SIZE = 48

        /** Résultats conservés par catalogue et par requête. */
        const val MAX_RESULTS = 60
        const val MIN_QUERY_LENGTH = 2

        /** Recherche approximative : seulement sous ce nombre de résultats exacts, pour un mot d'au moins 4 lettres. */
        private const val FUZZY_BELOW = 8
        private const val FUZZY_MIN_LENGTH = 4

        /** Ensemble de candidats borné de la recherche approximative : début de mot commun (2 lettres), 300 au plus. */
        private const val CANDIDATE_PREFIX = 2
        private const val CANDIDATES = 300

        /** Pendant une première actualisation, un seul signal de changement par intervalle. */
        const val NOTIFY_INTERVAL_MS = 1_500L
        private const val FIRST_LOAD_POLL_MS = 200L
        private const val EMPTY_CATALOG = "Le serveur a renvoyé un catalogue vide : le cache est conservé."
    }
}









