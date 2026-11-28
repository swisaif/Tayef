package fr.swisaif.tayef.domain.session

import fr.swisaif.tayef.domain.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Contexte de navigation publié par les écrans, sans secret. */
data class SessionContext(
    val section: String? = null,
    val path: List<String> = emptyList(),
    val sort: String? = null,
    val scroll: List<ScrollPosition> = emptyList(),
    val focusKey: String? = null,
    val selected: SelectedContent? = null,
    val playerOpen: Boolean = false,
)

/**
 * Seul porteur de la continuité de session (D16, D19) :
 * - garde le contexte courant en mémoire et l'écrit dans l'instantané (anti-rebond ≈ 500 ms, jamais sur le thread
 *   principal) ainsi qu'à chaque `onStop` ;
 * - distingue le démarrage à froid, le retour d'arrière-plan et la sortie confirmée ;
 * - applique la règle des 2 h (via [SessionPolicy], horloge injectable) ;
 * - fournit le contexte à restaurer, une seule fois par niveau.
 *
 * Il ne relance jamais de lecture : il ne connaît que des identifiants.
 */
class SessionStateManager(
    private val store: SnapshotStore,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val policy: SessionPolicy = SessionPolicy(clock),
    private val debounceMs: Long = DEBOUNCE_MS,
    /** Identifiant du démarrage actuel de l'appareil (ticket #56) ; `null` si l'appareil ne le fournit pas. */
    private val bootId: () -> Long? = { null },
) {
    private val lock = Any()
    private val saveMutex = Mutex()

    private var context = SessionContext()
    private var sourceId: String? = null
    private var exitConfirmed = false
    private var lastStopAtMs: Long? = null
    private var coldStartDone = false
    private var persistJob: Job? = null

    private var restoreSnapshot: SessionSnapshot? = null
    private var sectionTaken = false
    private var levelTaken = false
    private var selectedTaken = false

    /**
     * À appeler à la création de l'activité, avant d'afficher la navigation.
     * @param activityRecreated vrai si l'activité est recréée dans un processus qui a déjà démarré (rotation, langue).
     */
    suspend fun startup(sourceId: String?, activityRecreated: Boolean): StartDecision {
        synchronized(lock) { this.sourceId = sourceId }
        if (activityRecreated && synchronized(lock) { coldStartDone }) return StartDecision.Continue

        val stored = store.load()?.takeIf { it.sourceId == null || it.sourceId == sourceId }
        val decision = policy.decideColdStart(stored, bootId())
        synchronized(lock) {
            coldStartDone = true
            exitConfirmed = false
            lastStopAtMs = null
            sectionTaken = false
            levelTaken = false
            selectedTaken = false
            when (decision) {
                is StartDecision.Restore -> {
                    context = decision.snapshot.toContext()
                    restoreSnapshot = decision.snapshot
                }
                else -> {
                    context = SessionContext()
                    restoreSnapshot = null
                }
            }
        }
        if (decision is StartDecision.Fresh) store.clear()
        return decision
    }

    /**
     * À appeler à chaque `ON_START`. Une seule évaluation par passage en arrière-plan ; sans `onStop` préalable
     * (premier démarrage de l'activité), la décision a déjà été prise par [startup].
     */
    fun foreground(): StartDecision {
        val stopAt = synchronized(lock) {
            if (!coldStartDone) return StartDecision.Continue
            lastStopAtMs.also { lastStopAtMs = null }
        } ?: return StartDecision.Continue
        val decision = policy.decideForeground(stopAt)
        if (decision is StartDecision.Fresh) {
            synchronized(lock) {
                context = SessionContext()
                restoreSnapshot = null
                persistJob?.cancel()
            }
            scope.launch { saveMutex.withLock { store.clear() } }
        }
        return decision
    }

    /** Publie un changement de contexte (destination, défilement, focus) ; écriture différée. */
    fun update(transform: (SessionContext) -> SessionContext) {
        synchronized(lock) {
            if (exitConfirmed) return
            context = transform(context)
            persistJob?.cancel()
            persistJob = scope.launch {
                delay(debounceMs)
                persistNow()
            }
        }
    }

    /** `onStop` : horodatage en heure murale et écriture immédiate (survit à la mort du processus). */
    fun onStop() {
        synchronized(lock) {
            lastStopAtMs = clock.nowMs()
            persistJob?.cancel()
        }
        scope.launch { persistNow() }
    }

    /** Sortie confirmée par l'utilisateur : le prochain démarrage sera sur l'Accueil. Écrit avant de rendre la main. */
    suspend fun confirmExit() {
        synchronized(lock) {
            exitConfirmed = true
            persistJob?.cancel()
        }
        persistNow()
    }

    /** Suppression de la source : plus rien à restaurer. */
    fun clear() {
        synchronized(lock) {
            context = SessionContext()
            restoreSnapshot = null
            exitConfirmed = false
            sourceId = null
            persistJob?.cancel()
        }
        scope.launch { saveMutex.withLock { store.clear() } }
    }

    fun setSourceId(id: String?) {
        synchronized(lock) { sourceId = id }
    }

    fun currentSnapshot(): SessionSnapshot = synchronized(lock) { buildSnapshot() }

    /** Section à rouvrir au démarrage (une seule fois). */
    fun takeSectionRestore(): String? = synchronized(lock) {
        val snapshot = restoreSnapshot
        if (snapshot == null || sectionTaken) null else snapshot.section.also { sectionTaken = true }
    }

    /** Chemin, défilement et focus de [section] (une seule fois) ; `null` si l'instantané concerne une autre section. */
    fun takeLevelRestore(section: String): SessionSnapshot? = synchronized(lock) {
        val snapshot = restoreSnapshot
        if (snapshot == null || levelTaken || snapshot.section != section) null else snapshot.also { levelTaken = true }
    }

    /**
     * Instantané à valider pour rouvrir la fiche au démarrage (une seule fois) ; `null` s'il n'y avait pas de fiche
     * ouverte. Jamais le lecteur.
     */
    fun takeSelectedSnapshot(): SessionSnapshot? = synchronized(lock) {
        val snapshot = restoreSnapshot
        if (snapshot == null || selectedTaken) return@synchronized null
        selectedTaken = true
        snapshot.takeIf { it.selected != null }
    }

    /** Fiche à rouvrir au démarrage (une seule fois) ; jamais le lecteur. */
    fun takeSelectedRestore(): SelectedContent? = takeSelectedSnapshot()?.selected

    private suspend fun persistNow() = saveMutex.withLock {
        val snapshot = synchronized(lock) { if (sourceId == null) null else buildSnapshot() }
        if (snapshot != null) store.save(snapshot)
    }

    private fun buildSnapshot(): SessionSnapshot = SessionSnapshot(
        savedAtMs = clock.nowMs(),
        exitConfirmed = exitConfirmed,
        sourceId = sourceId,
        section = context.section,
        path = context.path,
        sort = context.sort,
        scroll = context.scroll,
        focusKey = context.focusKey,
        selected = context.selected,
        playerOpen = context.playerOpen,
        bootId = bootId(),
    )

    private fun SessionSnapshot.toContext() = SessionContext(
        section = section,
        path = path,
        sort = sort,
        scroll = scroll,
        focusKey = focusKey,
        selected = selected,
        playerOpen = false,
    )

    companion object {
        const val DEBOUNCE_MS = 500L
    }
}
