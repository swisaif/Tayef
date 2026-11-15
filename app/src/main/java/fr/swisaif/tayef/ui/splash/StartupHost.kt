package fr.swisaif.tayef.ui.splash

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.text.NumberFormat
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.refresh.SyncState
import kotlinx.coroutines.flow.StateFlow
import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.domain.splash.SplashReason
import fr.swisaif.tayef.domain.splash.SplashTimeline
import fr.swisaif.tayef.domain.splash.StartupCoordinator
import fr.swisaif.tayef.domain.splash.StartupPhase
import fr.swisaif.tayef.ui.common.Spinner
import fr.swisaif.tayef.ui.common.TvDialog
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.marqueeButtonColors
import kotlinx.coroutines.delay

private enum class HostScreen { BLANK, SPLASH, STATUS, INIT_ERROR, APP }

/** Un fond seul pendant l'initialisation locale ; l'indicateur n'apparaît que si elle traîne. */
private const val DECIDING_SPINNER_DELAY_MS = 800L

/**
 * Hôte de démarrage :
 * - initialisation locale : fond bleu nuit seul (identique au splash système, sans second écran) ;
 * - nouveau démarrage : introduction plein cadre (≈ 2 s), puis fondu doux vers l'application dès que les données utiles
 *   sont prêtes ; sinon le logo reste fixe avec un indicateur discret, au plus [SplashTimeline.PREPARATION_WINDOW_MS]
 *   depuis le début de l'introduction ; au-delà, écran de chargement sobre (Ouvrir quand même), ou erreur avec Réessayer
 *   si la synchronisation a échoué sans aucune donnée exploitable ;
 * - restauration, retour d'arrière-plan, actualisation automatique : l'application s'ouvre directement ;
 * - rechargement complet : fenêtre modale au-dessus de l'application (son contexte, son focus et sa navigation ne sont
 *   pas touchés) : introduction, puis indicateur sobre, puis erreur avec Réessayer.
 */
@Composable
fun StartupHost(
    coordinator: StartupCoordinator,
    syncState: StateFlow<SyncState>,
    loadedItems: StateFlow<Int>,
    onRetryInit: () -> Unit,
    onRetryData: () -> Unit,
    onRetryReload: () -> Unit,
    appContent: @Composable () -> Unit,
) {
    val phase by coordinator.phase.collectAsStateWithLifecycle()
    val screen = when (val current = phase) {
        StartupPhase.Deciding -> HostScreen.BLANK
        is StartupPhase.Intro -> if (current.reason == SplashReason.COLD_START) HostScreen.SPLASH else HostScreen.APP
        StartupPhase.Preparing -> HostScreen.SPLASH
        StartupPhase.WaitingForData, is StartupPhase.DataUnavailable -> HostScreen.STATUS
        is StartupPhase.Error -> if (current.reason == SplashReason.COLD_START) HostScreen.INIT_ERROR else HostScreen.APP
        is StartupPhase.Loading, StartupPhase.Ready -> HostScreen.APP
    }

    // Fin de la fenêtre de préparation : une simple attente suspendue (jamais un blocage, jamais un délai avant les
    // requêtes : elles sont déjà parties), qui ne fait que rendre la main à l'écran de chargement sobre.
    LaunchedEffect(phase) {
        while (coordinator.phase.value == StartupPhase.Preparing) {
            delay(coordinator.preparationRemainingMs().coerceAtLeast(1L))
            coordinator.onPreparationWindowElapsed()
        }
    }

    Box(Modifier.fillMaxSize().background(AppColors.Night)) {
        // Fondu doux entre les écrans de démarrage (introduction, chargement sobre) et vers l'application : jamais au début
        // de l'introduction (le reflet reste calé sur le son), ni à l'ouverture directe après une restauration.
        AnimatedContent(
            targetState = screen,
            transitionSpec = {
                val fromStartup = initialState == HostScreen.SPLASH || initialState == HostScreen.STATUS
                if (fromStartup) {
                    fadeIn(tween(SplashTimeline.HANDOFF_MS)) togetherWith fadeOut(tween(SplashTimeline.HANDOFF_MS))
                } else {
                    EnterTransition.None togetherWith ExitTransition.None
                }
            },
            label = "startup",
        ) { current ->
            when (current) {
                HostScreen.BLANK -> DelayedSpinner()
                HostScreen.SPLASH -> {
                    BackHandler { coordinator.requestSkip() }
                    SplashIntro(coordinator, showProgress = phase == StartupPhase.Preparing)
                }
                HostScreen.STATUS -> {
                    BackHandler { coordinator.openAnyway() }
                    StartupStatus(phase, onRetry = onRetryData, onOpen = { coordinator.openAnyway() })
                }
                HostScreen.INIT_ERROR -> InitError(onRetryInit)
                HostScreen.APP -> appContent()
            }
        }
        ReloadOverlay(phase, coordinator, syncState, loadedItems, onRetryReload)
    }
}

