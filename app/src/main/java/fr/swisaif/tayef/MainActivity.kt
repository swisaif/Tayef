package fr.swisaif.tayef

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.AppLanguage
import fr.swisaif.tayef.data.NavigationSound
import fr.swisaif.tayef.data.watchnext.ResumeIntents
import fr.swisaif.tayef.data.watchnext.TvProviderWatchNextGateway
import fr.swisaif.tayef.data.watchnext.WRITE_EPG_DATA_PERMISSION
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.domain.session.FreshReason
import fr.swisaif.tayef.domain.session.StartDecision
import fr.swisaif.tayef.ui.common.LocalNavigationSound
import fr.swisaif.tayef.ui.common.LocalReducedMotion
import fr.swisaif.tayef.ui.navigation.AppNavHost
import fr.swisaif.tayef.ui.navigation.HomeRoute
import fr.swisaif.tayef.ui.navigation.LoginRoute
import fr.swisaif.tayef.ui.splash.StartupHost
import fr.swisaif.tayef.ui.splash.isReducedMotion
import fr.swisaif.tayef.ui.theme.TayefTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Activité unique. Elle ne porte aucune logique de session : elle relaie le cycle de vie à `SessionStateManager`
 * (D16, D19) et déclenche l'actualisation des catalogues (D17).
 *
 * - création : décision de démarrage (premier lancement, sortie confirmée, absence de 2 h ou plus, restauration) ;
 *   l'introduction animée (`StartupCoordinator`) n'est jouée que pour un nouveau démarrage sans état restaurable ;
 *   le chargement des données utiles (section de l'écran à afficher d'abord) part aussitôt, en parallèle de
 *   l'introduction (`StartupPreparation`, fenêtre de 4 s au plus) ;
 * - `onStart` : absence longue ⇒ retour à l'Accueil et actualisation forcée, sans introduction ; sinon actualisation
 *   avec anti-rebond ;
 * - `onStop` : son d'introduction libéré aussitôt, instantané écrit (heure murale) pour survivre à la mort du processus ;
 * - la touche Home n'est jamais interceptée : l'application passe simplement en arrière-plan.
 */
class MainActivity : ComponentActivity() {

    private lateinit var container: AppContainer
    private var resetToken by mutableIntStateOf(0)

    /** Ticket #86 : retour à l'Accueil demandé à la fin d'une session déverrouillée (voir [onStop]). */
    private var parentalReturnHome = false

