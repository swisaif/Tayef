package fr.swisaif.tayef.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import fr.swisaif.tayef.R
import fr.swisaif.tayef.ui.theme.AppColors

/**
 * Petite icône de favori (cœur plein turquoise sur disque sombre) posée dans un coin d'une miniature ou d'une ligne :
 * lisible sur n'importe quelle affiche sans la masquer, et jamais à la place des indicateurs de visionnage (coche, barre)
 * ni du repère `ST AR`, qui occupent les autres coins. Le coin « fin » se met en miroir en arabe (RTL).
 */
@Composable
fun FavoriteBadge(modifier: Modifier = Modifier, size: Dp = 28.dp) {
    val description = stringResource(R.string.favorite_description)
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(AppColors.Scrim)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_tayef_favorite_filled),
            contentDescription = null,
            tint = AppColors.Marquee,
            modifier = Modifier.size(size * 0.64f),
        )
    }
}

