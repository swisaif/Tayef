package fr.swisaif.tayef.ui.common

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.domain.session.ExitDialogController
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.marqueeButtonColors

/**
 * Fenêtre modale dans sa propre fenêtre Android : le focus D-pad y reste piégé (rien du contenu sous-jacent n'est
 * atteignable) et Retour appelle [onDismissRequest].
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
 * Fenêtre de confirmation à deux actions ; le focus initial est sur « Annuler » (action sûre) et Retour équivaut à
 * Annuler. Retour et OK sont ignorés pendant [guardMs] après l'ouverture pour empêcher une validation accidentelle
 * (0 si l'appelant protège déjà lui-même, comme la fenêtre de sortie via [ExitDialogController]).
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

    TvDialog(onDismissRequest = { if (accepting()) onCancel() }) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = AppColors.Text)
        if (body != null) {
            Text(body, style = MaterialTheme.typography.bodyLarge, color = AppColors.TextMuted)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(
                onClick = { if (accepting()) onCancel() },
                colors = marqueeButtonColors(),
                modifier = Modifier.focusRequester(cancelFocus),
            ) { Text(cancelLabel) }
            Button(
                onClick = { if (accepting()) onConfirm() },
                colors = marqueeButtonColors(),
            ) { Text(confirmLabel) }
        }
    }
}

/**
 * Contenu commencé : « Reprendre à … » (focus initial) et « Recommencer depuis le début ». Retour ferme la fenêtre
 * sans lancer la lecture (maître 3.14).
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
    TvDialog(onDismissRequest = onDismiss) {
        if (heading != null) {
            Text(heading, style = MaterialTheme.typography.labelLarge, color = AppColors.TextMuted)
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = AppColors.Text,
            textAlign = TextAlign.Start,
            maxLines = 2,
        )
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onResume,
                colors = marqueeButtonColors(),
                modifier = Modifier.fillMaxWidth().focusRequester(resumeFocus),
            ) { Text(resumeLabel) }
            Button(
                onClick = onRestart,
                colors = marqueeButtonColors(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(restartLabel) }
        }
    }
}
