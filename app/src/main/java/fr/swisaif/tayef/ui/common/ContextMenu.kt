package fr.swisaif.tayef.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.input.LongPressReleaseGuard
import fr.swisaif.tayef.ui.design.DesignButton
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.TayefType

/** Une action du menu contextuel : libellé, icône facultative (ressource dessinable) et effet. */
@Immutable
data class ContextMenuAction(val label: String, val onSelect: () -> Unit, val icon: Int? = null)

/** Touches « OK » de la télécommande (centre du D-pad, Entrée, Entrée du pavé numérique). */
fun Key.isConfirmKey(): Boolean = this == Key.DirectionCenter || this == Key.Enter || this == Key.NumPadEnter

/**
 * Contenu du menu contextuel, sans fenêtre : titre du contenu puis les actions, la première avec le focus dès l'ouverture.
 * Séparé de [ContextMenuDialog] pour se tester sans fenêtre Android.
 *
 * Le menu s'ouvre pendant que OK est encore enfoncé (appui long) : [LongPressReleaseGuard] absorbe les répétitions et le
 * relâchement de cet appui, pour que la première action ne soit pas activée au relâchement.
 */
@Composable
fun ContextMenuPanel(title: String, actions: List<ContextMenuAction>, modifier: Modifier = Modifier) {
    val guard = remember { LongPressReleaseGuard() }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocusWhenReady() }
    val description = stringResource(R.string.context_menu_description, title)
    Column(
        modifier
            .fillMaxWidth()
            .semantics { paneTitle = description }
            .onPreviewKeyEvent { event ->
                val down = when (event.type) {
                    KeyEventType.KeyDown -> true
                    KeyEventType.KeyUp -> false
                    else -> return@onPreviewKeyEvent false
                }
                guard.consumes(event.key.isConfirmKey(), down, event.nativeKeyEvent.repeatCount)
            },
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            title,
            style = TayefType.Body,
            color = AppColors.TextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        actions.forEachIndexed { index, action ->
            DesignButton(
                label = action.label,
                primary = false,
                onClick = action.onSelect,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .then(if (index == 0) Modifier.focusRequester(firstFocus) else Modifier),
                icon = action.icon,
            )
        }
    }
}

/**
 * Menu contextuel compact dans sa propre fenêtre : le focus y reste piégé (rien du contenu sous-jacent n'est atteignable,
 * donc aucune lecture ne démarre derrière) et Retour appelle [onDismiss] sans rien modifier.
 */
@Composable
fun ContextMenuDialog(title: String, actions: List<ContextMenuAction>, onDismiss: () -> Unit) {
    DesignDialog(onDismissRequest = onDismiss, panelWidth = 640, horizontalPadding = 44, verticalPadding = 36) {
        ContextMenuPanel(title, actions)
    }
}

