package fr.swisaif.tayef.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import fr.swisaif.tayef.domain.player.QualityLevel
import fr.swisaif.tayef.domain.player.TrackOption
import fr.swisaif.tayef.domain.player.VideoVariant

/** Piste réelle annoncée par Media3, avec de quoi la sélectionner. */
class TrackEntry(val option: TrackOption, val group: Tracks.Group, val trackIndex: Int)

/** Pistes d'un type ([C.TRACK_TYPE_AUDIO] ou [C.TRACK_TYPE_TEXT]) réellement présentes ; rien n'est jamais fabriqué. */
fun trackEntries(tracks: Tracks, type: Int): List<TrackEntry> = buildList {
    tracks.groups.forEachIndexed { groupIndex, group ->
        if (group.type != type) return@forEachIndexed
        for (trackIndex in 0 until group.length) {
            val format = group.getTrackFormat(trackIndex)
            add(
                TrackEntry(
                    option = TrackOption(
                        id = "$groupIndex:$trackIndex",
                        language = format.language,
                        label = format.label,
                        mimeType = format.sampleMimeType,
                        channelCount = format.channelCount.takeIf { it > 0 },
                        isSelected = group.isTrackSelected(trackIndex),
                        isSupported = group.isTrackSupported(trackIndex),
                    ),
                    group = group,
                    trackIndex = trackIndex,
                ),
            )
        }
    }
}

/** Sélectionne une piste ; réactive le type si les sous-titres avaient été désactivés. */
@OptIn(UnstableApi::class)
fun Player.selectTrack(entry: TrackEntry) {
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(entry.group.type, false)
        .setOverrideForType(TrackSelectionOverride(entry.group.mediaTrackGroup, entry.trackIndex))
        .build()
}

/** Désactive un type de piste (sous-titres « Désactivés »). */
fun Player.disableTracks(type: Int) {
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(type, true)
        .build()
}

/** Variantes vidéo réellement annoncées (HLS : une par flux du manifeste) ; rien n'est inventé. */
@OptIn(UnstableApi::class)
fun videoVariants(tracks: Tracks): List<VideoVariant> = buildList {
    tracks.groups.forEachIndexed { groupIndex, group ->
        if (group.type != C.TRACK_TYPE_VIDEO) return@forEachIndexed
        for (trackIndex in 0 until group.length) {
            val format = group.getTrackFormat(trackIndex)
            add(
                VideoVariant(
                    groupIndex = groupIndex,
                    trackIndex = trackIndex,
                    width = format.width.coerceAtLeast(0),
                    height = format.height.coerceAtLeast(0),
                    bitrate = format.bitrate.coerceAtLeast(0),
                    isSupported = group.isTrackSupported(trackIndex),
                    isSelected = group.isTrackSelected(trackIndex),
                ),
            )
        }
    }
}

/** Qualité manuelle : seules les variantes de la hauteur choisie sont jouables (adaptation de débit à hauteur égale). */
@OptIn(UnstableApi::class)
fun Player.selectQuality(tracks: Tracks, level: QualityLevel) {
    val group = tracks.groups.getOrNull(level.groupIndex)?.takeIf { it.type == C.TRACK_TYPE_VIDEO } ?: return
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, level.trackIndices))
        .build()
}

/** Qualité automatique : on retire toute sélection manuelle et le lecteur s'adapte au débit. */
fun Player.selectAutoQuality() {
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        .build()
}
