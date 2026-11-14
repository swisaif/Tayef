package fr.swisaif.tayef.data

import android.net.Uri
import android.util.Base64
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.SystemWallClock
import fr.swisaif.tayef.domain.catalog.AddedDate
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.progress.DurationHint
import fr.swisaif.tayef.domain.progress.ProgressTarget
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.refresh.SectionRefresher
import fr.swisaif.tayef.domain.refresh.SyncFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/**
 * Contenu complet d'une section (Live, Films ou Séries) : catégories et éléments, avec l'heure de récupération.
 * Instantané immuable : une actualisation en construit un nouveau et le publie en une seule affectation (transaction).
 */
class SectionData<T : Any>(
    val categories: List<Category>,
    val items: List<T>,
    val fetchedAtMs: Long,
    categoryOf: (T) -> String?,
    nameOf: (T) -> String,
    toItem: (T) -> CatalogItem,
) {
    val byCategory: Map<String, List<T>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        items.groupBy { categoryOf(it).orEmpty() }
    }
    val catalogItems: List<CatalogItem> by lazy(LazyThreadSafetyMode.PUBLICATION) { items.map(toItem) }
    val catalogByCategory: Map<String, List<CatalogItem>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        catalogItems.groupBy { it.categoryId.orEmpty() }
    }
    val catalogById: Map<String, CatalogItem> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        catalogItems.associateBy { it.id }
    }
    val searchIndex: List<Pair<String, T>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        items.map { SearchTextNormalizer.normalize(nameOf(it)) to it }
    }
    val catalogSearchIndex: List<Pair<String, CatalogItem>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        catalogItems.map { SearchTextNormalizer.normalize(it.title) to it }
    }

    fun catalogFor(categoryId: String?): List<CatalogItem> =
        if (categoryId == null) catalogItems else catalogByCategory[categoryId].orEmpty()
}

/**
 * Point d'entrée unique vers le serveur Xtream : compte, catalogues, fiches détaillées, EPG, recherche et construction
 * des URLs de lecture.
 *
 * Catalogues (D17) : chaque section est un instantané [SectionData] gardé en mémoire et sur disque ([CatalogDiskCache]).
 * L'affichage lit d'abord ce cache ; [refresh] récupère les métadonnées (jamais les vidéos) et remplace l'instantané en
 * une transaction. En cas d'échec ou de réponse vide, le dernier cache valide est conservé. La progression, les favoris
 * et les préférences ne sont jamais touchés par une actualisation.
 */
