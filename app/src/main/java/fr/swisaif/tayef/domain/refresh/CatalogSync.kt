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

/**
 * Origine d'une demande d'actualisation. Ticket #54 : **Room d'abord**. Seules les demandes explicites de l'utilisateur
 * (« Réessayer », rechargement complet) sont « forcées » ; le démarrage à froid, l'absence longue et le retour au premier
 * plan n'actualisent qu'un catalogue plus vieux que [RefreshPolicy.maxAgeMs].
 */
enum class RefreshReason(val forced: Boolean) {
    COLD_START(false),
    FOREGROUND(false),
    USER_RETRY(true),
    LONG_ABSENCE(false),

    /** Rechargement complet demandé explicitement (introduction puis indicateur sobre, voir `FullReload`). */
    FULL_RELOAD(true),
}

/**
 * Âge maximal du catalogue local (ticket #54) : une section n'est retéléchargée que si sa dernière actualisation réussie
 * date de plus de [maxAgeMs] (2 h par défaut), ou si elle n'a jamais réussi. Entre deux, tout vient de Room.
 */
class RefreshPolicy(val maxAgeMs: Long = MAX_AGE_MS) {

    fun isDue(reason: RefreshReason, lastSuccessAtMs: Long?, nowMs: Long): Boolean {
        if (reason.forced || lastSuccessAtMs == null) return true
        // Horloge reculée (succès « dans le futur ») : on préfère actualiser plutôt que de bloquer l'actualisation.
        if (lastSuccessAtMs > nowMs) return true
        return nowMs - lastSuccessAtMs >= maxAgeMs
    }

    companion object {
        const val MAX_AGE_MS = 2L * 60 * 60 * 1000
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
    /** Avancement de la passe en cours, par section (le serveur ne donne pas de taille : pas de faux pourcentage plus fin). */
    val totalSections: Int = 0,
    val doneSections: Int = 0,
    val currentSection: ContentType? = null,
)

enum class RequestOutcome { STARTED, ATTACHED, SKIPPED }

/**
 * Actualisation des catalogues Live, Films et Séries (D17) :
 * - une seule actualisation en vol : une demande pendant qu'une autre est en cours s'y rattache (une demande forcée
 *   pendant une actualisation non forcée déclenche un seul passage forcé ensuite) ;
 * - sections traitées l'une après l'autre, chacune remplaçant son cache en une transaction ;
 * - âge maximal par section ([RefreshPolicy]), ignoré pour les demandes forcées (« Réessayer », rechargement complet) ;
 *   après un redémarrage du processus, l'âge vient de la base ([storedSuccessAt]) : un catalogue récent n'est pas
 *   retéléchargé au démarrage ;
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
    /** Date de la dernière actualisation réussie enregistrée en base (Room), lue quand elle n'est pas connue en mémoire. */
    private val storedSuccessAt: suspend (ContentType) -> Long? = { null },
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

    /**
     * Section dont la date de succès n'est pas connue en mémoire (processus redémarré) : la date enregistrée en base
     * décide. Récente → rien n'est téléchargé et la date est retenue en mémoire (les demandes suivantes sont décidées
     * sans relire la base). Lecture impossible → on actualise, comme sans cache.
     */
    private suspend fun isFreshInStore(type: ContentType, token: Int): Boolean {
        if (synchronized(lock) { lastSuccess[type] } != null) return false
        val stored = try {
            storedSuccessAt(type)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return false
        if (policy.isDue(RefreshReason.FOREGROUND, stored, clock.nowMs())) return false
        synchronized(lock) {
            if (token == generation) {
                lastSuccess[type] = stored
                _state.update { state -> state.copy(lastSuccessAtMs = maxOf(state.lastSuccessAtMs ?: stored, stored)) }
            }
        }
        return true
    }

    private fun publish(token: Int, change: (SyncState) -> SyncState) {
        synchronized(lock) { if (token == generation) _state.update(change) }
    }

    private suspend fun run(initial: List<ContentType>, order: List<ContentType>, token: Int) {
        var finished = false
        try {
            var todo = initial
            while (true) {
                var failure: SyncFailure? = null
                val forcedPass = synchronized(lock) { runningForced }
                publish(token) { it.copy(totalSections = todo.size, doneSections = 0, currentSection = null) }
                for (type in todo) {
                    publish(token) { it.copy(currentSection = type) }
                    try {
                        if (!forcedPass && isFreshInStore(type, token)) continue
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
                                                publish(token) { it.copy(doneSections = it.doneSections + 1) }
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
                            _state.update { it.copy(inProgress = false, currentSection = null) }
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