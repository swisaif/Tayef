package fr.swisaif.tayef.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.player.ChannelLayout
import fr.swisaif.tayef.domain.player.StreamLabels
import fr.swisaif.tayef.ui.theme.AppColors
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Mesures de lecture annoncées par Media3 (ticket #91) : débit estimé des chargements, images perdues, décodeurs.
 * Rien n'est journalisé ni envoyé ; les valeurs vivent le temps de la lecture.
 */
@UnstableApi
class StreamStatsListener : AnalyticsListener {

    @Volatile
    var bandwidthBps: Long? = null
        private set

    @Volatile
    var droppedFrames: Int = 0
        private set

    @Volatile
    var videoDecoder: String? = null
        private set

    @Volatile
    var audioDecoder: String? = null
        private set

    override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
        bandwidthBps = bitrateEstimate.takeIf { it > 0 }
    }

    override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
        this.droppedFrames += droppedFrames
    }

    override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        videoDecoder = decoderName
    }

    override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        audioDecoder = decoderName
    }

    /** Autre contenu : les images perdues repartent de zéro (les décodeurs se signalent d'eux-mêmes à leur création). */
    override fun onMediaItemTransition(eventTime: AnalyticsListener.EventTime, mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
        droppedFrames = 0
    }
}

/** Ce que le panneau « Infos du flux » affiche à un instant ; chaque valeur absente n'est pas affichée. */
data class StreamSnapshot(
    val width: Int? = null,
    val height: Int? = null,
    val frameRate: Float? = null,
    val videoBitrate: Int? = null,
    val videoCodec: String? = null,
    val videoCodecs: String? = null,
    val videoDecoder: String? = null,
    val audioCodec: String? = null,
    val audioChannels: ChannelLayout? = null,
    val audioSampleRate: Int? = null,
    val audioBitrate: Int? = null,
    val audioDecoder: String? = null,
    val bufferedMs: Long? = null,
    val bandwidthBps: Long? = null,
    val droppedFrames: Int = 0,
    /** Programme revu (#87) : le flux permet-il d'avancer et reculer ? `null` hors rattrapage. */
    val replaySeekable: Boolean? = null,
    /** Programme revu : forme « requête » (secours) de l'adresse d'archive en cours ; `null` hors rattrapage. Jamais l'adresse. */
    val replayQueryForm: Boolean? = null,
)

/** Instantané des formats en cours et des mesures de [stats] ; à lire sur le fil du lecteur (fil principal). */
@UnstableApi
fun StreamStatsListener.snapshot(player: ExoPlayer): StreamSnapshot {
    val video: Format? = player.videoFormat
    val audio: Format? = player.audioFormat
    return StreamSnapshot(
        width = StreamLabels.known(video?.width),
        height = StreamLabels.known(video?.height),
        frameRate = StreamLabels.known(video?.frameRate),
        videoBitrate = StreamLabels.known(video?.bitrate),
        videoCodec = StreamLabels.videoCodec(video?.sampleMimeType),
        videoCodecs = video?.codecs?.takeIf { it.isNotBlank() },
        videoDecoder = videoDecoder,
        audioCodec = StreamLabels.audioCodec(audio?.sampleMimeType),
        audioChannels = StreamLabels.channels(audio?.channelCount),
        audioSampleRate = StreamLabels.known(audio?.sampleRate),
        audioBitrate = StreamLabels.known(audio?.bitrate),
        audioDecoder = audioDecoder,
        bufferedMs = player.totalBufferedDuration.takeIf { it >= 0 },
        bandwidthBps = bandwidthBps,
        droppedFrames = droppedFrames,
    )
}

/**
 * Page « Infos du flux » des réglages du lecteur : relue chaque seconde, seulement ce que Media3 annonce. Programme revu
 * ([replayQueryForm] non nul) : si le flux permet d'avancer et reculer, et la forme d'adresse d'archive utilisée.
 */
