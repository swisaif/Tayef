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
import fr.swisaif.tayef.data.SpeedTest
import fr.swisaif.tayef.ui.player.bitrateLabel
import fr.swisaif.tayef.ui.theme.AppColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/** Étapes du test de débit (ticket #91). */
sealed interface SpeedTestState {
    data object Idle : SpeedTestState
    data object Preparing : SpeedTestState
    data class Running(val progress: SpeedTest.Progress) : SpeedTestState
    data class Done(val result: SpeedTest.Result) : SpeedTestState
    data object NoMovie : SpeedTestState
    data object Failed : SpeedTestState
    data object Stopped : SpeedTestState
}

/**
 * Page « Test de débit » des Réglages (ticket #91) : un seul bouton, « Lancer le test » puis « Arrêter » (le focus ne
 * bouge pas), la mesure en cours et le résultat. Quitter la page arrête le test.
 */
@Composable
internal fun SpeedTestDetail(
    findUrl: suspend () -> String?,
    speedTest: SpeedTest,
    firstFocus: FocusRequester,
) {
    var state by remember { mutableStateOf<SpeedTestState>(SpeedTestState.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val running = state is SpeedTestState.Preparing || state is SpeedTestState.Running

    fun start() {
        job = scope.launch {
            state = SpeedTestState.Preparing
            state = try {
                val url = findUrl()
                if (url == null) {
                    SpeedTestState.NoMovie
                } else {
                    SpeedTestState.Done(speedTest.run(url) { progress -> state = SpeedTestState.Running(progress) })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SpeedTestState.Failed
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        state = SpeedTestState.Stopped
    }

    SettingsRow(
        label = stringResource(if (running) R.string.speed_test_stop else R.string.speed_test_start),
        onClick = { if (running) stop() else start() },
        modifier = Modifier.focusRequester(firstFocus),
    )
    SpeedTestStatus(state)
    Text(
        stringResource(R.string.speed_test_note),
        style = MaterialTheme.typography.bodyMedium,
        color = AppColors.TextMuted,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
internal fun SpeedTestStatus(state: SpeedTestState) {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    when (state) {
        SpeedTestState.Idle -> Unit
        SpeedTestState.Preparing -> StatusText(stringResource(R.string.speed_test_preparing))
        is SpeedTestState.Running -> {
            val rate = SpeedTest.Result(state.progress.bytes, state.progress.transferMs, state.progress.latencyMs).bitsPerSecond
            StatusText(stringResource(R.string.speed_test_running, size(state.progress.bytes), rate?.let { bitrateLabel(it) } ?: "—"))
        }
        is SpeedTestState.Done -> {
            val result = state.result
            val rate = result.bitsPerSecond
            if (rate == null) {
                StatusText(stringResource(R.string.speed_test_too_short))
            } else {
                SettingsInfoRow(stringResource(R.string.speed_test_rate), bitrateLabel(rate))
            }
            SettingsInfoRow(stringResource(R.string.speed_test_latency), stringResource(R.string.speed_test_ms, result.latencyMs.toString()))
            SettingsInfoRow(
                stringResource(R.string.speed_test_data),
                stringResource(
                    R.string.speed_test_data_value,
                    size(result.bytes),
                    stringResource(R.string.stream_info_seconds, String.format(Locale.getDefault(), "%.1f", result.transferMs / 1000.0)),
                ),
            )
        }
        SpeedTestState.NoMovie -> StatusText(stringResource(R.string.speed_test_no_movie))
        SpeedTestState.Failed -> StatusText(stringResource(R.string.speed_test_failed))
        SpeedTestState.Stopped -> StatusText(stringResource(R.string.speed_test_stopped))
    }
}

@Composable
private fun StatusText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = AppColors.Text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
}