class XtreamRepository(
    private val api: XtreamApi,
    private val json: Json,
    private val diskCache: CatalogDiskCache? = null,
    private val clock: Clock = SystemWallClock,
) : SectionRefresher {

    private val credentialsState = MutableStateFlow<Credentials?>(null)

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

    /** Sérialise écritures et effacements du cache disque : une actualisation en vol ne ressuscite pas une source supprimée. */
    private val diskMutex = Mutex()
    private class Holder<T : Any>(
        val type: ContentType,
        val categoriesAction: String,
        val itemsAction: String,
        val serializer: KSerializer<T>,
        val categoryOf: (T) -> String?,
        val nameOf: (T) -> String,
        val idOf: (T) -> String,
        val toItem: (T, Long) -> CatalogItem,
    ) {
        @Volatile
        var data: SectionData<T>? = null

        /** Chargement initial depuis le disque : court, jamais retenu pendant une récupération réseau. */
        val loadMutex = Mutex()

        /** Une seule récupération réseau à la fois par section. */
        val refreshMutex = Mutex()
        val version = MutableStateFlow(0L)
    }

    private val live = Holder(
        type = ContentType.LIVE,
        categoriesAction = "get_live_categories",
        itemsAction = "get_live_streams",
        serializer = LiveStream.serializer(),
        categoryOf = { it.categoryId },
        nameOf = { it.name },
        idOf = { it.streamId },
        toItem = { s, _ -> CatalogItem(s.streamId, s.name, s.icon, ContentType.LIVE, categoryId = s.categoryId) },
    )

    private val vod = Holder(
        type = ContentType.MOVIE,
        categoriesAction = "get_vod_categories",
        itemsAction = "get_vod_streams",
        serializer = VodStream.serializer(),
        categoryOf = { it.categoryId },
        nameOf = { it.name },
        idOf = { it.streamId },
        toItem = { v, now ->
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
        },
    )

    private val series = Holder(
        type = ContentType.SERIES,
        categoriesAction = "get_series_categories",
        itemsAction = "get_series",
        serializer = SeriesStream.serializer(),
        categoryOf = { it.categoryId },
        nameOf = { it.name },
        idOf = { it.seriesId },
        toItem = { s, now ->
            CatalogItem(
                id = s.seriesId,
                title = s.name,
                image = s.cover,
                type = ContentType.SERIES,
                rating = s.rating,
                addedAt = AddedDate.forSeries(s.added, s.lastModified, now),
                categoryId = s.categoryId,
            )
        },
    )

    // ---------------------------------------------------------------- Compte

    fun restore(saved: Credentials) {
        credentialsState.value = saved
    }

    fun logout() {
        credentialsState.value = null
        userInfo = null
    }

    suspend fun clearCache() {
        detailMutex.withLock { details.clear() }
        // Le disque d'abord : les écrans qui se rechargent après la notification ne doivent pas relire l'ancien cache.
        val id = sourceId
        if (id != null) {
            diskMutex.withLock { withContext(Dispatchers.IO) { attempt { diskCache?.clear(id) } } }
        }
        clearHolder(live)
        clearHolder(vod)
        clearHolder(series)
    }

    /** Efface le cache disque de toutes les sources (suppression de la source, après [logout]). */
    suspend fun purgeDiskCache() {
        diskMutex.withLock { withContext(Dispatchers.IO) { attempt { diskCache?.clearAll() } } }
    }

    /**
     * Date de la dernière actualisation réussie connue : instantanés en mémoire, sinon date d'écriture des fichiers du
     * cache disque (disponible dès l'ouverture, même hors ligne).
     */
    suspend fun lastRefreshMs(): Long? {
        val id = sourceId ?: return null
        val inMemory = listOfNotNull(live.data?.fetchedAtMs, vod.data?.fetchedAtMs, series.data?.fetchedAtMs)
        val onDisk = withContext(Dispatchers.IO) {
            ContentType.entries.mapNotNull { type -> attempt { diskCache?.lastWriteMs(id, type) }.getOrNull() }
        }
        return (inMemory + onDisk).maxOrNull()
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

    /** Incrémenté quand l'instantané d'une section est remplacé ou vidé : les écrans se rechargent sans perdre leur place. */
    fun updates(type: ContentType): StateFlow<Long> = when (type) {
        ContentType.LIVE -> live.version.asStateFlow()
        ContentType.MOVIE -> vod.version.asStateFlow()
        ContentType.SERIES -> series.version.asStateFlow()
    }

    /** Heure de récupération du cache en mémoire d'une section, `null` s'il n'est pas chargé. */
    fun fetchedAt(type: ContentType): Long? = when (type) {
        ContentType.LIVE -> live.data?.fetchedAtMs
        ContentType.MOVIE -> vod.data?.fetchedAtMs
        ContentType.SERIES -> series.data?.fetchedAtMs
    }

    suspend fun categories(type: ContentType): List<Category> = when (type) {
        ContentType.LIVE -> ensure(live).categories
        ContentType.MOVIE -> ensure(vod).categories
        ContentType.SERIES -> ensure(series).categories
    }

    /** Catégories déjà en mémoire, sans rien charger (validation de la restauration). */
    fun peekCategories(type: ContentType): List<Category>? = when (type) {
        ContentType.LIVE -> live.data?.categories
        ContentType.MOVIE -> vod.data?.categories
        ContentType.SERIES -> series.data?.categories
    }

    /** Chaînes d'une catégorie, ou toutes les chaînes si [categoryId] est null. */
    suspend fun liveStreams(categoryId: String? = null): List<LiveStream> {
        val data = ensure(live)
        return if (categoryId == null) data.items else data.byCategory[categoryId].orEmpty()
    }

    /** Films ou séries d'une catégorie, ou tout le catalogue si [categoryId] est null. */
    suspend fun catalog(type: ContentType, categoryId: String? = null): List<CatalogItem> = when (type) {
        ContentType.LIVE -> ensure(live).catalogFor(categoryId)
        ContentType.MOVIE -> ensure(vod).catalogFor(categoryId)
        ContentType.SERIES -> ensure(series).catalogFor(categoryId)
    }

    /** Un élément du catalogue par identifiant (cartes « Reprendre », validation de la restauration). */
    suspend fun findItem(type: ContentType, id: String): CatalogItem? = when (type) {
        ContentType.LIVE -> ensure(live).catalogById[id]
        ContentType.MOVIE -> ensure(vod).catalogById[id]
        ContentType.SERIES -> ensure(series).catalogById[id]
    }

    /** Élément déjà en mémoire, sans rien charger. */
    fun peekItem(type: ContentType, id: String): CatalogItem? = when (type) {
        ContentType.LIVE -> live.data?.catalogById?.get(id)
        ContentType.MOVIE -> vod.data?.catalogById?.get(id)
        ContentType.SERIES -> series.data?.catalogById?.get(id)
    }

    /** Actualisation d'une section (métadonnées seulement) ; lève en cas d'échec, le cache est alors conservé. */
    override suspend fun refresh(type: ContentType) {
        when (type) {
            ContentType.LIVE -> refreshHolder(live)
            ContentType.MOVIE -> refreshHolder(vod)
            ContentType.SERIES -> refreshHolder(series)
        }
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

    // ------------------------------------------------------------- Recherche

    suspend fun search(query: String): SearchResults = coroutineScope {
        val q = query.normalizedForSearch()
        if (q.length < 2) return@coroutineScope SearchResults()
        val liveResults = async {
            attempt { ensure(live).searchIndex.filter { it.first.contains(q) }.take(MAX_RESULTS).map { it.second } }
        }
        val movies = async {
            attempt { ensure(vod).catalogSearchIndex.filter { it.first.contains(q) }.take(MAX_RESULTS).map { it.second } }
        }
        val seriesResults = async {
            attempt { ensure(series).catalogSearchIndex.filter { it.first.contains(q) }.take(MAX_RESULTS).map { it.second } }
        }
        SearchResults(
            live = liveResults.await().getOrDefault(emptyList()),
            movies = movies.await().getOrDefault(emptyList()),
            series = seriesResults.await().getOrDefault(emptyList()),
        )
    }

    // ------------------------------------------------------- URLs de lecture

    fun liveItem(streamId: String, name: String, icon: String?, number: Int? = null): PlayItem {
        val c = creds()
        val base = "${c.server}/live/${Uri.encode(c.username)}/${Uri.encode(c.password)}/$streamId"
        val favorite = FavoriteItem(ContentType.LIVE, streamId, name, icon)
        return if (c.outputFormat == "m3u8") {
            PlayItem(
                name, "$base.m3u8", fallbackUrl = "$base.ts", image = icon, liveStreamId = streamId,
                number = number, favorite = favorite,
            )
        } else {
            PlayItem(name, "$base.ts", image = icon, liveStreamId = streamId, number = number, favorite = favorite)
        }
    }

    fun movieItem(id: String, title: String, extension: String?, image: String?, info: PlayInfo? = null): PlayItem {
        val c = creds()
        val url = "${c.server}/movie/${Uri.encode(c.username)}/${Uri.encode(c.password)}/$id.${ext(extension)}"
        return PlayItem(
            title = title,
            url = url,
            image = image,
            progress = progressTarget(c, ProgressType.MOVIE, id, durationText = info?.duration),
            favorite = FavoriteItem(ContentType.MOVIE, id, title, image, extension),
            info = info,
        )
    }

    fun episodeItem(episode: Episode, seriesId: String, seriesTitle: String, seriesImage: String?): PlayItem {
        val c = creds()
        val url = "${c.server}/series/${Uri.encode(c.username)}/${Uri.encode(c.password)}/${episode.id}.${ext(episode.extension)}"
        return PlayItem(
            title = episode.title,
            url = url,
            subtitle = seriesTitle,
            image = episode.image,
            progress = progressTarget(
                c, ProgressType.EPISODE, episode.id, seriesId, episode.season, episode.number, durationText = episode.duration,
            ),
            favorite = FavoriteItem(ContentType.SERIES, seriesId, seriesTitle, seriesImage),
            info = PlayInfo(plot = episode.plot, duration = episode.duration),
        )
    }

    // -------------------------------------------------------------- Interne

    private fun progressTarget(
        c: Credentials,
        type: ProgressType,
        contentId: String,
        seriesId: String? = null,
        season: Int? = null,
        episode: Int? = null,
        durationText: String? = null,
    ): ProgressTarget? =
        if (c.sourceId.isBlank()) {
            null
        } else {
            ProgressTarget(c.sourceId, type, contentId, seriesId, season, episode, DurationHint.parseMs(durationText))
        }

    private fun creds(): Credentials = credentials ?: throw IllegalStateException("Aucun compte connecté.")

    private fun ext(raw: String?): String = raw?.trim()?.trimStart('.')?.takeIf { it.isNotBlank() } ?: "mp4"

    /**
     * Instantané en mémoire, sinon cache disque (affiché sans attendre le réseau, même si une actualisation est en cours),
     * sinon récupération complète de la section, partagée avec l'actualisation en cours s'il y en a une.
     */
    private suspend fun <T : Any> ensure(h: Holder<T>): SectionData<T> {
        h.data?.let { return it }
        val c = creds()
        val cached = h.loadMutex.withLock {
            h.data ?: readDisk(h, c)?.let { adoptFromDisk(h, c, it) }
        }
        if (cached != null) return cached
        refreshHolder(h)
        return h.data ?: throw IOException("Catalogue indisponible.")
    }

    private suspend fun <T : Any> refreshHolder(h: Holder<T>) {
        val c = creds()
        val requestedAt = clock.nowMs()
        h.refreshMutex.withLock {
            val current = h.data
            // Une récupération complète terminée pendant l'attente du verrou suffit ; un horodatage futur (horloge
            // de l'appareil fausse) ne compte jamais comme récent.
            if (current != null && current.fetchedAtMs in requestedAt..clock.nowMs()) return@withLock
            val fresh = try {
                fetch(h, c)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                throw refineFailure(c, e)
            }
            val previous = h.data ?: readDisk(h, c)
            if (previous != null && previous.items.isNotEmpty() && fresh.items.isEmpty()) {
                throw IOException("Le serveur a renvoyé un catalogue vide : le cache est conservé.")
            }
            persist(h, c, fresh)
            publish(h, c, fresh, notify = h.data != null)
            invalidateDetails(h.type)
        }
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

    private suspend fun <T : Any> fetch(h: Holder<T>, c: Credentials): SectionData<T> {
        val categories = api.list(c, h.categoriesAction, Category.serializer())
            .filter { it.id.isNotBlank() }
            .map { if (it.name.isBlank()) it.copy(name = "Sans nom") else it }
            .distinctBy { it.id }
        val items = api.list(c, h.itemsAction, h.serializer)
            .filter { h.idOf(it).isNotBlank() }
            .distinctBy(h.idOf)
        return build(h, categories, items, clock.nowMs())
    }

    private fun <T : Any> build(h: Holder<T>, categories: List<Category>, items: List<T>, fetchedAtMs: Long) =
        SectionData(categories, items, fetchedAtMs, h.categoryOf, h.nameOf) { h.toItem(it, clock.nowMs()) }

    private suspend fun <T : Any> readDisk(h: Holder<T>, c: Credentials): SectionData<T>? {
        if (diskCache == null || c.sourceId.isBlank()) return null
        return withContext(Dispatchers.IO) {
            diskCache.read(c.sourceId, h.type, h.serializer)?.let { build(h, it.categories, it.items, it.fetchedAtMs) }
        }
    }

    private suspend fun <T : Any> persist(h: Holder<T>, c: Credentials, data: SectionData<T>) {
        if (diskCache == null || c.sourceId.isBlank()) return
        diskMutex.withLock {
            // La source a pu être supprimée ou remplacée pendant la récupération : rien n'est écrit pour elle.
            ensureSameSource(c)
            withContext(Dispatchers.IO) {
                attempt {
                    diskCache.write(c.sourceId, h.type, SectionFile(data.fetchedAtMs, data.categories, data.items), h.serializer)
                }
            }
        }
    }

    /** Le cache disque ne remplace jamais un instantané déjà publié, notamment par une actualisation terminée entre-temps. */
    private fun <T : Any> adoptFromDisk(h: Holder<T>, c: Credentials, disk: SectionData<T>): SectionData<T> {
        ensureSameSource(c)
        return synchronized(h) { h.data ?: disk.also { h.data = it } }
    }

    private fun <T : Any> publish(h: Holder<T>, c: Credentials, data: SectionData<T>, notify: Boolean) {
        // La source a pu changer pendant la récupération : on n'applique jamais le catalogue d'une autre source.
        ensureSameSource(c)
        synchronized(h) { h.data = data }
        if (notify) h.version.update { it + 1 }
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

    private suspend fun <T : Any> clearHolder(h: Holder<T>) {
        h.loadMutex.withLock {
            if (h.data != null) {
                h.data = null
                h.version.update { it + 1 }
            }
        }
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
        )
    }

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

    private companion object {
        const val MAX_RESULTS = 60
    }
}