@UnstableApi
@Composable
fun StreamInfoPage(player: ExoPlayer, stats: StreamStatsListener, replayQueryForm: () -> Boolean? = { null }) {
    fun read(): StreamSnapshot {
        val queryForm = replayQueryForm()
        return stats.snapshot(player).copy(
            replaySeekable = queryForm?.let { player.isCurrentMediaItemSeekable },
            replayQueryForm = queryForm,
        )
    }
    var snapshot by remember { mutableStateOf(read()) }
    LaunchedEffect(player) {
        while (true) {
            delay(1_000)
            snapshot = read()
        }
    }
    StreamInfoContent(snapshot)
}

@Composable
fun StreamInfoContent(snapshot: StreamSnapshot) {
    val lines = streamLines(snapshot)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (lines.isEmpty()) {
            Text(stringResource(R.string.stream_info_none), style = MaterialTheme.typography.bodyLarge, color = AppColors.TextMuted)
        }
        lines.forEach { (label, value) ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted, modifier = Modifier.width(190.dp))
                Text(value, style = MaterialTheme.typography.bodyMedium, color = Color.White, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun streamLines(s: StreamSnapshot): List<Pair<String, String>> = buildList {
    if (s.width != null && s.height != null) add(stringResource(R.string.stream_info_resolution) to "${s.width} × ${s.height}")
    s.frameRate?.let { add(stringResource(R.string.stream_info_frame_rate) to frameRateLabel(it)) }
    s.videoBitrate?.let { add(stringResource(R.string.stream_info_video_bitrate) to bitrateLabel(it.toLong())) }
    s.videoCodec?.let { codec -> add(stringResource(R.string.stream_info_video_codec) to listOfNotNull(codec, s.videoCodecs).joinToString(" · ")) }
    s.videoDecoder?.let { add(stringResource(R.string.stream_info_video_decoder) to it) }
    val audio = listOfNotNull(
        s.audioCodec,
        s.audioChannels?.let { channelsLabel(it) },
        s.audioSampleRate?.let { stringResource(R.string.stream_info_khz, String.format(Locale.getDefault(), "%.1f", it / 1000.0)) },
    )
    if (audio.isNotEmpty()) add(stringResource(R.string.stream_info_audio) to audio.joinToString(" · "))
    s.audioBitrate?.let { add(stringResource(R.string.stream_info_audio_bitrate) to bitrateLabel(it.toLong())) }
    s.audioDecoder?.let { add(stringResource(R.string.stream_info_audio_decoder) to it) }
    s.bufferedMs?.let {
        add(stringResource(R.string.stream_info_buffer) to stringResource(R.string.stream_info_seconds, String.format(Locale.getDefault(), "%.1f", it / 1000.0)))
    }
    s.bandwidthBps?.let { add(stringResource(R.string.stream_info_network) to bitrateLabel(it)) }
    if (s.width != null || s.audioCodec != null) add(stringResource(R.string.stream_info_dropped) to s.droppedFrames.toString())
    s.replaySeekable?.let { seekable ->
        add(stringResource(R.string.stream_info_replay_seek) to stringResource(if (seekable) R.string.stream_info_replay_seek_stream else R.string.stream_info_replay_seek_minute))
    }
    s.replayQueryForm?.let { query ->
        add(stringResource(R.string.stream_info_replay_form) to stringResource(if (query) R.string.stream_info_replay_form_query else R.string.stream_info_replay_form_path))
    }
}

@Composable
private fun channelsLabel(layout: ChannelLayout): String = when (layout) {
    ChannelLayout.Mono -> stringResource(R.string.stream_info_mono)
    ChannelLayout.Stereo -> stringResource(R.string.stream_info_stereo)
    is ChannelLayout.Surround -> layout.label
    is ChannelLayout.Count -> stringResource(R.string.stream_info_channels, layout.channels)
}

/** « 4,2 Mbit/s » au-delà d'un mégabit, sinon « 128 kbit/s ». */
@Composable
fun bitrateLabel(bps: Long): String =
    if (bps >= 1_000_000) {
        stringResource(R.string.stream_info_mbps, String.format(Locale.getDefault(), "%.1f", bps / 1_000_000.0))
    } else {
        stringResource(R.string.stream_info_kbps, (bps / 1_000).toString())
    }

private fun frameRateLabel(fps: Float): String =
    if (fps % 1f == 0f) fps.toInt().toString() else String.format(Locale.getDefault(), "%.2f", fps)
