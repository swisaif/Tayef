package fr.swisaif.tayef

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.domain.refresh.RefreshReason
import fr.swisaif.tayef.domain.session.FreshReason
import fr.swisaif.tayef.domain.session.StartDecision
import fr.swisaif.tayef.ui.navigation.AppNavHost
import fr.swisaif.tayef.ui.navigation.HomeRoute
import fr.swisaif.tayef.ui.navigation.LoginRoute
import fr.swisaif.tayef.ui.splash.StartupHost
import fr.swisaif.tayef.ui.theme.TayefTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Activité unique. Elle ne porte aucune logique de session : elle relaie le cycle de vie à `SessionStateManager`
 * (D16, D19) et déclenche l'actualisation des catalogues (D17).
 *
 * - création : décision de démarrage (premier lancement, sortie confirmée, absence de 2 h ou plus, restauration) ;
 *   l'introduction animée (`StartupCoordinator`) n'est jouée que pour un nouveau démarrage sans état restaurable ;
 * - `onStart` : absence longue ⇒ retour à l'Accueil et actualisation forcée, sans introduction ; sinon actualisation
 *   avec anti-rebond ;
 * - `onStop` : son d'introduction libéré aussitôt, instantané écrit (heure murale) pour survivre à la mort du processus ;
 * - la touche Home n'est jamais interceptée : l'application passe simplement en arrière-plan.
 */
class MainActivity : ComponentActivity() {

    private lateinit var container: AppContainer
    private var resetToken by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container = (application as TayefApp).container
        val recreated = savedInstanceState != null
        container.startup.onActivityCreated(recreated)

        setContent {
            TayefTheme {
                var start by remember { mutableStateOf<Any?>(null) }
                var initAttempt by remember { mutableIntStateOf(0) }
                // Initialisation locale lancée dès l'ouverture, en parallèle de l'introduction : rien de réseau ici.
                LaunchedEffect(initAttempt) {
                    try {
                        val saved = container.session.loadCredentials()
                        if (saved != null) container.repository.restore(saved)
                        container.lastSectionName = container.settings.lastSection.first()
                        val decision = container.sessionState.startup(saved?.sourceId, recreated)
                        // Processus détruit puis rouvert après 2 h ou plus : le système restaure la pile de navigation et
                        // l'état des écrans (savedInstanceState) ; on revient à l'Accueil au lieu de rouvrir cet ancien contexte.
                        if (recreated && decision is StartDecision.Fresh) resetToken++
                        if (saved != null) container.sync.request(refreshReasonFor(decision))
                        start = if (saved != null) HomeRoute else LoginRoute
                        container.startup.onStartupDecided(decision, startupSoundEnabled())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Initialisation locale impossible : ${e.javaClass.simpleName}")
                        container.startup.onInitFailed()
                    }
                }
                StartupHost(
                    coordinator = container.startup,
                    onRetryInit = {
                        container.startup.retryInit()
                        initAttempt++
                    },
                    onRetryReload = { container.fullReload.retry() },
                ) {
                    start?.let { AppNavHost(container, it, resetToken, onQuit = ::quit) }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (container.repository.sourceId == null) return
        when (val decision = container.sessionState.foreground()) {
            is StartDecision.Fresh -> {
                resetToken++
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
    }
}
