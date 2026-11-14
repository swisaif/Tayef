package fr.swisaif.tayef.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.catalog.RelativeAdded
import fr.swisaif.tayef.domain.catalog.RelativeDate
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFormat = SimpleDateFormat("HH:mm", Locale.FRANCE)
private val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE)

/** Date d'ajout relative (« Aujourd'hui », « Hier », « Il y a 2 jours »), issue de la source ; `null` si absente. */
@Composable
fun addedLabel(addedAtMs: Long?, nowMs: Long): String? {
    if (addedAtMs == null) return null
    return when (val relative = RelativeDate.of(addedAtMs, nowMs)) {
        RelativeAdded.Today -> stringResource(R.string.added_today)
        RelativeAdded.Yesterday -> stringResource(R.string.added_yesterday)
        is RelativeAdded.DaysAgo -> pluralStringResource(R.plurals.added_days_ago, relative.days, relative.days)
        is RelativeAdded.OnDate ->
            stringResource(R.string.added_on_date, DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(relative.addedAtMs)))
    }
}

/** Date et heure de la dernière actualisation réussie. */
fun formatDateTime(epochMs: Long): String = "${dateFormat.format(Date(epochMs))} ${timeFormat.format(Date(epochMs))}"

fun formatTime(epochMs: Long): String = timeFormat.format(Date(epochMs))

/** Date d'expiration, `null` si la source n'en donne pas (l'écran affiche alors « Sans limite », traduit). */
fun formatDate(epochSeconds: String?): String? =
    epochSeconds?.toLongOrNull()?.takeIf { it > 0 }?.let { dateFormat.format(Date(it * 1000)) }

fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.FRANCE, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.FRANCE, "%02d:%02d", m, s)
}
