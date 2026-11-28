package fr.swisaif.tayef.ui.account

import android.text.format.Formatter
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.data.GuideCheck
import fr.swisaif.tayef.ui.common.formatTime
import fr.swisaif.tayef.ui.theme.AppColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.TimeZone

/** Étapes du test du guide (ticket #88). */
sealed interface GuideCheckState {
    data object Idle : GuideCheckState
    data class Running(val done: Int, val total: Int) : GuideCheckState
    data class Done(val check: GuideCheck, val deviceOffsetMinutes: Int) : GuideCheckState
    data object Failed : GuideCheckState
    data object Stopped : GuideCheckState
}

/**
 * Page « Test du guide » des Réglages (ticket #88), avant toute grille des programmes : couverture du guide sur un
 * échantillon de chaînes, programme en cours, profondeur, volume et heure écrite par le serveur. Une photo de cette page
 * suffit à juger le guide de la source. Quitter la page arrête le test.
 */
@Composable
internal fun GuideCheckDetail(
    run: suspend (onProgress: (Int, Int) -> Unit) -> GuideCheck,
    nowMs: () -> Long,
    firstFocus: FocusRequester,
) {
    var state by remember { mutableStateOf<GuideCheckState>(GuideCheckState.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val running = state is GuideCheckState.Running

    fun start() {
        job = scope.launch {
            state = GuideCheckState.Running(0, 0)
            state = try {
                val check = run { done, total -> state = GuideCheckState.Running(done, total) }
                GuideCheckState.Done(check, TimeZone.getDefault().getOffset(nowMs()) / 60_000)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                GuideCheckState.Failed
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        state = GuideCheckState.Stopped
    }

    SettingsRow(
        label = stringResource(if (running) R.string.guide_check_stop else R.string.guide_check_start),
        onClick = { if (running) stop() else start() },
        modifier = Modifier.focusRequester(firstFocus),
    )
    GuideCheckStatus(state)
    Text(
        stringResource(R.string.guide_check_note),
        style = MaterialTheme.typography.bodyMedium,
        color = AppColors.TextMuted,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

/** Écart à l'heure universelle, « UTC+01:00 ». */
fun utcOffsetLabel(minutes: Int): String {
    val sign = if (minutes < 0) "−" else "+"
    val abs = kotlin.math.abs(minutes)
    return String.format(Locale.ROOT, "UTC%s%02d:%02d", sign, abs / 60, abs % 60)
}

@Composable
internal fun GuideCheckStatus(state: GuideCheckState) {
    val context = LocalContext.current
    when (state) {
        GuideCheckState.Idle -> Unit
        is GuideCheckState.Running -> GuideStatusText(
            if (state.total == 0) stringResource(R.string.guide_check_preparing) else stringResource(R.string.guide_check_running, state.done, state.total),
        )
        is GuideCheckState.Done -> {
            val check = state.check
            val r = check.report
            val none = stringResource(R.string.guide_check_unknown)
            SettingsInfoRow(stringResource(R.string.guide_check_ids), stringResource(R.string.guide_check_ratio, check.withGuideId, check.channels))
            if (r.sampled == 0) {
                GuideStatusText(stringResource(R.string.guide_check_no_channels))
                return
            }
            SettingsInfoRow(stringResource(R.string.guide_check_with_guide), stringResource(R.string.guide_check_ratio, r.withGuide, r.sampled))
            SettingsInfoRow(stringResource(R.string.guide_check_with_current), stringResource(R.string.guide_check_ratio, r.withCurrent, r.sampled))
            SettingsInfoRow(
                stringResource(R.string.guide_check_depth),
                stringResource(
                    R.string.guide_check_depth_value,
                    r.pastHours?.toString() ?: none,
                    r.futureHours?.toString() ?: none,
                ),
            )
            SettingsInfoRow(stringResource(R.string.guide_check_programmes), r.programmes?.toString() ?: none)
            SettingsInfoRow(
                stringResource(R.string.guide_check_size),
                listOfNotNull(
                    r.bytes?.let { Formatter.formatShortFileSize(context, it) },
                    r.elapsedMs?.let { stringResource(R.string.stream_info_seconds, String.format(Locale.getDefault(), "%.1f", it / 1000.0)) },
                ).joinToString(" · ").ifEmpty { none },
            )
            r.bytes?.let { bytes ->
                SettingsInfoRow(stringResource(R.string.guide_check_total), Formatter.formatShortFileSize(context, bytes * check.withGuideId))
            }
            SettingsInfoRow(
                stringResource(R.string.guide_check_server_time),
                stringResource(
                    R.string.guide_check_server_time_value,
                    r.serverOffsetMinutes?.let { utcOffsetLabel(it) } ?: none,
                    utcOffsetLabel(state.deviceOffsetMinutes),
                ),
            )
            r.example?.let { (channel, programme) ->
                SettingsInfoRow(
                    stringResource(R.string.guide_check_example),
                    stringResource(
                        R.string.guide_check_example_value,
                        channel,
                        programme.title.ifBlank { "—" },
                        formatTime(programme.startMs),
                        formatTime(programme.endMs),
                    ),
                )
            }
            if (r.failed > 0) SettingsInfoRow(stringResource(R.string.guide_check_failed_count), r.failed.toString())
        }
        GuideCheckState.Failed -> GuideStatusText(stringResource(R.string.guide_check_failed))
        GuideCheckState.Stopped -> GuideStatusText(stringResource(R.string.guide_check_stopped))
    }
}

@Composable
private fun GuideStatusText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = AppColors.Text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
}
