package fr.swisaif.tayef.data

import android.content.Context
import fr.swisaif.tayef.BuildConfig
import androidx.datastore.preferences.preferencesDataStore
import coil.imageLoader
import fr.swisaif.tayef.data.db.DatabaseMaintenance
import fr.swisaif.tayef.data.db.RoomCatalogStore
import fr.swisaif.tayef.data.db.TayefDatabase
import fr.swisaif.tayef.data.watchnext.DataStoreWatchNextStore
import fr.swisaif.tayef.data.watchnext.TvProviderWatchNextGateway
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.SystemWallClock
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.favorites.FavoritesRepository
import fr.swisaif.tayef.domain.history.HistoryKey
import fr.swisaif.tayef.domain.history.HistoryRepository
import fr.swisaif.tayef.domain.library.LibraryActions
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressRepository
import fr.swisaif.tayef.domain.progress.ProgressTracker
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.refresh.CatalogSync
import fr.swisaif.tayef.domain.refresh.RefreshPolicy
import fr.swisaif.tayef.domain.refresh.PeriodicRefresh
import fr.swisaif.tayef.domain.search.SearchHistoryRepository
import fr.swisaif.tayef.domain.session.SessionStateManager
import fr.swisaif.tayef.domain.splash.FullReload
import fr.swisaif.tayef.domain.splash.StartupCoordinator
import fr.swisaif.tayef.domain.splash.StartupDataProbe
import fr.swisaif.tayef.domain.splash.StartupPreparation
import fr.swisaif.tayef.domain.splash.StartupVisuals
import fr.swisaif.tayef.domain.storage.StorageUpkeep
import fr.swisaif.tayef.domain.watchnext.ContentAvailability
import fr.swisaif.tayef.domain.watchnext.ResumeInbox
import fr.swisaif.tayef.domain.watchnext.ResumeResolver
import fr.swisaif.tayef.domain.watchnext.WatchNextInputs
import fr.swisaif.tayef.domain.watchnext.WatchNextState
import fr.swisaif.tayef.domain.watchnext.WatchNextStore
import fr.swisaif.tayef.domain.watchnext.WatchNextSync
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

const val USER_AGENT = "Tayef/1.0 (Linux; Android TV)"

private val Context.progressDataStore by preferencesDataStore(name = "progress")
private val Context.settingsDataStore by preferencesDataStore(name = "settings")
private val Context.snapshotDataStore by preferencesDataStore(name = "session_snapshot")
private val Context.watchNextDataStore by preferencesDataStore(name = "watch_next")

/** Injection de dépendances manuelle : une seule instance pour toute l'app. */
class AppContainer(context: Context) {

    val appContext: android.content.Context = context.applicationContext

    // Les panels Xtream renvoient souvent des nombres en texte (et inversement) : on reste tolérant.
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    val clock: Clock = SystemWallClock

    /** Portée applicative : écritures de progression et d'instantané, actualisation ; survit à la sortie des écrans. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        // L'ancien cache JSON du catalogue (avant Room) n'est plus lu : on libère l'espace, hors thread principal.
        appScope.launch(Dispatchers.IO) { File(appContext.filesDir, "catalog-cache").deleteRecursively() }
    }

    val session = SessionStore(appContext, json)

    /** Base locale (Room) : le catalogue y est écrit par lots et lu par pages, jamais chargé en entier en mémoire. */
    val database: TayefDatabase by lazy { TayefDatabase.open(appContext) }

    /** Entretien de la base (ticket #61) : journal WAL vidé après chaque actualisation validée, compactage conditionnel. */
    val databaseMaintenance = DatabaseMaintenance(database)
    private val catalogStore: CatalogStore = RoomCatalogStore(database, afterCommit = { databaseMaintenance.checkpoint() })
    // Films et séries : autres langues masquées dès le départ (défaut du réglage, ticket #108), avant la lecture du réglage.
    /** Mesures de la dernière synchronisation de chaque section (ticket #123, Réglages → diagnostic), en mémoire. */
    val syncDiagnostics = SyncDiagnostics(clock)

