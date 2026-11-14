package fr.swisaif.tayef.domain.refresh

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Origine d'une demande d'actualisation ; les demandes « forcées » ignorent l'anti-rebond (maître 3.17). */
enum class RefreshReason(val forced: Boolean) {
    COLD_START(true),
    FOREGROUND(false),
    USER_RETRY(true),
    LONG_ABSENCE(true),

    /** Rechargement complet demandé explicitement (introduction puis indicateur sobre, voir `FullReload`). */
    FULL_RELOAD(true),
}

/** Anti-rebond : pas de nouvelle actualisation de premier plan avant [minForegroundIntervalMs] après un succès. */
class RefreshPolicy(val minForegroundIntervalMs: Long = MIN_FOREGROUND_INTERVAL_MS) {

    fun isDue(reason: RefreshReason, lastSuccessAtMs: Long?, nowMs: Long): Boolean {
        if (reason.forced || lastSuccessAtMs == null) return true
        if (lastSuccessAtMs > nowMs) return true
        return nowMs - lastSuccessAtMs >= minForegroundIntervalMs
    }

    companion object {
        const val MIN_FOREGROUND_INTERVAL_MS = 60_000L
    }
}

/** Récupère les métadonnées d'une section (jamais les vidéos) et remplace le cache en une transaction ; lève en cas d'échec. */
fun interface SectionRefresher {
    suspend fun refresh(type: ContentType)
}

/** Seul un refus d'authentification explicite propose « Modifier la source » ; le reste se réessaie. */
enum class SyncFailure { NETWORK, AUTH }

data class SyncState(
    val inProgress: Boolean = false,
    val lastSuccessAtMs: Long? = null,
    /** Échec global de la dernière passe (le plus grave des échecs de section) ; `null` si toutes les sections ont réussi. */
    val failure: SyncFailure? = null,
    /**
     * Échec **par section** de la dernière tentative : un échec sur les films ne rend pas le Live inutilisable (chaque
     * section garde son dernier catalogue valide) et chaque écran propose son propre « Réessayer ».
     */
    val sectionFailures: Map<ContentType, SyncFailure> = emptyMap(),
)

enum class RequestOutcome { STARTED, ATTACHED, SKIPPED }

/**
 * Actualisation des catalogues Live, Films et Séries (D17) :
 * - une seule actualisation en vol : une demande pendant qu'une autre est en cours s'y rattache (une demande forcée
 *   pendant une actualisation non forcée déclenche un seul passage forcé ensuite) ;
 * - sections traitées l'une après l'autre, chacune remplaçant son cache en une transaction ;
 * - anti-rebond par section, ignoré pour les demandes forcées (démarrage à froid, « Réessayer », absence longue) ;
 * - en cas d'échec, les données locales sont conservées : seul [SyncState.failure] change, sans boucle de nouvelle
 *   tentative.
 */
class CatalogSync(
    private val scope: CoroutineScope,
    private val refresher: SectionRefresher,
    private val clock: Clock,
    private val policy: RefreshPolicy = RefreshPolicy(),
    private val classify: (Throwable) -> SyncFailure = { SyncFailure.NETWORK },
    private val sections: List<ContentType> = listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES),
) {
    private val lock = Any()
    private val lastSuccess = HashMap<ContentType, Long>()
    private var running = false
    private var runningForced = false
    private var rerunForced = false
    private var generation = 0
    private var job: Job? = null

    private val _state = MutableStateFlow(SyncState())
    val state: StateFlow<SyncState> = _state.asStateFlow()

    /**
     * Demande une actualisation. [priority] : section traitée en premier (celle de l'écran qui va s'afficher) ; les autres
     * suivent dans l'ordre habituel. Les sections restent traitées l'une après l'autre : la priorité ne multiplie ni les
     * requêtes ni la mémoire utilisée, elle change seulement l'ordre. [only] : actualise cette seule section (« Réessayer »
     * d'un écran dont la section a échoué) ; une actualisation déjà en cours reste l'unique opération (la demande s'y
     * rattache), jamais deux téléchargements identiques en parallèle.
     */
    fun request(reason: RefreshReason, priority: ContentType? = null, only: ContentType? = null): RequestOutcome = synchronized(lock) {
        if (running) {
            if (reason.forced && !runningForced) rerunForced = true
            return RequestOutcome.ATTACHED
        }
        val now = clock.nowMs()
        val ordered = prioritized(only ?: priority).filter { only == null || it == only }
        val due = ordered.filter { policy.isDue(reason, lastSuccess[it], now) }
        if (due.isEmpty()) return RequestOutcome.SKIPPED
        running = true
        runningForced = reason.forced
        val token = ++generation
        _state.update { it.copy(inProgress = true) }
        job = scope.launch { run(due, ordered, token) }
        RequestOutcome.STARTED
    }

    private fun prioritized(priority: ContentType?): List<ContentType> =
        if (priority != null && priority in sections) listOf(priority) + sections.filter { it != priority } else sections

    /** Suppression de la source : arrête l'actualisation en cours et oublie les dates de succès. */
    fun cancelAndReset() {
        val toCancel = synchronized(lock) {
            generation++
            lastSuccess.clear()
            rerunForced = false
            running = false
            _state.value = SyncState()
            job.also { job = null }
        }
        toCancel?.cancel()
    }

    private suspend fun run(initial: List<ContentType>, order: List<ContentType>, token: Int) {
        var finished = false
        try {
            var todo = initial
            while (true) {
                var failure: SyncFailure? = null
                for (type in todo) {
                    try {
                        refresher.refresh(type)
                        val now = clock.nowMs()
                        // Une exécution annulée qui se termine après la remise à zéro n'écrit plus rien.
                        synchronized(lock) {
                            if (token == generation) {
                                lastSuccess[type] = now
                                _state.update { it.copy(lastSuccessAtMs = now, sectionFailures = it.sectionFailures - type) }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        val kind = classify(e)
                        if (failure == null || kind == SyncFailure.AUTH) failure = kind
                        // L'échec d'une section est publié aussitôt : son écran propose « Réessayer » sans attendre les autres.
                        synchronized(lock) {
                            if (token == generation) _state.update { it.copy(sectionFailures = it.sectionFailures + (type to kind)) }
                        }
                    }
                }
                val again = synchronized(lock) {
                    if (token != generation) {
                        false
                    } else {
                        _state.update { it.copy(failure = failure) }
                        if (rerunForced) {
                            rerunForced = false
                            runningForced = true
                            true
                        } else {
                            running = false
                            _state.update { it.copy(inProgress = false) }
                            false
                        }
                    }
                }
                if (!again) {
                    finished = true
                    break
                }
                todo = order
            }
        } finally {
            if (!finished) {
                synchronized(lock) {
                    if (token == generation) {
                        running = false
                        _state.update { it.copy(inProgress = false) }
                    }
                }
            }
        }
    }
}