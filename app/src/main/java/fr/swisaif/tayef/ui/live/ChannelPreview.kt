package fr.swisaif.tayef.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.EpgEntry
import fr.swisaif.tayef.data.LiveStream
import fr.swisaif.tayef.ui.common.ProgressLine
import fr.swisaif.tayef.ui.common.RemoteImage
import fr.swisaif.tayef.ui.common.formatTime
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Design
import fr.swisaif.tayef.ui.theme.TayefType

/** Programme d'une chaîne : chargé seulement quand on s'arrête sur elle, jamais pour toute la liste. */
data class ChannelEpg(val streamId: String, val entries: List<EpgEntry>, val loading: Boolean)

/**
 * Aperçu de la chaîne survolée (logo, programme en cours et suivant). Uniquement des données reçues de la source : sans
 * programme, un message neutre, jamais un programme inventé.
 */
@Composable
fun ChannelPreview(channel: LiveStream?, epg: ChannelEpg?, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(Design.RadiusLarge))
            .background(AppColors.Panel)
            .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (channel == null) {
            Text(stringResource(R.string.live_choose_channel), color = AppColors.TextMuted, style = TayefType.Body)
        } else {
            RemoteImage(
                url = channel.icon,
                fallbackText = channel.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(Design.RadiusMedium))
                    .background(AppColors.PanelHigh)
                    .padding(16.dp),
            )
            Text(channel.name, style = TayefType.Title, maxLines = 2, overflow = TextOverflow.Ellipsis, color = AppColors.Text)

            val programme = epg?.takeIf { it.streamId == channel.streamId && !it.loading }
            val entries = programme?.entries.orEmpty()
            when {
                programme == null -> Text(stringResource(R.string.loading), style = TayefType.Label, color = AppColors.TextMuted)
                entries.isEmpty() -> Text(stringResource(R.string.player_info_epg_unavailable), style = TayefType.Label, color = AppColors.TextMuted)
                else -> {
                    val now = System.currentTimeMillis()
                    val current = entries.firstOrNull { it.isNow(now) } ?: entries.first()
                    val next = entries.firstOrNull { it.start >= current.end }
                    Text(
                        "${stringResource(R.string.player_info_now)} · ${formatTime(current.start)} – ${formatTime(current.end)}",
                        style = TayefType.Label,
                        color = AppColors.Marquee,
                    )
                    Text(current.title, style = TayefType.Title, maxLines = 2, overflow = TextOverflow.Ellipsis, color = AppColors.Text)
                    ProgressLine(current.progress(now), height = 6.dp)
                    if (current.description.isNotBlank()) {
                        Text(current.description, style = TayefType.Label, color = AppColors.TextMuted, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                    if (next != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "${stringResource(R.string.player_info_next)} · ${formatTime(next.start)}",
                            style = TayefType.Label,
                            color = AppColors.Marquee,
                        )
                        Text(next.title, style = TayefType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis, color = AppColors.Text)
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Text(stringResource(R.string.live_list_hint), style = TayefType.Label, color = AppColors.TextDim)
    }
}

