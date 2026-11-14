package fr.swisaif.tayef.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.ui.common.InitialFocus
import fr.swisaif.tayef.ui.common.Spinner
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.TayefType

/** Chargement dans le canevas de conception (à utiliser sous [TayefScreen]). */
@Composable
fun StateLoading(modifier: Modifier = Modifier, text: String = stringResource(R.string.loading)) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Spinner(diameter = 72.dp)
            Text(text, style = TayefType.Body, color = AppColors.TextMuted)
        }
    }
}

/** Message vide ou d'information dans le canevas de conception. */
@Composable
fun StateMessage(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = TayefType.Title,
            color = AppColors.TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 900.dp),
        )
    }
}

/** Erreur récupérable avec « Réessayer » (focus initial) dans le canevas de conception. */
@Composable
fun StateError(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val retryFocus = remember { FocusRequester() }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(32.dp)) {
            Text(
                message,
                style = TayefType.Title,
                color = AppColors.Error,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 900.dp),
            )
            DesignButton(
                label = stringResource(R.string.retry),
                primary = true,
                onClick = onRetry,
                modifier = Modifier.widthIn(min = 320.dp).height(82.dp).focusRequester(retryFocus),
                icon = R.drawable.ic_tayef_refresh,
            )
        }
    }
    InitialFocus(true, retryFocus)
}

/** Indication discrète « Chargement du catalogue en cours… » pendant une première actualisation. */
@Composable
fun SyncingHint(modifier: Modifier = Modifier) {
    Row(modifier.padding(end = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Spinner(diameter = 26.dp)
        Text(stringResource(R.string.catalog_loading_more), style = TayefType.Label, color = AppColors.TextDim, maxLines = 1)
    }
}

/** Petit espace vertical nommé pour les mises en page des maquettes. */
@Composable
fun Gap(height: Int) = Spacer(Modifier.height(height.dp))