/**
 * Écran de chargement sobre du démarrage, quand aucune donnée n'est exploitable :
 * - chargement encore en cours : logo fixe, message et indicateur ; « Ouvrir quand même » (focus initial) ne bloque
 *   jamais l'utilisateur, la synchronisation continue en arrière-plan ;
 * - échec (réseau absent, source injoignable ou refusée) : message distinct, « Réessayer » (focus initial) et « Ouvrir
 *   quand même ». La source et le cache ne sont jamais supprimés.
 */
@Composable
private fun StartupStatus(phase: StartupPhase, onRetry: () -> Unit, onOpen: () -> Unit) {
    val failure = (phase as? StartupPhase.DataUnavailable)?.failure
    val isError = phase is StartupPhase.DataUnavailable
    val primaryFocus = remember(isError) { FocusRequester() }
    LaunchedEffect(isError) {
        withFrameNanos { }
        runCatching { primaryFocus.requestFocus() }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 560.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Image(painterResource(R.drawable.ic_tayef_logo), contentDescription = null, modifier = Modifier.size(96.dp))
            Text(
                stringResource(if (isError) R.string.splash_error_title else R.string.startup_waiting_title),
                style = MaterialTheme.typography.headlineSmall,
                color = AppColors.Text,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(
                    when {
                        !isError -> R.string.startup_waiting_body
                        failure == SyncFailure.AUTH -> R.string.startup_error_auth
                        else -> R.string.startup_error_network
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextMuted,
                textAlign = TextAlign.Center,
            )
            if (isError) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Button(onClick = onRetry, colors = marqueeButtonColors(), modifier = Modifier.focusRequester(primaryFocus)) {
                        Text(stringResource(R.string.retry))
                    }
                    Button(onClick = onOpen, colors = marqueeButtonColors()) {
                        Text(stringResource(R.string.startup_open_anyway))
                    }
                }
            } else {
                Spinner(diameter = 28.dp, color = AppColors.TextMuted)
                Button(onClick = onOpen, colors = marqueeButtonColors(), modifier = Modifier.focusRequester(primaryFocus)) {
                    Text(stringResource(R.string.startup_open_anyway))
                }
            }
        }
    }
}


@Composable
private fun ReloadOverlay(phase: StartupPhase, coordinator: StartupCoordinator, syncState: StateFlow<SyncState>, loadedItems: StateFlow<Int>, onRetry: () -> Unit) {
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
            val sync by syncState.collectAsStateWithLifecycle()
            TvDialog(onDismissRequest = coordinator::dismiss) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner()
                    Text(
                        stringResource(R.string.splash_reload_in_progress),
                        style = MaterialTheme.typography.titleMedium,
                        color = AppColors.Text,
                    )
                }
                if (sync.totalSections > 0) {
                    val percent = sync.doneSections * 100 / sync.totalSections
                    val step = (sync.doneSections + 1).coerceAtMost(sync.totalSections)
                    val name = when (sync.currentSection) {
                        ContentType.LIVE -> stringResource(R.string.nav_live)
                        ContentType.MOVIE -> stringResource(R.string.nav_movies)
                        ContentType.SERIES -> stringResource(R.string.nav_series)
                        null -> ""
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            stringResource(R.string.reload_progress_step, name, step, sync.totalSections),
                            style = MaterialTheme.typography.bodyLarge,
                            color = AppColors.TextMuted,
                        )
                        Text(
                            stringResource(R.string.reload_progress_percent, percent),
                            style = MaterialTheme.typography.bodyLarge,
                            color = AppColors.Text,
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(AppColors.Text.copy(alpha = 0.15f))) {
                        Box(Modifier.fillMaxWidth(sync.doneSections.toFloat() / sync.totalSections).fillMaxHeight().background(AppColors.Marquee))
                    }
                    val items by loadedItems.collectAsStateWithLifecycle()
                    Text(
                        if (items > 0) {
                            stringResource(R.string.reload_items_loaded, NumberFormat.getIntegerInstance().format(items))
                        } else {
                            stringResource(R.string.reload_waiting_server)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppColors.TextMuted,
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
        StartupPhase.Deciding,
        StartupPhase.Ready,
        StartupPhase.Preparing,
        StartupPhase.WaitingForData,
        is StartupPhase.DataUnavailable,
        -> Unit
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
