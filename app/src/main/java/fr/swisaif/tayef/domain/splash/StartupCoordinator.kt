package fr.swisaif.tayef.domain.splash

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.refresh.CatalogSync
import fr.swisaif.tayef.domain.refresh.RefreshReason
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

    /** Introduction terminée, rechargement toujours en cours : indicateur sobre, sans animation ni son. */
    data class Loading(val reason: SplashReason) : StartupPhase

    /** Échec : Réessayer ; la source et les données locales ne sont jamais supprimées. */
    data class Error(val reason: SplashReason) : StartupPhase

    /** Application visible. */
    data object Ready : StartupPhase
}

/**
 * Séquence de démarrage et de rechargement complet, indépendante de l'écran :
 * - l'introduction n'est affichée que si [SplashPolicy] l'autorise ;
 * - le son est créé, joué et libéré ici, au plus une fois par affichage, et toujours libéré dès que l'introduction
 *   se termine ou est interrompue (Home, recréation), sans attendre une recomposition ;
 * - toutes les transitions sont idempotentes : un double appel ne produit ni double navigation ni double son.
 *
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

    /** Retour ou OK pendant l'introduction : la passe, sauf pendant [SplashTimeline.SKIP_GUARD_MS]. */
    fun requestSkip(): Boolean = synchronized(lock) {
        val started = introStartedAtMs ?: return false
        if (clock.elapsedMs() - started < SplashTimeline.SKIP_GUARD_MS) return false
        finishIntroLocked()
    }

    /** Fin naturelle de l'introduction. Idempotent : un seul passage vers l'étape suivante. */
    fun finishIntro(): Boolean = synchronized(lock) { finishIntroLocked() }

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
        lastSoundOutcome = null
        sound = if (soundEnabled) soundFactory().also { it.prepare() } else null
        _phase.value = StartupPhase.Intro(reason)
    }

    private fun finishIntroLocked(): Boolean {
        val current = _phase.value as? StartupPhase.Intro ?: return false
        releaseSound()
        _phase.value = when (current.reason) {
            SplashReason.COLD_START -> StartupPhase.Ready
            SplashReason.FULL_RELOAD -> when (reloadOutcome) {
                true -> StartupPhase.Ready
                false -> StartupPhase.Error(SplashReason.FULL_RELOAD)
                null -> StartupPhase.Loading(SplashReason.FULL_RELOAD)
            }
        }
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
