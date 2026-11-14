package fr.swisaif.tayef.domain.splash

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.refresh.CatalogSync
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.domain.session.StartDecision
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Ce que l'interface affiche au démarrage ou pendant un rechargement complet. */
sealed interface StartupPhase {
    /** Initialisation locale en cours (identifiants, état de session) : fond seul, rien d'animé. */
    data object Deciding : StartupPhase

    /** Introduction animée, jouée une seule fois. */
    data class Intro(val reason: SplashReason) : StartupPhase

    /**
     * Démarrage : introduction terminée, données utiles pas encore prêtes, fenêtre de préparation
     * ([SplashTimeline.PREPARATION_WINDOW_MS]) encore ouverte : logo fixe et indicateur discret, ni reflet ni son.
     */
    data object Preparing : StartupPhase

    /**
     * Démarrage : fenêtre écoulée sans aucune donnée exploitable (ni cache ni première réponse) et synchronisation
     * toujours en cours : écran de chargement sobre. L'application s'ouvre dès que les données utiles arrivent.
     */
    data object WaitingForData : StartupPhase

    /** Démarrage : aucune donnée exploitable et la synchronisation a échoué : Réessayer ; rien n'est supprimé. */
    data class DataUnavailable(val failure: SyncFailure) : StartupPhase

    /** Introduction terminée, rechargement toujours en cours : indicateur sobre, sans animation ni son. */
    data class Loading(val reason: SplashReason) : StartupPhase

    /** Échec : Réessayer ; la source et les données locales ne sont jamais supprimées. */
    data class Error(val reason: SplashReason) : StartupPhase

    /** Application visible. */
    data object Ready : StartupPhase
}

/** Disponibilité des données utiles à l'écran qui suivra l'introduction (voir [StartupCoordinator.expectData]). */
private sealed interface DataState {
    /** Rien à attendre (aucune source) ou données prêtes. */
    data object Ready : DataState

    /** Chargement en cours, aucune donnée exploitable pour l'instant. */
    data object Pending : DataState

    /** Synchronisation échouée sans donnée exploitable. */
    data class Failed(val failure: SyncFailure) : DataState
}

/**
 * Séquence de démarrage et de rechargement complet, indépendante de l'écran :
 * - l'introduction n'est affichée que si [SplashPolicy] l'autorise ;
 * - le son est créé, joué et libéré ici, au plus une fois par affichage, et toujours libéré dès que l'introduction
 *   se termine ou est interrompue (Home, recréation), sans attendre une recomposition ;
 * - toutes les transitions sont idempotentes : un double appel ne produit ni double navigation ni double son.
 *
 * Démarrage (fenêtre de préparation) : le chargement des données utiles commence dès la décision de démarrage, en
 * parallèle de l'introduction (voir `StartupPreparation`) ; ce coordinateur n'en retient que le résultat.
 * ```
 * Deciding → Intro (≈ 2 s)
 *   → Ready            données utiles prêtes (cache ou première réponse) : on n'attend jamais 4 s « pour rien »
 *   → Preparing        logo fixe + indicateur discret, jusqu'à PREPARATION_WINDOW_MS (4 s) depuis l'introduction
 *       → Ready            dès que les données utiles arrivent
 *       → DataUnavailable  la synchronisation échoue sans donnée exploitable
 *       → WaitingForData   4 s écoulées sans donnée exploitable : écran de chargement sobre
 *           → Ready / DataUnavailable   dès que le résultat est connu
 * DataUnavailable → Preparing  (Réessayer : ni introduction ni son rejoués, nouvelle fenêtre)
 * ```
 * Ne prolonge jamais l'introduction pour le son ou le chargement : après [SplashTimeline.TOTAL_MS], un rechargement
 * encore en cours passe à l'indicateur sobre ([StartupPhase.Loading]).
 */
