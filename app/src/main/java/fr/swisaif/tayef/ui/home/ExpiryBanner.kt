package fr.swisaif.tayef.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.session.ExpiryNotice
import fr.swisaif.tayef.ui.common.formatDate
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.marqueeButtonColors

/**
 * Rappel discret d'expiration (ticket #96) : une ligne d'information et « Fermer ». Ne prend jamais le focus de lui-même ;
 * on l'atteint à la télécommande depuis les tuiles, comme le reste de l'Accueil.
 */
@Composable
fun ExpiryBanner(notice: ExpiryNotice, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val date = formatDate((notice.expiresAtMs / 1000).toString()).orEmpty()
    val text = when (notice.daysLeft) {
        0 -> stringResource(R.string.expiry_reminder_today, date)
        1 -> stringResource(R.string.expiry_reminder_tomorrow, date)
        else -> pluralStringResource(R.plurals.expiry_reminder_days, notice.daysLeft, notice.daysLeft, date)
    }
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .clip(shape)
            .background(Color(0xE6101C2E))
            .border(1.dp, AppColors.PanelHigh, shape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = AppColors.Text)
        Button(onClick = onDismiss, colors = marqueeButtonColors()) { Text(stringResource(R.string.expiry_reminder_dismiss)) }
    }
}