    // Ticket #86 : les verrous arrivent du réglage ; les lectures par identifiant les attendent au démarrage.
    val repository = XtreamRepository(
        XtreamApi(httpClient, json), json, catalogStore, clock,
        languages = ContentLanguage.MAIN, locksKnown = false, diagnostics = syncDiagnostics,
    )
    val playback = PlaybackQueue()

    /** Données utilisateur, séparées du catalogue : progression, préférences, instantané de session. */
    private val progressStore = DataStoreProgressRepository(appContext.progressDataStore, json)
    val progress: ProgressRepository = progressStore
    val settings = AppSettings(appContext.settingsDataStore)

    /** Bip de navigation (ticket #33), suit le réglage « Son de navigation ». */
    val navigationSound = NavigationSound(appContext).also { sound ->
        appScope.launch { settings.navigationSoundEnabled.collect { sound.enabled = it } }
    }

    init {
        // Réglage « Films et séries dans d'autres langues » (ticket #108) : les écrans se rechargent depuis la base.
        appScope.launch {
            settings.otherLanguagesShown.collect { shown -> repository.setShownLanguages(if (shown) null else ContentLanguage.MAIN) }
        }
    }

    /** Chaînes LIVE regardées récemment (raccourci « Récentes ») : donnée utilisateur, hors catalogue. */
    val recentChannels = RecentChannelsStore(appContext.settingsDataStore)

    /** Reprise des programmes revus (rattrapage, ticket #87), par source : donnée utilisateur, hors catalogue. */
    val replayResume = ReplayResumeStore(appContext.settingsDataStore, json)

    /** Catégories masquées par l'utilisateur, par source (ticket #85) : donnée utilisateur, hors catalogue. */
    val hiddenCategories = HiddenCategoriesStore(appContext.settingsDataStore)

