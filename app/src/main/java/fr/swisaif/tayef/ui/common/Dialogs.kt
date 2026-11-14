package fr.swisaif.tayef.ui.common

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.session.ExitDialogController
import fr.swisaif.tayef.ui.design.DesignButton
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.TayefDesignCanvas
import fr.swisaif.tayef.ui.theme.TayefType

/**
 * Fenêtre modale dans sa propre fenêtre Android : le focus D-pad y reste piégé (rien du contenu sous-jacent n'est
 * atteignable) et Retour appelle [onDismissRequest]. Présentation héritée (démarrage, erreurs d'initialisation) ; les
 * fenêtres de l'application utilisent [DesignDialog].
 */
@Composable
fun TvDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)),
            contentAlignment = Alignment.Center,
        ) {
            val shape = RoundedCornerShape(18.dp)
            Column(
                modifier
                    .widthIn(min = 380.dp, max = 560.dp)
                    .clip(shape)
                    .background(AppColors.Panel)
                    .border(1.dp, AppColors.PanelHigh, shape)
                    .padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                content = content,
            )
        }
    }
}

/**
 * Fenêtre modale au design Tayef (maquettes v3 `07` et `08`) : voile sombre, panneau centré de [panelWidth] sur le
 * canevas de conception, coins de 24. Le focus reste piégé dans la fenêtre ; Retour appelle [onDismissRequest].
 * [horizontalPadding] et [verticalPadding] (98 et 64 par défaut) se réduisent pour une fenêtre compacte (menu contextuel).
 */
@Composable
fun DesignDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    panelWidth: Int = 897,
    horizontalPadding: Int = 98,
    verticalPadding: Int = 64,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        TayefDesignCanvas {
            Box(Modifier.fillMaxSize().background(AppColors.Scrim), contentAlignment = Alignment.Center) {
                Column(
                    modifier
                        .width(panelWidth.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(AppColors.Panel)
                        .padding(horizontal = horizontalPadding.dp, vertical = verticalPadding.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    content = content,
                )
            }
        }
    }
}

/**
 * Fenêtre de confirmation à deux actions (maquette v3 `08` : « Quitter Tayef ? ») ; le focus initial est sur « Annuler »
 * (action sûre, bouton primaire turquoise) et Retour équivaut à Annuler. Retour et OK sont ignorés pendant [guardMs] après
 * l'ouverture pour empêcher une validation accidentelle (0 si l'appelant protège déjà lui-même, comme la fenêtre de
 * sortie via [ExitDialogController]).
 */
@Composable
fun ConfirmDialog(
    title: String,
    cancelLabel: String,
    confirmLabel: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    body: String? = null,
    guardMs: Long = ExitDialogController.GUARD_MS,
) {
    val openedAt = remember { SystemClock.elapsedRealtime() }
    fun accepting() = SystemClock.elapsedRealtime() - openedAt >= guardMs
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { cancelFocus.requestFocus() }
    }

    DesignDialog(onDismissRequest = { if (accepting()) onCancel() }) {
        Text(
            title,
            style = TayefType.Display.copy(fontSize = 40.sp, lineHeight = 48.sp),
            color = AppColors.Text,
            textAlign = TextAlign.Center,
        )
        if (body != null) {
            Spacer(Modifier.height(26.dp))
            Text(body, style = TayefType.Body.copy(fontSize = 22.sp), color = AppColors.TextMuted, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(64.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(41.dp, Alignment.CenterHorizontally)) {
            DesignButton(
                label = cancelLabel,
                primary = true,
                onClick = { if (accepting()) onCancel() },
                modifier = Modifier.width(327.dp).height(82.dp).focusRequester(cancelFocus),
            )
            DesignButton(
                label = confirmLabel,
                primary = false,
                onClick = { if (accepting()) onConfirm() },
                modifier = Modifier.width(327.dp).height(82.dp),
            )
        }
    }
}

/**
 * Contenu commencé (maquette v3 `07`) : « Reprendre à … » (focus initial, bouton primaire) et « Recommencer depuis le
 * début ». Retour ferme la fenêtre sans lancer la lecture (maître 3.14).
 */
@Composable
fun ResumeDialog(
    title: String,
    resumeLabel: String,
    restartLabel: String,
    onResume: () -> Unit,
    onRestart: () -> Unit,
    onDismiss: () -> Unit,
    heading: String? = null,
) {
    val resumeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { resumeFocus.requestFocus() }
    }
    DesignDialog(onDismissRequest = onDismiss, panelWidth = 936) {
        if (heading != null) {
            Text(
                heading,
                style = TayefType.Display.copy(fontSize = 40.sp, lineHeight = 48.sp),
                color = AppColors.Text,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(26.dp))
        }
        Text(title, style = TayefType.Body.copy(fontSize = 22.sp), color = AppColors.TextMuted, textAlign = TextAlign.Center, maxLines = 2)
        Spacer(Modifier.height(64.dp))
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(31.dp)) {
            DesignButton(
                label = resumeLabel,
                primary = true,
                onClick = onResume,
                modifier = Modifier.fillMaxWidth().height(81.dp).focusRequester(resumeFocus),
                icon = R.drawable.ic_tayef_play,
            )
            DesignButton(
                label = restartLabel,
                primary = false,
                onClick = onRestart,
                modifier = Modifier.fillMaxWidth().height(77.dp),
                icon = R.drawable.ic_tayef_restart,
            )
        }
    }
}

