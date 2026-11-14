package fr.swisaif.tayef.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.ui.design.DesignButton
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.TayefType
import kotlinx.coroutines.delay

/** Retrait annulable : le message et l'effet de l'annulation. Chaque retrait est une instance distincte. */
@Stable
class UndoOffer(val message: String, val onUndo: () -> Unit)

/**
 * Information brève avec une action « Annuler », à placer dans un [fr.swisaif.tayef.ui.design.TayefScreen] (canevas de
 * conception). Elle disparaît d'elle-même après [durationMs] ([onFinished]) et ne prend le focus que si [takeFocus] : en
 * général le focus reste sur le contenu voisin ; elle le prend quand la liste est devenue vide et qu'il n'y a plus rien d'autre.
 */
@Composable
fun UndoBanner(
    offer: UndoOffer?,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    takeFocus: Boolean = false,
    onUndone: () -> Unit = {},
    durationMs: Long = UNDO_DURATION_MS,
) {
    if (offer == null) return
    LaunchedEffect(offer) {
        delay(durationMs)
        onFinished()
    }
    val undoFocus = remember(offer) { FocusRequester() }
    if (takeFocus) LaunchedEffect(offer) { undoFocus.requestFocusWhenReady() }
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier
            .clip(shape)
            .background(AppColors.Panel)
            .border(2.dp, AppColors.Outline, shape)
            .padding(start = 32.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Text(offer.message, style = TayefType.Body, color = AppColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        DesignButton(
            label = stringResource(R.string.action_cancel),
            primary = true,
            onClick = {
                offer.onUndo()
                onUndone()
                onFinished()
            },
            modifier = Modifier.width(200.dp).height(56.dp).focusRequester(undoFocus),
        )
    }
}

/** Durée d'affichage de l'information « Retiré de l'historique · Annuler ». */
const val UNDO_DURATION_MS = 7_000L



