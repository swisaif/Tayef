package fr.swisaif.tayef.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.WatchStatus
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.refresh.SyncFailure
import fr.swisaif.tayef.domain.refresh.SyncState
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.marqueeButtonColors

/** Indicateur de visionnage d'une miniature : coche (regardé) ou fine barre (commencé) ; rien si jamais commencé. */
data class WatchIndicator(val status: WatchStatus, val fraction: Float, val positionMs: Long)

fun indicatorFor(record: ProgressRecord?, policy: WatchedPolicy): WatchIndicator? {
    val status = policy.status(record)
    if (status == WatchStatus.NOT_STARTED) return null
    return WatchIndicator(status, policy.fraction(record), record?.positionMs ?: 0L)
}

private val BarTrack = Color(0xFF2A3B55)

/**
 * Superposition discrète sur une miniature (aucun texte) : fine barre de 3 dp turquoise sur fond #2A3B55, remplie depuis
 * le bord de départ (miroir en RTL), ou petit disque à coche côté fin, à l'opposé du badge `ST AR`.
 */
@Composable
fun BoxScope.WatchIndicatorOverlay(indicator: WatchIndicator?) {
    when (indicator?.status) {
        WatchStatus.WATCHED -> {
            val description = stringResource(R.string.watched_description)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(AppColors.Marquee)
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_tayef_check),
                    contentDescription = null,
                    tint = AppColors.OnMarquee,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        WatchStatus.STARTED -> {
            val description = stringResource(R.string.resume_available_description, formatDuration(indicator.positionMs))
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(BarTrack)
                    .semantics { contentDescription = description },
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(indicator.fraction.coerceIn(MIN_BAR_FRACTION, 1f))
                        .fillMaxHeight()
                        .background(AppColors.Marquee),
                )
            }
        }
        else -> Unit
    }
}

private const val MIN_BAR_FRACTION = 0.04f

/** Indicateur d'une affiche du catalogue : film (coche ou barre), série (coche « série terminée » seulement). */
fun catalogIndicator(
    item: CatalogItem,
    sourceId: String?,
    progress: Map<ProgressKey, ProgressRecord>,
    policy: WatchedPolicy,
): WatchIndicator? {
    if (sourceId == null) return null
    return when (item.type) {
        ContentType.MOVIE -> indicatorFor(progress[ProgressKey(sourceId, ProgressType.MOVIE, item.id)], policy)
        ContentType.SERIES ->
            if (progress[ProgressKey(sourceId, ProgressType.SERIES, item.id)]?.completed == true) {
                WatchIndicator(WatchStatus.WATCHED, 1f, 0L)
            } else {
                null
            }
        ContentType.LIVE -> null
    }
}

/** Repère discret « Local » d'un regroupement construit par l'application (absent du serveur). */
@Composable
fun LocalBadge(modifier: Modifier = Modifier) {
    val description = stringResource(R.string.local_group_description)
    Text(
        stringResource(R.string.local_group_badge),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 13.sp),
        color = AppColors.Marquee,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, AppColors.Marquee.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .semantics { contentDescription = description },
    )
}

/**
 * Bandeau d'état de la source (D17) : « Actualisation… » pendant l'opération, ou échec discret avec Réessayer.
 * Il ne prend jamais le focus de lui-même ; « Modifier la source » n'apparaît que pour un refus d'authentification.
 */
@Composable
fun SyncBanner(
    state: SyncState,
    onRetry: () -> Unit,
    onEditSource: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val failure = state.failure
    if (!state.inProgress && failure == null) return
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .clip(shape)
            .background(Color(0xE6101C2E))
            .border(1.dp, AppColors.PanelHigh, shape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.inProgress) {
            Spinner(diameter = 18.dp)
            Text(stringResource(R.string.sync_in_progress), style = MaterialTheme.typography.labelLarge, color = AppColors.TextMuted)
        } else {
            Text(
                stringResource(if (failure == SyncFailure.AUTH) R.string.sync_auth_refused else R.string.sync_failed),
                style = MaterialTheme.typography.labelLarge,
                color = AppColors.TextMuted,
            )
            Button(onClick = onRetry, colors = marqueeButtonColors()) { Text(stringResource(R.string.retry)) }
            if (failure == SyncFailure.AUTH) {
                Button(onClick = onEditSource, colors = marqueeButtonColors()) { Text(stringResource(R.string.action_edit_source)) }
            }
        }
    }
}