    /** Code PIN de l'appareil, catégories verrouillées par source et déverrouillage de session (ticket #86). */
    val parental = ParentalControl(appContext.settingsDataStore, LockedCategoriesStore(appContext.settingsDataStore), clock)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val locksOfSource = repository.sourceIdFlow.flatMapLatest { id ->
        if (id == null) flowOf(emptyMap()) else parental.effectiveLocks(id)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val rawLocksOfSource = repository.sourceIdFlow.flatMapLatest { id ->
        if (id == null) flowOf(emptyMap()) else parental.lockedCategories.observe(id)
    }

    /** La source courante a des catégories verrouillées (même si la session est déverrouillée). */
    @Volatile
    private var sourceHasLocks = false

    /**
     * Fin de session du contrôle parental (passage en arrière-plan, ticket #86) : re-verrouille, et dit si l'écran devra
     * revenir à l'Accueil au retour (un contenu verrouillé ouvert pendant la session ne doit pas rester affiché).
     */
    fun endParentalSession(): Boolean {
        val wasUnlocked = parental.unlocked.value
        parental.lock()
        return fr.swisaif.tayef.domain.parental.ParentalSession.mustReturnHome(wasUnlocked, sourceHasLocks)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val hiddenOfSource = repository.sourceIdFlow.flatMapLatest { id ->
        if (id == null) flowOf(emptyMap()) else hiddenCategories.observe(id)
    }

    init {
        // Ticket #85 : les écrans se rechargent depuis la base quand un masque change, sans réseau.
        appScope.launch { hiddenOfSource.collect { repository.setHiddenCategories(it) } }
        // Ticket #86 : catégories verrouillées actives (code défini, session non déverrouillée) exclues du catalogue.
        appScope.launch { locksOfSource.collect { repository.setLockedCategories(it) } }
        appScope.launch { rawLocksOfSource.collect { locks -> sourceHasLocks = locks.values.any { it.isNotEmpty() } } }
    }
    /** Démarrage actuel de l'appareil, lu une fois par processus (il ne change qu'au redémarrage de la box). */
    private val bootId: Long? by lazy { DeviceBoot.id(appContext) }

    val sessionState = SessionStateManager(DataStoreSnapshotStore(appContext.snapshotDataStore), clock, appScope, bootId = { bootId })

    private val progressWriter = ProgressWriter(progress, appScope)

    /**
     * Actualisation des catalogues (D17, ticket #54) : Room d'abord ; une section n'est retéléchargée que si elle a plus
     * de 2 h (date lue en base après un redémarrage), sauf « Réessayer » ou rechargement complet. Une seule en vol.
     */
    val sync = CatalogSync(
        appScope, repository, clock, RefreshPolicy(), repository::classifyFailure,
        storedSuccessAt = repository::lastSuccessAt,
        // Ticket #124 : une section en échec réseau est réessayée seule après 30 s puis 2 min, jamais pendant une lecture.
        retryDelaysMs = listOf(30_000L, 120_000L),
        canRetry = { !playbackActive.value },
    )

    /** Vrai pendant qu'une vidéo est à l'écran : la mise à jour régulière du catalogue attend la fin de la lecture. */
    val playbackActive = MutableStateFlow(false)

    /**
     * Entretien du stockage hors navigation (ticket #61) : à la fin d'une actualisation, la base est compactée si les
     * pages libres le justifient ; jamais pendant une lecture ni une actualisation (voir [StorageUpkeep]).
     */
    val storageUpkeep = StorageUpkeep(appScope, sync.state.map { it.inProgress }, playbackActive) {
        val start = clock.elapsedMs()
        val compacted = databaseMaintenance.compactIfNeeded(syncInProgress = sync.state.value.inProgress, playbackActive = playbackActive.value)
        // Ticket #123 : un compactage bloque les écritures ; sa durée est montrée dans le diagnostic.
        if (compacted) syncDiagnostics.recordCompact(clock.elapsedMs() - start)
    }

    /** Place occupée (cache d'images, catalogue) et vidage du cache d'images, pour l'écran Compte (ticket #61). */
    val storageUsage = StorageUsage(
        imageCache = { appContext.imageLoader.diskCache },
        clearMemoryCache = { ImageStorage.clearMemory(appContext.imageLoader) },
        catalogBytes = { databaseMaintenance.fileBytes() },
    )

    /** Vérification régulière (15 min) de l'âge du catalogue tant que Tayef est visible ; voir [PeriodicRefresh]. */
    val periodicRefresh = PeriodicRefresh(sync, playbackActive, canRefresh = { repository.sourceId != null })

    /** Introduction de démarrage et rechargement complet : jouée une seule fois, son libéré dès l'interruption. */
    val startup = StartupCoordinator(clock) { AndroidStartupSound(appContext) }
    val fullReload = FullReload(appScope, sync, startup)

    /**
     * Préparation des données utiles au démarrage, en parallèle de l'introduction (fenêtre de 4 s au plus) : suit la
     * section prioritaire de la synchronisation et prévient `startup` dès que de quoi afficher l'application existe.
     */
    val preparation = StartupPreparation(
        scope = appScope,
        sync = sync,
        coordinator = startup,
        probe = StartupDataProbe { type -> repository.hasUsableData(type) },
        // Ticket #10 : visuels des tuiles choisis et images mises en cache disque pendant l'introduction.
        visuals = StartupVisuals { HomeTileArtPrefetch.prefetch(appContext, HomeTileArtLoader(repository, homeTileArt).chooseAll()) },
    )

    val watchedPolicy: StateFlow<WatchedPolicy> = settings.watchedThresholdPercent
        .map { WatchedPolicy(it) }
        .stateIn(appScope, SharingStarted.Eagerly, WatchedPolicy())

    /** Toute la progression de la source courante : un seul flux pour toutes les miniatures. */
    val progressByKey: StateFlow<Map<ProgressKey, ProgressRecord>> = repository.sourceIdFlow
        .flatMapLatest { id -> if (id == null) flowOf(emptyMap()) else progress.observe(id) }
        .stateIn(appScope, SharingStarted.Eagerly, emptyMap())

    /** Client du compte Tayef (#172) : absent sans adresse de serveur à la compilation (`-PtayefServerBaseUrl=https://…`). */
    private val tayefClient: TayefAccountClient? = TayefAccountApi.create(BuildConfig.TAYEF_SERVER_BASE_URL, json, httpClient)

    /**
     * Favoris (source + type + identifiant) : même DataStore « session » qu'avant, sans migration de fichier. Journal de
     * synchronisation seulement si un serveur Tayef est configuré (#231).
     */
    private val favoritesStore = DataStoreFavoritesRepository(appContext.sessionDataStore, json, clock, recordSyncChanges = tayefClient != null)
    val favorites: FavoritesRepository = favoritesStore

    /** Entrées d'historique retirées par l'utilisateur ; la progression elle-même n'est jamais modifiée. */
    val history: HistoryRepository = DataStoreHistoryRepository(appContext.progressDataStore, json)

    /** Actions locales sur favoris et historique : écrites dans la portée applicative, jamais perdues à la sortie d'un écran. */
    val library = LibraryActions(favorites, history, { repository.sourceId }, clock, appScope)

    /** Favoris de la source courante : un seul flux pour détails, recherche, catalogue, historique, chaînes et Accueil. */
    val favoriteItems: StateFlow<List<FavoriteItem>> = repository.sourceIdFlow
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else favorites.observe(id) }
        .stateIn(appScope, SharingStarted.Eagerly, emptyList())

    val favoriteKeys: StateFlow<Set<FavoriteKey>> = favoriteItems
        .map { list -> list.mapTo(HashSet()) { it.favoriteKey } }
        .stateIn(appScope, SharingStarted.Eagerly, emptySet())

    /**
     * Compte Tayef (#172) : adresse du serveur fixée à la compilation (`-PtayefServerBaseUrl=https://…`) ; sans elle,
     * aucun appel et l'écran « Compte Tayef » est masqué.
     */
    val tayefAccount = TayefAccountService(
        scope = appScope,
        client = tayefClient,
        store = TayefAccountStore(appContext, json),
        sourceIdFlow = repository.sourceIdFlow,
        currentSourceId = { repository.sourceId },
        progress = progressStore,
        favorites = favoritesStore,
        playbackActive = playbackActive,
        clock = clock,
    )

    init {
        // Synchronisation après chaque lecture et à chaque changement de favori ; rien sans serveur configuré.
        if (tayefAccount.configured) appScope.launch {
            var wasPlaying = playbackActive.value
            playbackActive.collect { active ->
                if (wasPlaying && !active) tayefAccount.requestSync()
                wasPlaying = active
            }
        }
        if (tayefAccount.configured) appScope.launch {
            var previous = favoriteItems.value
            favoriteItems.collect { current ->
                if (current != previous) {
                    previous = current
                    tayefAccount.requestSync()
                }
            }
        }
    }

    /** Entrées d'historique retirées de la source courante (instant du retrait). */
    val hiddenHistory: StateFlow<Map<HistoryKey, Long>> = repository.sourceIdFlow
        .flatMapLatest { id -> if (id == null) flowOf(emptyMap()) else history.observeHidden(id) }
        .stateIn(appScope, SharingStarted.Eagerly, emptyMap())

    /**
     * Les 6 dernières recherches validées, par source : donnée locale, jamais transmise ; effacée avec la source. Même
     * DataStore que les réglages (clés `search_history_<source>`).
     */
    val searchHistory: SearchHistoryRepository = DataStoreSearchHistoryRepository(appContext.settingsDataStore, json)

    // ------------------------------------------------------------------------ Watch Next (accueil système)

    /** Correspondance jeton opaque → contenu : seule elle permet de résoudre un lien de reprise du lanceur. */
    val watchNextStore: WatchNextStore = DataStoreWatchNextStore(appContext.watchNextDataStore, json)

    /** Un contenu a-t-il disparu du catalogue local ? On ne l'affirme que si le catalogue de sa section est complet. */
    private val contentAvailability = ContentAvailability { ref ->
        val (type, id) = when (ref.type) {
            ProgressType.MOVIE -> ContentType.MOVIE to ref.contentId
            ProgressType.EPISODE -> ContentType.SERIES to (ref.seriesId ?: return@ContentAvailability null)
            ProgressType.SERIES -> return@ContentAvailability null
        }
        attempt { if (repository.isComplete(type)) repository.findItem(type, id) != null else null }.getOrNull()
    }

    /** Ce que la publication lit de la base locale : progression, retraits d'historique, seuils ; jamais les identifiants publiés. */
    private val watchNextInputs = WatchNextInputs {
        val creds = repository.credentials
        val id = creds?.sourceId?.takeIf { it.isNotBlank() }
        if (creds == null || id == null) {
            null
        } else {
            WatchNextState(
                sourceId = id,
                records = progress.observe(id).first().values,
                hidden = history.observeHidden(id).first(),
                policy = watchedPolicy.value,
                secrets = listOf(creds.username, creds.password),
            )
        }
    }

    /** Publication Watch Next regroupée, aux moments utiles (pause, sortie du lecteur, arrière-plan…) ; la base locale reste la vérité. */
    val watchNext = WatchNextSync(
        scope = appScope,
        inputs = watchNextInputs,
        availability = contentAvailability,
        gateway = TvProviderWatchNextGateway(appContext),
        store = watchNextStore,
    )

    /** Lien de reprise reçu du lanceur (à froid ou à chaud), en attente d'être exécuté par la navigation. */
    val resumeInbox = ResumeInbox()

    val resumeResolver = ResumeResolver(watchNextStore, progress, { watchedPolicy.value }, { repository.sourceId }, contentAvailability)

    init {
        // Un retrait ou un rétablissement d'historique, une connexion ou une déconnexion : l'accueil système suit.
        appScope.launch { hiddenHistory.collect { watchNext.request() } }
        appScope.launch { repository.sourceIdFlow.collect { watchNext.request() } }
    }

    init {
        // Favoris d'avant l'identification par source : adoptés une fois par la première source connue.
        appScope.launch {
            val id = repository.sourceIdFlow.filterNotNull().first()
            attempt { favorites.adoptLegacy(id) }
        }
    }

    fun newProgressTracker(): ProgressTracker = ProgressTracker(progressWriter, { watchedPolicy.value }, clock)

    /** Dernière section utilisée (préférence distincte de l'instantané) : focus initial de l'Accueil, même après 2 h. */
    @Volatile
    var lastSectionName: String? = null

    /** Visuels des tuiles de l'Accueil, stables pendant la session (ticket #2). */
    /** Sous-titres ajoutés par l'utilisateur, copiés dans le dossier privé de Tayef (ticket #94). */
    val externalSubtitles = ExternalSubtitles(java.io.File(appContext.filesDir, "subtitles"))

    /** Test de débit des Réglages (ticket #91), sur le serveur de l'utilisateur. */
    val speedTest = SpeedTest(httpClient, clock)

    val homeTileArt = fr.swisaif.tayef.domain.catalog.HomeTileArtMemory()

    /**
     * Rappel d'expiration de l'Accueil (ticket #96) : date `exp_date` du compte déjà lu, sinon lue une fois sur le serveur de
     * l'utilisateur (requête du compte, sans catalogue) ; un échec réseau donne simplement « pas de rappel ».
     */
    val expiryReminder = ExpiryReminderSource(
        expDate = { (repository.userInfo ?: attempt { repository.refreshUserInfo() }.getOrNull())?.expDate },
        lastShownDay = { settings.expiryReminderDay() },
        markShown = { settings.setExpiryReminderDay(it) },
        clock = clock,
    )

    /**
     * Suppression de la source (après confirmation explicite) : identifiants, catalogue, progression, statuts
     * « regardé », favoris et instantané de session associés (maître 6.4).
     */
    suspend fun deleteSource() {
        sync.cancelAndReset()
        // Identifiants hors mémoire d'abord : plus aucune actualisation en vol ne peut réécrire le cache de cette source.
        repository.logout()
        playback.set(emptyList(), 0, false)
        repository.clearCache()
        repository.purgeCatalog()
        progress.clearAll()
        history.clearAll()
        recentChannels.clearAll()
        replayResume.clearAll()
        hiddenCategories.clearAll()
        parental.lockedCategories.clearAll()
        searchHistory.clearAll()
        favorites.clearAll()
        // Effacé ici tout de suite ; le serveur est prévenu en arrière-plan, jamais attendu.
        tayefAccount.unlinkNow()
        withContext(Dispatchers.IO) { externalSubtitles.clear() }
        // Plus aucune carte à l'accueil système, plus aucune correspondance : un lien déjà publié se résout en « indisponible ».
        attempt { watchNext.clearAll() }
        session.clearAll()
        sessionState.clear()
    }
}
