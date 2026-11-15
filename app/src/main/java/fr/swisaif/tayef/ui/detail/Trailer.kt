package fr.swisaif.tayef.ui.detail

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.ui.theme.marqueeButtonColors

/**
 * Bande-annonce (ticket #89) : ouverte dans l'application YouTube de la box par une intention, sinon par un lien YouTube
 * qu'une application installée sait ouvrir ; jamais de lecteur web intégré. Sans application capable : pas de bouton.
 */
object TrailerLauncher {

    fun intentFor(context: Context, youtubeId: String): Intent? {
        val pm = context.packageManager
        val app = Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$youtubeId"))
        if (app.resolveActivity(pm) != null) return app
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$youtubeId"))
        return web.takeIf { it.resolveActivity(pm) != null }
    }
}

/** Action « Bande-annonce » d'une fiche, ou `null` (pas de lien du serveur, ou aucune application pour l'ouvrir). */
@Composable
fun rememberTrailerAction(youtubeId: String?): (() -> Unit)? {
    val context = LocalContext.current
    val intent = remember(youtubeId) { youtubeId?.let { TrailerLauncher.intentFor(context, it) } }
    return intent?.let { { runCatching { context.startActivity(it) } } }
}

@Composable
fun TrailerButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(onClick = onClick, colors = marqueeButtonColors(), modifier = modifier) {
        Icon(painterResource(R.drawable.ic_tayef_play), contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.detail_trailer))
    }
}
