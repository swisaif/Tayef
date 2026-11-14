package fr.swisaif.tayef.data

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.SystemWallClock
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressRepository
import fr.swisaif.tayef.domain.progress.ProgressTracker
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.refresh.CatalogSync
import fr.swisaif.tayef.domain.refresh.RefreshPolicy
import fr.swisaif.tayef.domain.session.SessionStateManager
import fr.swisaif.tayef.domain.splash.FullReload
import fr.swisaif.tayef.domain.splash.StartupCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

const val USER_AGENT = "Tayef/1.0 (Linux; Android TV)"

private val Context.progressDataStore by preferencesDataStore(name = "progress")
private val Context.settingsDataStore by preferencesDataStore(name = "settings")
private val Context.snapshotDataStore by preferencesDataStore(name = "session_snapshot")

/** Injection de dépendances manuelle : une seule instance pour toute l'app. */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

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

    val session = SessionStore(appContext, json)

    private val catalogCache = CatalogDiskCache(File(appContext.filesDir, "catalog-cache"), json)
    val repository = XtreamRepository(XtreamApi(httpClient, json), json, catalogCache, clock)
    val playback = PlaybackQueue()

    /** Données utilisateur, séparées du catalogue : progression, préférences, instantané de session. */
    val progress: ProgressRepository = DataStoreProgressRepository(appContext.progressDataStore, json)
    val settings = AppSettings(appContext.settingsDataStore)
    val sessionState = SessionStateManager(DataStoreSnapshotStore(appContext.snapshotDataStore), clock, appScope)

    private val progressWriter = ProgressWriter(progress, appScope)

    /** Actualisation des catalogues à chaque ouverture (D17) : une seule en vol, anti-rebond de 60 s. */
    val sync = CatalogSync(appScope, repository, clock, RefreshPolicy(), repository::classifyFailure)

    /** Introduction de démarrage et rechargement complet : jouée une seule fois, son libéré dès l'interruption. */
    val startup = StartupCoordinator(clock) { AndroidStartupSound(appContext) }
    val fullReload = FullReload(appScope, sync, startup)

    val watchedPolicy: StateFlow<WatchedPolicy> = settings.watchedThresholdPercent
        .map { WatchedPolicy(it) }
        .stateIn(appScope, SharingStarted.Eagerly, WatchedPolicy())

    /** Toute la progression de la source courante : un seul flux pour toutes les miniatures. */
    val progressByKey: StateFlow<Map<ProgressKey, ProgressRecord>> = repository.sourceIdFlow
        .flatMapLatest { id -> if (id == null) flowOf(emptyMap()) else progress.observe(id) }
        .stateIn(appScope, SharingStarted.Eagerly, emptyMap())

    fun newProgressTracker(): ProgressTracker = ProgressTracker(progressWriter, { watchedPolicy.value }, clock)

    /** Dernière section utilisée (préférence distincte de l'instantané) : focus initial de l'Accueil, même après 2 h. */
    @Volatile
    var lastSectionName: String? = null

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
        repository.purgeDiskCache()
        progress.clearAll()
        session.clearAll()
        sessionState.clear()
    }
}
