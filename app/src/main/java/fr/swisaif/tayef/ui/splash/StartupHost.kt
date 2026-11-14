package fr.swisaif.tayef.ui.splash

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.splash.SplashReason
import fr.swisaif.tayef.domain.splash.SplashTimeline
import fr.swisaif.tayef.domain.splash.StartupCoordinator
import fr.swisaif.tayef.domain.splash.StartupPhase
import fr.swisaif.tayef.ui.common.Spinner
import fr.swisaif.tayef.ui.common.TvDialog
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.marqueeButtonColors
import kotlinx.coroutines.delay

private enum class HostScreen { BLANK, INTRO, INIT_ERROR, APP }

/** Un fond seul pendant l'initialisation locale ; l'indicateur n'apparaît que si elle traîne. */
private const val DECIDING_SPINNER_DELAY_MS = 800L

/**
 * Hôte de démarrage :
 * - initialisation locale : fond bleu nuit seul (identique au splash système, sans second écran) ;
 * - nouveau démarrage : introduction plein cadre, puis fondu doux vers l'application ;
 * - restauration, retour d'arrière-plan, actualisation automatique : l'application s'ouvre directement ;
 * - rechargement complet : fenêtre modale au-dessus de l'application (son contexte, son focus et sa navigation ne sont
 *   pas touchés) : introduction, puis indicateur sobre, puis erreur avec Réessayer.
 */
@Composable
fun StartupHost(
    coordinator: StartupCoordinator,
    onRetryInit: () -> Unit,
    onRetryReload: () -> Unit,
    appContent: @Composable () -> Unit,
) {
    val phase by coordinator.phase.collectAsStateWithLifecycle()
    val screen = when (val current = phase) {
        StartupPhase.Deciding -> HostScreen.BLANK
        is StartupPhase.Intro -> if (current.reason == SplashReason.COLD_START) HostScreen.INTRO else HostScreen.APP
        is StartupPhase.Error -> if (current.reason == SplashReason.COLD_START) HostScreen.INIT_ERROR else HostScreen.APP
        is StartupPhase.Loading, StartupPhase.Ready -> HostScreen.APP
    }

    Box(Modifier.fillMaxSize().background(AppColors.Night)) {
        // Fondu doux seulement de l'introduction vers l'application : ni au début de l'introduction (le reflet reste
        // calé sur le son), ni à l'ouverture directe après une restauration.
        AnimatedContent(
            targetState = screen,
            transitionSpec = {
                if (initialState == HostScreen.INTRO && targetState == HostScreen.APP) {
                    fadeIn(tween(SplashTimeline.HANDOFF_MS)) togetherWith fadeOut(tween(SplashTimeline.HANDOFF_MS))
                } else {
                    EnterTransition.None togetherWith ExitTransition.None
                }
            },
            label = "startup",
        ) { current ->
            when (current) {
                HostScreen.BLANK -> DelayedSpinner()
                HostScreen.INTRO -> {
                    BackHandler { coordinator.requestSkip() }
                    SplashIntro(coordinator)
                }
                HostScreen.INIT_ERROR -> InitError(onRetryInit)
                HostScreen.APP -> appContent()
            }
        }
        ReloadOverlay(phase, coordinator, onRetryReload)
    }
}

@Composable
private fun ReloadOverlay(phase: StartupPhase, coordinator: StartupCoordinator, onRetry: () -> Unit) {
    when (phase) {
        is StartupPhase.Intro -> if (phase.reason == SplashReason.FULL_RELOAD) {
            Dialog(
                onDismissRequest = { coordinator.requestSkip() },
                properties = DialogProperties(
                    dismissOnBackPress = true,
                    dismissOnClickOutside = false,
                    usePlatformDefaultWidth = false,
                ),
            ) {
                SplashIntro(coordinator)
            }
        }
        is StartupPhase.Loading -> if (phase.reason == SplashReason.FULL_RELOAD) {
            TvDialog(onDismissRequest = coordinator::dismiss) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner()
                    Text(
                        stringResource(R.string.splash_reload_in_progress),
                        style = MaterialTheme.typography.titleMedium,
                        color = AppColors.Text,
                    )
                }
            }
        }
        is StartupPhase.Error -> if (phase.reason == SplashReason.FULL_RELOAD) {
            val retryFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                runCatching { retryFocus.requestFocus() }
            }
            TvDialog(onDismissRequest = coordinator::dismiss) {
                Text(stringResource(R.string.splash_error_title), style = MaterialTheme.typography.headlineSmall, color = AppColors.Text)
                Text(stringResource(R.string.splash_error_body), style = MaterialTheme.typography.bodyLarge, color = AppColors.TextMuted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Button(onClick = onRetry, colors = marqueeButtonColors(), modifier = Modifier.focusRequester(retryFocus)) {
                        Text(stringResource(R.string.retry))
                    }
                    Button(onClick = coordinator::dismiss, colors = marqueeButtonColors()) {
                        Text(stringResource(R.string.splash_continue_local))
                    }
                }
            }
        }
        StartupPhase.Deciding, StartupPhase.Ready -> Unit
    }
}

@Composable
private fun DelayedSpinner() {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(DECIDING_SPINNER_DELAY_MS)
        visible = true
    }
    if (visible) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
    }
}

/** Initialisation locale impossible : Réessayer, aucune donnée ni source n'est supprimée. */
@Composable
private fun InitError(onRetry: () -> Unit) {
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { retryFocus.requestFocus() }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.splash_error_title),
                style = MaterialTheme.typography.headlineSmall,
                color = AppColors.Text,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.splash_error_body),
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextMuted,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onRetry, colors = marqueeButtonColors(), modifier = Modifier.focusRequester(retryFocus)) {
                Text(stringResource(R.string.retry))
            }
        }
    }
}