class StartupCoordinator(
    private val clock: Clock,
    private val soundFactory: () -> StartupSound,
) {
    private val lock = Any()
    private val _phase = MutableStateFlow<StartupPhase>(StartupPhase.Deciding)
    val phase: StateFlow<StartupPhase> = _phase.asStateFlow()

    private var sound: StartupSound? = null
    private var soundPlayed = false
    private var introStartedAtMs: Long? = null
    private var interruptedBeforeIntro = false
    private var reloadOutcome: Boolean? = null
    private var epoch = 0
    private var data: DataState = DataState.Ready
    private var windowStartedAtMs: Long? = null

    /** Dernière issue du son, pour les diagnostics et les tests. */
    @Volatile
    var lastSoundOutcome: SoundOutcome? = null
        private set

    /** Création de l'activité : un nouveau lancement repart de zéro, une recréation (langue, rotation) garde la phase. */
    fun onActivityCreated(recreated: Boolean): Unit = synchronized(lock) {
        if (recreated) return@synchronized
        releaseSound()
        interruptedBeforeIntro = false
        reloadOutcome = null
        introStartedAtMs = null
        windowStartedAtMs = null
        data = DataState.Ready
        lastSoundOutcome = null
        epoch++
        _phase.value = StartupPhase.Deciding
    }

    /**
     * Décision de démarrage prise ; sans effet hors de [StartupPhase.Deciding] (aucune relance).
     * @return la raison de l'introduction affichée, `null` si l'application s'ouvre directement.
     */
    fun onStartupDecided(decision: StartDecision, soundEnabled: Boolean): SplashReason? = synchronized(lock) {
        if (_phase.value != StartupPhase.Deciding) return null
        val reason = SplashPolicy.reasonFor(SplashTrigger.COLD_START, decision)
        if (reason == null || interruptedBeforeIntro) {
            _phase.value = StartupPhase.Ready
            return null
        }
        beginIntro(reason, soundEnabled)
        reason
    }

    /** Échec d'initialisation locale : Réessayer, rien n'est supprimé. */
    fun onInitFailed(): Unit = synchronized(lock) {
        if (_phase.value == StartupPhase.Deciding) _phase.value = StartupPhase.Error(SplashReason.COLD_START)
    }

    fun retryInit(): Unit = synchronized(lock) {
        if (_phase.value == StartupPhase.Error(SplashReason.COLD_START)) _phase.value = StartupPhase.Deciding
    }

    /** Rechargement complet explicite ; refusé si une introduction ou un rechargement est déjà en cours. @return jeton du rechargement. */
    fun beginFullReload(soundEnabled: Boolean): Int? = synchronized(lock) {
        if (_phase.value != StartupPhase.Ready) return null
        val reason = SplashPolicy.reasonFor(SplashTrigger.FULL_RELOAD) ?: return null
        epoch++
        reloadOutcome = null
        beginIntro(reason, soundEnabled)
        epoch
    }

    /** Attend le son (au plus [timeoutMs]) ; vrai aussi quand il n'y a pas de son à attendre. */
    suspend fun awaitSoundReady(timeoutMs: Long): Boolean {
        val current = synchronized(lock) { sound } ?: return true
        return current.awaitReady(timeoutMs)
    }

    /**
     * Premier instant visible de l'introduction : joue le son, une seule fois, et arme la protection de saut.
     * @return `null` si ce n'est pas (ou plus) le bon moment, sinon l'issue du son.
     */
    fun startPlayback(): SoundOutcome? = synchronized(lock) {
        if (_phase.value !is StartupPhase.Intro || soundPlayed) return null
        soundPlayed = true
        introStartedAtMs = clock.elapsedMs()
        val outcome = sound?.play() ?: SoundOutcome.DISABLED
        lastSoundOutcome = outcome
        outcome
    }

    /** Retour ou OK pendant l'introduction : la passe, sauf pendant [SplashTimeline.SKIP_GUARD_MS]. Pendant la préparation : ouvre l'application avec ce qui est disponible. */
    fun requestSkip(): Boolean = synchronized(lock) {
        when (_phase.value) {
            is StartupPhase.Intro -> {
                val started = introStartedAtMs ?: return false
                if (clock.elapsedMs() - started < SplashTimeline.SKIP_GUARD_MS) return false
                finishIntroLocked()
            }
            StartupPhase.Preparing, StartupPhase.WaitingForData, is StartupPhase.DataUnavailable -> openAnywayLocked()
            else -> false
        }
    }

    /** Temps écoulé depuis le premier instant visible de l'introduction ; `null` tant qu'elle n'a pas démarré (reprise après recréation). */
    fun introElapsedMs(): Long? = synchronized(lock) { introStartedAtMs?.let { clock.elapsedMs() - it } }

    /** Fin naturelle de l'introduction. Idempotent : un seul passage vers l'étape suivante. */
    fun finishIntro(): Boolean = synchronized(lock) { finishIntroLocked() }

    // ---------------------------------------------------------------- Données utiles au démarrage

    /**
     * Le chargement des données utiles à l'écran suivant est lancé : l'introduction ne mènera à l'application que
     * lorsque [onDataReady] aura été appelé (ou après la fenêtre de préparation, voir [onPreparationWindowElapsed]).
     * À appeler avant [onStartupDecided] ; sans appel, il n'y a rien à attendre (première ouverture sans source).
     * @return le jeton à fournir aux résultats : un résultat d'un lancement précédent est ignoré.
     */
    fun expectData(): Int = synchronized(lock) {
        data = DataState.Pending
        epoch
    }

    /** Vrai tant que le suivi du chargement du [token] sert encore à quelque chose (sinon il s'arrête, sans sondage inutile). */
    fun wantsData(token: Int): Boolean = synchronized(lock) {
        token == epoch && data == DataState.Pending && when (_phase.value) {
            StartupPhase.Deciding, is StartupPhase.Intro, StartupPhase.Preparing, StartupPhase.WaitingForData -> true
            else -> false
        }
    }

    /** Données utiles prêtes (cache ou premières données reçues) : l'application s'ouvre si l'introduction est terminée. */
    fun onDataReady(token: Int): Unit = synchronized(lock) {
        if (token != epoch || data != DataState.Pending) return@synchronized
        data = DataState.Ready
        if (_phase.value == StartupPhase.Preparing || _phase.value == StartupPhase.WaitingForData) {
            _phase.value = StartupPhase.Ready
        }
    }

    /** La synchronisation a échoué sans qu'aucune donnée exploitable n'existe : Réessayer (immédiat si l'introduction est finie). */
    fun onDataFailed(token: Int, failure: SyncFailure): Unit = synchronized(lock) {
        if (token != epoch || data != DataState.Pending) return@synchronized
        data = DataState.Failed(failure)
        if (_phase.value == StartupPhase.Preparing || _phase.value == StartupPhase.WaitingForData) {
            _phase.value = StartupPhase.DataUnavailable(failure)
        }
    }

    /**
     * Temps accordé à la préparation des visuels de l'Accueil (ticket #10), sans jamais prolonger la fenêtre de 4 s :
     * [max] avant le début de l'introduction (elle dure de toute façon), sinon le reste de la fenêtre borné à [max],
     * 0 une fois la fenêtre écoulée.
     */
    fun visualsBudgetMs(max: Long): Long = synchronized(lock) {
        val started = windowStartedAtMs ?: return@synchronized max
        (SplashTimeline.PREPARATION_WINDOW_MS - (clock.elapsedMs() - started)).coerceIn(0L, max)
    }

    /** Millisecondes restant de la fenêtre de préparation (0 une fois écoulée ou avant le début de l'introduction). */
    fun preparationRemainingMs(): Long = synchronized(lock) {
        val started = windowStartedAtMs ?: return@synchronized 0L
        (SplashTimeline.PREPARATION_WINDOW_MS - (clock.elapsedMs() - started)).coerceIn(0L, SplashTimeline.PREPARATION_WINDOW_MS)
    }

    /**
     * La fenêtre de préparation est écoulée : sans donnée exploitable, l'écran de chargement sobre prend le relais.
     * Sans effet avant l'échéance ou hors de [StartupPhase.Preparing] (idempotent). Si des données sont prêtes, la phase
     * est déjà [StartupPhase.Ready] : on n'arrive jamais ici « pour rien ».
     */
    fun onPreparationWindowElapsed(): Unit = synchronized(lock) {
        if (_phase.value == StartupPhase.Preparing && windowElapsedLocked()) _phase.value = StartupPhase.WaitingForData
    }

    /** Réessayer après un échec de chargement initial : logo fixe et indicateur, ni introduction ni son, nouvelle fenêtre. @return jeton. */
    fun retryData(): Int? = synchronized(lock) {
        if (_phase.value !is StartupPhase.DataUnavailable) return@synchronized null
        epoch++
        data = DataState.Pending
        windowStartedAtMs = clock.elapsedMs()
        _phase.value = StartupPhase.Preparing
        epoch
    }

    /** Ouvre l'application avec les données disponibles ; la synchronisation, elle, continue en arrière-plan. */
    fun openAnyway(): Boolean = synchronized(lock) { openAnywayLocked() }

    /**
     * Activité arrêtée (bouton Home, autre application, recréation) : le son est libéré tout de suite et l'introduction
     * n'est jamais rejouée au retour.
     */
    fun interrupt(): Unit = synchronized(lock) {
        releaseSound()
        when (_phase.value) {
            StartupPhase.Deciding -> interruptedBeforeIntro = true
            is StartupPhase.Intro -> finishIntroLocked()
            else -> Unit
        }
    }

    /** Résultat du rechargement du [token] courant ; les résultats périmés sont ignorés. */
    fun onReloadFinished(token: Int, success: Boolean): Unit = synchronized(lock) {
        if (token != epoch) return@synchronized
        when (val current = _phase.value) {
            is StartupPhase.Intro -> if (current.reason == SplashReason.FULL_RELOAD) reloadOutcome = success
            is StartupPhase.Loading -> _phase.value =
                if (success) StartupPhase.Ready else StartupPhase.Error(SplashReason.FULL_RELOAD)
            else -> Unit
        }
    }

    /** Réessayer après un échec de rechargement : indicateur sobre, ni introduction ni son. */
    fun retryReload(): Int? = synchronized(lock) {
        if (_phase.value != StartupPhase.Error(SplashReason.FULL_RELOAD)) return null
        epoch++
        reloadOutcome = null
        _phase.value = StartupPhase.Loading(SplashReason.FULL_RELOAD)
        epoch
    }

    /** Masque l'indicateur ou l'erreur et reprend avec les données locales ; un rechargement en cours continue. */
    fun dismiss(): Unit = synchronized(lock) {
        val current = _phase.value
        val reload = current is StartupPhase.Loading ||
            (current is StartupPhase.Error && current.reason == SplashReason.FULL_RELOAD)
        if (reload) _phase.value = StartupPhase.Ready
    }

    private fun beginIntro(reason: SplashReason, soundEnabled: Boolean) {
        releaseSound()
        soundPlayed = false
        introStartedAtMs = null
        windowStartedAtMs = clock.elapsedMs()
        lastSoundOutcome = null
        sound = if (soundEnabled) soundFactory().also { it.prepare() } else null
        _phase.value = StartupPhase.Intro(reason)
    }

    private fun finishIntroLocked(): Boolean {
        val current = _phase.value as? StartupPhase.Intro ?: return false
        releaseSound()
        _phase.value = when (current.reason) {
            SplashReason.COLD_START -> phaseAfterIntroLocked()
            SplashReason.FULL_RELOAD -> when (reloadOutcome) {
                true -> StartupPhase.Ready
                false -> StartupPhase.Error(SplashReason.FULL_RELOAD)
                null -> StartupPhase.Loading(SplashReason.FULL_RELOAD)
            }
        }
        return true
    }

    /** Étape qui suit l'introduction de démarrage : l'application si les données sont prêtes, sinon la préparation. */
    private fun phaseAfterIntroLocked(): StartupPhase = when (val current = data) {
        DataState.Ready -> StartupPhase.Ready
        is DataState.Failed -> StartupPhase.DataUnavailable(current.failure)
        DataState.Pending ->
            if (windowElapsedLocked()) StartupPhase.WaitingForData else StartupPhase.Preparing
    }

    private fun windowElapsedLocked(): Boolean {
        val started = windowStartedAtMs ?: return false
        return clock.elapsedMs() - started >= SplashTimeline.PREPARATION_WINDOW_MS
    }

    private fun openAnywayLocked(): Boolean {
        when (_phase.value) {
            StartupPhase.Preparing, StartupPhase.WaitingForData, is StartupPhase.DataUnavailable -> Unit
            else -> return false
        }
        // Plus rien à attendre : un résultat tardif du chargement ne rouvre rien ; la synchronisation, elle, continue.
        data = DataState.Ready
        _phase.value = StartupPhase.Ready
        return true
    }

    private fun releaseSound() {
        sound?.release()
        sound = null
    }
}

/**
 * Rechargement complet explicite : une actualisation forcée de tous les catalogues (métadonnées seulement), précédée de
 * l'introduction jouée une seule fois. Un échec réseau n'efface ni la source ni le cache : il mène à Réessayer.
 */
class FullReload(
    private val scope: CoroutineScope,
    private val sync: CatalogSync,
    private val coordinator: StartupCoordinator,
) {
    /** @return faux si une introduction ou un rechargement est déjà en cours (aucun double déclenchement). */
    fun start(soundEnabled: Boolean): Boolean {
        val token = coordinator.beginFullReload(soundEnabled) ?: return false
        run(token)
        return true
    }

    fun retry(): Boolean {
        val token = coordinator.retryReload() ?: return false
        run(token)
        return true
    }

    private fun run(token: Int) {
        scope.launch {
            sync.request(RefreshReason.FULL_RELOAD)
            val result = sync.state.first { !it.inProgress }
            coordinator.onReloadFinished(token, success = result.failure == null)
        }
    }
}