    /** Résultat de la demande de permission Watch Next : accordée, la publication part aussitôt (jamais de lecture touchée). */
    private val watchNextPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) container.watchNext.request()
    }

    /**
     * Si la permission d'écriture Watch Next n'est pas accordée à l'installation, elle est demandée **une seule fois**
     * (Android TV sous Android 8.0 ou plus seulement) ; refusée ou non demandable, la publication reste inactive et Tayef
     * fonctionne à l'identique. Le choix n'est jamais redemandé.
     */
    private fun askWatchNextPermissionOnce() {
        if (!TvProviderWatchNextGateway.isSupportedDevice(this) || TvProviderWatchNextGateway.isPermissionGranted(this)) return
        val flags = getSharedPreferences(FLAGS, MODE_PRIVATE)
        if (flags.getBoolean(KEY_WATCH_NEXT_ASKED, false)) return
        flags.edit().putBoolean(KEY_WATCH_NEXT_ASKED, true).apply()
        runCatching { watchNextPermission.launch(WRITE_EPG_DATA_PERMISSION) }
    }

    /** Langue de l'interface choisie dans l'en-tête (ticket #3), appliquée avant le premier dessin. */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container = (application as TayefApp).container
        val recreated = savedInstanceState != null
        container.startup.onActivityCreated(recreated)
        // Lien de reprise de l'accueil système (démarrage à froid) : seul le jeton opaque est retenu, jamais une URL. Une
        // activité recréée (langue, rotation) ne rejoue pas l'intention d'origine.
        if (!recreated) ResumeIntents.tokenOf(intent)?.let { container.resumeInbox.offer(it) }
        // Ticket #54 : tant que Tayef est visible, vérification régulière de l'âge du catalogue (téléchargé si > 2 h).
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { container.periodicRefresh.run() } }
        // Ticket #172 : compte Tayef synchronisé à l'ouverture puis toutes les 10 min tant que Tayef est visible (jamais
        // pendant une lecture ; sans serveur configuré, rien).
        if (container.tayefAccount.configured) lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    container.tayefAccount.requestSync()
                    delay(TAYEF_SYNC_INTERVAL_MS)
                }
            }
        }

        setContent {
            TayefTheme {
                var start by remember { mutableStateOf<Any?>(null) }
                var initAttempt by remember { mutableIntStateOf(0) }
                // Initialisation locale lancée dès l'ouverture, en parallèle de l'introduction : rien de réseau ici.
                LaunchedEffect(initAttempt) {
                    try {
                        val saved = container.session.loadCredentials()
                        if (saved != null) {
                            container.repository.restore(saved)
                            container.tayefAccount.requestSync()
                        }
                        container.lastSectionName = container.settings.lastSection.first()
                        val decision = container.sessionState.startup(saved?.sourceId, recreated)
                        // Processus détruit puis rouvert après 2 h ou plus : le système restaure la pile de navigation et
                        // l'état des écrans (savedInstanceState) ; on revient à l'Accueil au lieu de rouvrir cet ancien contexte.
                        if (recreated && decision is StartDecision.Fresh) resetToken++
                        // Reprise demandée par l'accueil système : ni introduction ni attente des catalogues, le contenu se
                        // lance directement ; l'actualisation (forcée si l'absence a été longue) continue en arrière-plan.
                        val direct = saved != null && container.resumeInbox.hasPending()
                        val displayed = if (direct && decision is StartDecision.Fresh) StartDecision.Continue else decision
                        if (saved != null) {
                            // Chargement lancé tout de suite (aucun délai avant les requêtes), la section de l'écran qui va
                            // s'afficher d'abord ; seul un démarrage qui affiche l'introduction attend ses données (fenêtre
                            // de 4 s au plus). Restauration et retour d'arrière-plan : ouverture directe, aucun splash.
                            container.preparation.start(displayed, container.lastSectionName, refreshReasonFor(decision))
                        }
                        start = if (saved != null) HomeRoute else LoginRoute
                        container.startup.onStartupDecided(displayed, startupSoundEnabled())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Initialisation locale impossible : ${e.javaClass.simpleName}")
                        container.startup.onInitFailed()
                    }
                }
                StartupHost(
                    coordinator = container.startup,
                    syncState = container.sync.state,
                    loadedItems = container.repository.loadedItems,
                    onRetryInit = {
                        container.startup.retryInit()
                        initAttempt++
                    },
                    onRetryData = { container.preparation.retry() },
                    onRetryReload = { container.fullReload.retry() },
                ) {
                    // Bip de navigation (ticket #33), un seul point d'émission : une flèche que l'écran n'a pas gérée déplace le
                    // focus ici (comme le ferait le système) et le bip ne sonne que si le focus a réellement bougé.
                    val focusManager = LocalFocusManager.current
                    val reducedMotion = remember { isReducedMotion(this@MainActivity) }
                    CompositionLocalProvider(
                        LocalNavigationSound provides { container.navigationSound.onFocusMove(moved = true) },
                        LocalReducedMotion provides reducedMotion,
                    ) {
                        Box(
                            Modifier.fillMaxSize().onKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                                val direction = when (event.key) {
                                    Key.DirectionUp -> FocusDirection.Up
                                    Key.DirectionDown -> FocusDirection.Down
                                    Key.DirectionLeft -> FocusDirection.Left
                                    Key.DirectionRight -> FocusDirection.Right
                                    else -> return@onKeyEvent false
                                }
                                val moved = focusManager.moveFocus(direction)
                                val sound = when (direction) {
                                    FocusDirection.Up -> NavigationSound.Direction.UP
                                    FocusDirection.Down -> NavigationSound.Direction.DOWN
                                    FocusDirection.Left -> NavigationSound.Direction.LEFT
                                    else -> NavigationSound.Direction.RIGHT
                                }
                                container.navigationSound.onFocusMove(moved, sound)
                                moved
                            },
                        ) {
                            start?.let { AppNavHost(container, it, resetToken, onQuit = ::quit) }
                        }
                    }
                }
            }
        }
    }

    /** Application déjà ouverte : un lien de reprise de l'accueil système arrive ici (`singleTask`), jamais un second exemplaire. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ResumeIntents.tokenOf(intent)?.let { container.resumeInbox.offer(it) }
    }

    override fun onStart() {
        super.onStart()
        if (container.repository.sourceId == null) return
        if (parentalReturnHome) {
            parentalReturnHome = false
            resetToken++
        }
        // Accueil système : réconciliation au retour au premier plan (retraits depuis le lanceur, contenus supprimés…).
        askWatchNextPermissionOnce()
        container.watchNext.request()
        when (val decision = container.sessionState.foreground()) {
            is StartDecision.Fresh -> {
                // Un lien de reprise en attente prime : le contenu demandé se lance, sans retour forcé à l'Accueil.
                if (!container.resumeInbox.hasPending()) resetToken++
                container.sync.request(refreshReasonFor(decision))
            }
            else -> container.sync.request(RefreshReason.FOREGROUND)
        }
    }

    override fun onStop() {
        super.onStop()
        // Home, autre application ou recréation : son libéré tout de suite, introduction jamais rejouée au retour.
        container.startup.interrupt()
        container.sessionState.onStop()
        // Ticket #86 : fin de session du contrôle parental ; au retour, les catégories verrouillées redemandent le code et un
        // contenu verrouillé resté ouvert (lecteur, fiche) est fermé par un retour à l'Accueil.
        if (container.endParentalSession()) parentalReturnHome = true
        // Passage en arrière-plan : la carte de l'accueil système reflète la dernière progression écrite.
        container.watchNext.request()
    }

    /** « Quitter » confirmé : instantané marqué « sortie confirmée », puis fin de la tâche (jamais `System.exit`). */
    private fun quit() {
        lifecycleScope.launch {
            container.sessionState.confirmExit()
            finishAndRemoveTask()
        }
    }

    /** Réglage « Son au démarrage » ; illisible : silence plutôt qu'un son inattendu. */
    private suspend fun startupSoundEnabled(): Boolean = try {
        container.settings.startupSoundEnabled.first()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private fun refreshReasonFor(decision: StartDecision): RefreshReason = when {
        decision is StartDecision.Fresh && decision.reason == FreshReason.LONG_ABSENCE -> RefreshReason.LONG_ABSENCE
        decision.forceRefresh -> RefreshReason.COLD_START
        else -> RefreshReason.FOREGROUND
    }

    private companion object {
        const val TAG = "MainActivity"
        const val FLAGS = "tayef_flags"
        const val KEY_WATCH_NEXT_ASKED = "watch_next_permission_asked"
        const val TAYEF_SYNC_INTERVAL_MS = 10 * 60 * 1000L
    }
}
