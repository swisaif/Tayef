package fr.swisaif.tayef.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.ui.browse.groupLabelRes
import fr.swisaif.tayef.domain.catalog.GroupId
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import fr.swisaif.tayef.data.EpgEntry
import fr.swisaif.tayef.data.FavoriteItem
import fr.swisaif.tayef.data.FavoriteKey
import fr.swisaif.tayef.data.PlayInfo
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.domain.player.ArabicTrackPolicy
import fr.swisaif.tayef.domain.player.AspectMode
import fr.swisaif.tayef.domain.player.PlayerPrefs
import fr.swisaif.tayef.domain.player.QualityLabels
import fr.swisaif.tayef.domain.player.QualityLevel
import fr.swisaif.tayef.domain.player.QualityPolicy
import fr.swisaif.tayef.domain.player.SleepTimer
import fr.swisaif.tayef.domain.player.SubtitleBackground
import fr.swisaif.tayef.domain.player.SubtitleColor
import fr.swisaif.tayef.domain.player.SubtitleEdge
import fr.swisaif.tayef.domain.player.SubtitlePosition
import fr.swisaif.tayef.domain.player.SubtitleSize
import fr.swisaif.tayef.domain.player.SubtitleStyle
import fr.swisaif.tayef.domain.player.TrackLabels
import fr.swisaif.tayef.domain.player.TrackOption
import fr.swisaif.tayef.domain.progress.ProgressKey
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.progress.WatchStatus
import fr.swisaif.tayef.ui.common.ContentContextMenu
import fr.swisaif.tayef.ui.common.ContentMenuState
import fr.swisaif.tayef.ui.common.ContentMenuTarget
import fr.swisaif.tayef.ui.common.FavoriteBadge
import fr.swisaif.tayef.ui.common.WatchIndicator
import fr.swisaif.tayef.ui.common.formatDuration
import fr.swisaif.tayef.ui.common.formatTime
import fr.swisaif.tayef.ui.common.indicatorFor
import fr.swisaif.tayef.ui.common.requestFocusWhenReady
import fr.swisaif.tayef.ui.theme.AppColors
import java.util.Locale

/** Panneau ouvert au-dessus de la vidéo ; se parcourt au D-pad et se ferme avec Retour. */
sealed interface PlayerPanel {
    data object AudioSubtitles : PlayerPanel
    data class Settings(val page: SettingsPage) : PlayerPanel
    data object Channels : PlayerPanel
}

enum class SettingsPage { HUB, SPEED, ASPECT, QUALITY, SUBTITLE_STYLE, EPISODES, INFO, STREAM, SLEEP }

/** Cadre commun des panneaux : colonne à droite sur dégradé sombre, titre puis contenu. */
@Composable
fun PanelFrame(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier.fillMaxSize()) {
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(560.dp)
                .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.94f))))
                .padding(start = 28.dp, end = 40.dp, top = 40.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            content()
        }
    }
}

/** Place le focus sur [requester] à l'ouverture du panneau (ou au changement de [key]), sans jamais le redemander ensuite. */
@Composable
private fun RequestFocusOnce(requester: FocusRequester, key: Any? = Unit) {
    LaunchedEffect(key) { requester.requestFocusWhenReady() }
}

@Composable
private fun OptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    leading: (@Composable BoxScope.() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    favorite: Boolean = false,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        leadingContent = leading,
        headlineContent = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = if (trailing == null && !selected && !favorite) {
            null
        } else {
            {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (favorite) FavoriteBadge(size = 24.dp)
                    when {
                        trailing != null -> Text(trailing, style = MaterialTheme.typography.labelLarge, color = AppColors.TextMuted, maxLines = 1)
                        selected -> Icon(painterResource(R.drawable.ic_tayef_check), contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
            }
        },
    )
}

/** Puce d'un groupe du Direct dans la liste des chaînes du lecteur (ticket #90). */
@Composable
private fun GroupChip(label: String, selected: Boolean, onClick: () -> Unit) {
    fr.swisaif.tayef.ui.design.FilterChip(label, selected = selected, onClick = onClick)
}

/** Nom de langue localisé (« Arabe ») d'un code ISO 639 ; `null` s'il est inconnu. */
fun languageDisplayName(tag: String?): String? {
    val primary = ArabicTrackPolicy.primaryLanguage(tag) ?: return null
    val code = if (primary == "ara") "ar" else primary
    val locale = Locale(code)
    val name = locale.getDisplayLanguage(Locale.getDefault())
    if (name.isBlank() || name.equals(code, ignoreCase = true)) return null
    return name.replaceFirstChar { it.titlecase(Locale.getDefault()) }
}

@Composable
private fun trackText(option: TrackOption, ordinal: Int, withAudioDetail: Boolean): String {
    val base = languageDisplayName(option.language)
        ?: option.label?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.player_track_unknown, ordinal)
    val detail = if (withAudioDetail) TrackLabels.audioDetail(option.mimeType, option.channelCount) else null
    return listOfNotNull(base, detail).joinToString(" · ")
}

/**
 * Panneau « Audio et sous-titres » : deux colonnes (Audio | Sous-titres), pistes réelles uniquement, arabe en tête,
 * « Désactivés », et l'entrée « Autres réglages ».
 */
@Composable
fun AudioSubtitlesPanel(
    audio: List<TrackEntry>,
    subtitles: List<TrackEntry>,
    subtitlesEnabled: Boolean,
    onSelectAudio: (TrackEntry) -> Unit,
    onSelectSubtitle: (TrackEntry) -> Unit,
    onDisableSubtitles: () -> Unit,
    onOpenSettings: () -> Unit,
    /** Ticket #94 : choisir un fichier SRT ou VTT ; `null` = pas de sélecteur de fichiers ou contenu sans identité. */
    onAddSubtitleFile: (() -> Unit)? = null,
    /** Ticket #94 : retirer le fichier ajouté à ce contenu ; `null` = aucun fichier ajouté. */
    onRemoveSubtitleFile: (() -> Unit)? = null,
) {
    val firstFocus = remember { FocusRequester() }
    RequestFocusOnce(firstFocus)
    val orderedSubtitles = subtitles.sortedBy { if (ArabicTrackPolicy.isArabic(it.option.language, it.option.label)) 0 else 1 }

    PanelFrame(stringResource(R.string.player_audio_subtitles)) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.audio), style = MaterialTheme.typography.titleMedium, color = AppColors.Marquee)
                if (audio.isEmpty()) {
                    Text(stringResource(R.string.player_no_audio_tracks), style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted)
                } else {
                    val start = audio.indexOfFirst { it.option.isSelected }.coerceAtLeast(0)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(audio, key = { _, e -> e.option.id }) { index, entry ->
                            OptionRow(
                                label = trackText(entry.option, index + 1, withAudioDetail = true),
                                selected = entry.option.isSelected,
                                onClick = { onSelectAudio(entry) },
                                modifier = if (index == start) Modifier.focusRequester(firstFocus) else Modifier,
                            )
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.subtitles), style = MaterialTheme.typography.titleMedium, color = AppColors.Marquee)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item(key = "off") {
                        OptionRow(
                            label = stringResource(R.string.player_subtitles_off),
                            selected = !subtitlesEnabled || subtitles.none { it.option.isSelected },
                            onClick = onDisableSubtitles,
                            modifier = if (audio.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier,
                        )
                    }
                    itemsIndexed(orderedSubtitles, key = { _, e -> e.option.id }) { index, entry ->
                        OptionRow(
                            label = trackText(entry.option, index + 1, withAudioDetail = false),
                            selected = subtitlesEnabled && entry.option.isSelected,
                            onClick = { onSelectSubtitle(entry) },
                        )
                    }
                    if (subtitles.isEmpty()) {
                        item(key = "none") {
                            Text(
                                stringResource(R.string.player_no_subtitle_tracks),
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppColors.TextMuted,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                    if (onAddSubtitleFile != null) {
                        item(key = "add_file") {
                            OptionRow(stringResource(R.string.player_subtitle_file_add), false, onAddSubtitleFile, trailing = "›")
                        }
                    }
                    if (onRemoveSubtitleFile != null) {
                        item(key = "remove_file") {
                            OptionRow(stringResource(R.string.player_subtitle_file_remove), false, onRemoveSubtitleFile)
                        }
                    }
                }
            }
        }
        OptionRow(
            label = stringResource(R.string.player_more_settings),
            selected = false,
            onClick = onOpenSettings,
            trailing = "›",
        )
    }
}

/** Libellé d'une vitesse (« 1,25× »). */
fun speedLabel(speed: Float): String {
    if (speed == speed.toInt().toFloat()) return "${speed.toInt()}×"
    val number = String.format(Locale.FRANCE, "%.2f", speed).trimEnd('0').trimEnd(',')
    return "$number×"
}

@Composable
fun aspectLabel(mode: AspectMode): String = stringResource(
    when (mode) {
        AspectMode.AUTO -> R.string.aspect_auto
        AspectMode.FILL -> R.string.aspect_fill
        AspectMode.ZOOM -> R.string.aspect_zoom
        AspectMode.RATIO_16_9 -> R.string.aspect_16_9
        AspectMode.RATIO_4_3 -> R.string.aspect_4_3
    },
)

@Composable
fun sleepLabel(timer: SleepTimer): String = when (timer) {
    SleepTimer.OFF -> stringResource(R.string.common_off)
    SleepTimer.END_OF_ITEM -> stringResource(R.string.sleep_end_of_item)
    else -> stringResource(R.string.sleep_minutes, timer.minutes)
}

/** « 1080p · 5,2 Mb/s » : hauteur et débit annoncés par la source ; le débit est omis s'il est inconnu. */
@Composable
private fun qualityLevelLabel(level: QualityLevel): String {
    val resolution = QualityLabels.resolution(level.height).orEmpty()
    val megabits = QualityLabels.megabitsPerSecond(level.maxBitrate) ?: return resolution
    return stringResource(R.string.quality_level_bitrate, resolution, megabits)
}

/** Panneau « Autres réglages » : vitesse, format d'image, qualité, style des sous-titres, épisodes, favori, informations, minuteur. */
@Composable
fun SettingsPanel(
    page: SettingsPage,
    prefs: PlayerPrefs,
    sleep: SleepTimer,
    isSeries: Boolean,
    isLive: Boolean,
    qualityLevels: List<QualityLevel>,
    qualityHeight: Int?,
    playingHeight: Int,
    onQuality: (QualityLevel?) -> Unit,
    isFavorite: Boolean,
    canFavorite: Boolean,
    onOpenPage: (SettingsPage) -> Unit,
    onSpeed: (Float) -> Unit,
    onAspect: (AspectMode) -> Unit,
    onSubtitleStyle: (SubtitleStyle) -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onSleep: (SleepTimer) -> Unit,
    episodesContent: @Composable () -> Unit,
    infoContent: @Composable () -> Unit,
    /** Ticket #91 : « Infos du flux » (données annoncées par Media3) ; vide = ligne absente. */
    streamContent: (@Composable () -> Unit)? = null,
) {
    val firstFocus = remember { FocusRequester() }
    RequestFocusOnce(firstFocus, page)
    val resolvedQuality = if (QualityPolicy.isChoiceAvailable(qualityLevels)) QualityPolicy.resolve(qualityLevels, qualityHeight) else null

    // Retour d'une sous-page : le focus revient sur la ligne du menu qui l'avait ouverte (sinon sur la première).
    var lastOpened by remember { mutableStateOf<SettingsPage?>(null) }
    val hubRows = buildList {
        if (!isLive) add(SettingsPage.SPEED)
        add(SettingsPage.ASPECT)
        if (QualityPolicy.isChoiceAvailable(qualityLevels)) add(SettingsPage.QUALITY)
        add(SettingsPage.SUBTITLE_STYLE)
        if (isSeries) add(SettingsPage.EPISODES)
        add(SettingsPage.INFO)
        if (streamContent != null) add(SettingsPage.STREAM)
        add(SettingsPage.SLEEP)
    }
    val hubAnchor = lastOpened?.takeIf { it in hubRows } ?: hubRows.first()
    fun hubFocus(row: SettingsPage): Modifier = if (hubAnchor == row) Modifier.focusRequester(firstFocus) else Modifier
    val openPage: (SettingsPage) -> Unit = {
        lastOpened = it
        onOpenPage(it)
    }

    when (page) {
        SettingsPage.HUB -> PanelFrame(stringResource(R.string.player_more_settings)) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!isLive) {
                    OptionRow(
                        stringResource(R.string.player_setting_speed), false, { openPage(SettingsPage.SPEED) },
                        hubFocus(SettingsPage.SPEED), trailing = speedLabel(prefs.speed),
                    )
                }
                OptionRow(
                    stringResource(R.string.player_setting_aspect), false, { openPage(SettingsPage.ASPECT) },
                    hubFocus(SettingsPage.ASPECT), trailing = aspectLabel(prefs.aspect),
                )
                if (QualityPolicy.isChoiceAvailable(qualityLevels)) {
                    OptionRow(
                        stringResource(R.string.player_setting_quality), false, { openPage(SettingsPage.QUALITY) },
                        hubFocus(SettingsPage.QUALITY),
                        trailing = resolvedQuality?.let { QualityLabels.resolution(it.height) } ?: stringResource(R.string.quality_auto),
                    )
                }
                OptionRow(
                    stringResource(R.string.player_setting_subtitle_style), false, { openPage(SettingsPage.SUBTITLE_STYLE) },
                    hubFocus(SettingsPage.SUBTITLE_STYLE), trailing = "›",
                )
                if (isSeries) {
                    OptionRow(
                        stringResource(R.string.player_setting_episodes), false, { openPage(SettingsPage.EPISODES) },
                        hubFocus(SettingsPage.EPISODES), trailing = "›",
                    )
                    OptionRow(
                        stringResource(R.string.player_setting_autoplay), false, onToggleAutoplay,
                        trailing = stringResource(if (prefs.autoplayNext) R.string.common_on else R.string.common_off),
                    )
                }
                if (canFavorite) {
                    OptionRow(
                        stringResource(if (isFavorite) R.string.player_setting_favorite_remove else R.string.action_favorite),
                        false, onToggleFavorite,
                    )
                }
                OptionRow(stringResource(R.string.player_setting_info), false, { openPage(SettingsPage.INFO) }, hubFocus(SettingsPage.INFO), trailing = "›")
                if (streamContent != null) {
                    OptionRow(
                        stringResource(R.string.player_setting_stream), false, { openPage(SettingsPage.STREAM) },
                        hubFocus(SettingsPage.STREAM), trailing = "›",
                    )
                }
                OptionRow(
                    stringResource(R.string.player_setting_sleep), false, { openPage(SettingsPage.SLEEP) },
                    hubFocus(SettingsPage.SLEEP), trailing = sleepLabel(sleep),
                )
            }
        }

        SettingsPage.SPEED -> PanelFrame(stringResource(R.string.player_setting_speed)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PlayerPrefs.SPEEDS.forEach { speed ->
                    OptionRow(
                        speedLabel(speed), prefs.speed == speed, { onSpeed(speed) },
                        if (prefs.speed == speed) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
            }
        }

        SettingsPage.ASPECT -> PanelFrame(stringResource(R.string.player_setting_aspect)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AspectMode.entries.forEach { mode ->
                    OptionRow(
                        aspectLabel(mode), prefs.aspect == mode, { onAspect(mode) },
                        if (prefs.aspect == mode) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
            }
        }

        SettingsPage.QUALITY -> PanelFrame(stringResource(R.string.player_setting_quality)) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val autoSelected = resolvedQuality == null
                val playing = if (autoSelected) QualityLabels.resolution(playingHeight) else null
                OptionRow(
                    label = if (playing != null) stringResource(R.string.quality_auto_playing, playing) else stringResource(R.string.quality_auto),
                    selected = autoSelected,
                    onClick = { onQuality(null) },
                    modifier = if (autoSelected) Modifier.focusRequester(firstFocus) else Modifier,
                )
                qualityLevels.forEach { level ->
                    val chosen = level == resolvedQuality
                    OptionRow(
                        label = qualityLevelLabel(level),
                        selected = chosen,
                        onClick = { onQuality(level) },
                        modifier = if (chosen) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
            }
        }

        SettingsPage.SUBTITLE_STYLE -> PanelFrame(stringResource(R.string.player_setting_subtitle_style)) {
            SubtitleStyleEditor(prefs.subtitleStyle, onSubtitleStyle, firstFocus)
        }

        SettingsPage.EPISODES -> PanelFrame(stringResource(R.string.player_setting_episodes)) { episodesContent() }

        SettingsPage.INFO -> PanelFrame(stringResource(R.string.player_setting_info)) { infoContent() }

        SettingsPage.STREAM -> PanelFrame(stringResource(R.string.player_setting_stream)) { streamContent?.invoke() }

        SettingsPage.SLEEP -> PanelFrame(stringResource(R.string.player_setting_sleep)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SleepTimer.entries.filter { it != SleepTimer.END_OF_ITEM || !isLive }.forEach { option ->
                    OptionRow(
                        sleepLabel(option), sleep == option, { onSleep(option) },
                        if (sleep == option) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
            }
        }
    }
}

private inline fun <reified E : Enum<E>> E.next(): E {
    val all = enumValues<E>()
    return all[(ordinal + 1) % all.size]
}

/** Style des sous-titres : taille, couleur, fond, contour, position ; OK fait défiler les valeurs, aperçu en direct. */
@Composable
private fun SubtitleStyleEditor(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit, firstFocus: FocusRequester) {
    SubtitlePreview(style)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OptionRow(
            stringResource(R.string.subtitle_style_size), false, { onChange(style.copy(size = style.size.next())) },
            Modifier.focusRequester(firstFocus), trailing = sizeLabel(style.size),
        )
        OptionRow(
            stringResource(R.string.subtitle_style_color), false, { onChange(style.copy(color = style.color.next())) },
            trailing = colorLabel(style.color),
        )
        OptionRow(
            stringResource(R.string.subtitle_style_background), false, { onChange(style.copy(background = style.background.next())) },
            trailing = backgroundLabel(style.background),
        )
        OptionRow(
            stringResource(R.string.subtitle_style_edge), false, { onChange(style.copy(edge = style.edge.next())) },
            trailing = edgeLabel(style.edge),
        )
        OptionRow(
            stringResource(R.string.subtitle_style_position), false, { onChange(style.copy(position = style.position.next())) },
            trailing = positionLabel(style.position),
        )
    }
}

@Composable
private fun sizeLabel(v: SubtitleSize) = stringResource(
    when (v) {
        SubtitleSize.SMALL -> R.string.subtitle_size_small
        SubtitleSize.MEDIUM -> R.string.subtitle_size_medium
        SubtitleSize.LARGE -> R.string.subtitle_size_large
        SubtitleSize.EXTRA_LARGE -> R.string.subtitle_size_extra_large
    },
)

@Composable
private fun colorLabel(v: SubtitleColor) = stringResource(
    when (v) {
        SubtitleColor.WHITE -> R.string.subtitle_color_white
        SubtitleColor.YELLOW -> R.string.subtitle_color_yellow
        SubtitleColor.TURQUOISE -> R.string.subtitle_color_turquoise
    },
)

@Composable
private fun backgroundLabel(v: SubtitleBackground) = stringResource(
    when (v) {
        SubtitleBackground.NONE -> R.string.subtitle_background_none
        SubtitleBackground.SEMI -> R.string.subtitle_background_semi
        SubtitleBackground.SOLID -> R.string.subtitle_background_solid
    },
)

@Composable
private fun edgeLabel(v: SubtitleEdge) = stringResource(
    when (v) {
        SubtitleEdge.NONE -> R.string.subtitle_edge_none
        SubtitleEdge.OUTLINE -> R.string.subtitle_edge_outline
        SubtitleEdge.SHADOW -> R.string.subtitle_edge_shadow
    },
)

@Composable
private fun positionLabel(v: SubtitlePosition) = stringResource(
    when (v) {
        SubtitlePosition.LOW -> R.string.subtitle_position_low
        SubtitlePosition.MEDIUM -> R.string.subtitle_position_medium
        SubtitlePosition.HIGH -> R.string.subtitle_position_high
    },
)

/** Aperçu approximatif du style choisi (le rendu réel est celui du lecteur). */
@Composable
private fun SubtitlePreview(style: SubtitleStyle) {
    val shadow = when (style.edge) {
        SubtitleEdge.NONE -> null
        SubtitleEdge.OUTLINE -> Shadow(Color.Black, Offset.Zero, 6f)
        SubtitleEdge.SHADOW -> Shadow(Color.Black, Offset(3f, 3f), 3f)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(110.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF3A4458)),
        contentAlignment = when (style.position) {
            SubtitlePosition.LOW -> Alignment.BottomCenter
            SubtitlePosition.MEDIUM -> Alignment.Center
            SubtitlePosition.HIGH -> Alignment.TopCenter
        },
    ) {
        Text(
            stringResource(R.string.subtitle_style_preview),
            modifier = Modifier.padding(10.dp),
            style = TextStyle(
                fontSize = (20f * style.size.fraction / SubtitleSize.MEDIUM.fraction).sp,
                color = Color(style.color.argb.toInt()),
                background = Color(style.background.argb.toInt()),
                shadow = shadow,
            ),
        )
    }
}

/** Épisodes de la série en cours : sélecteur de saison puis liste de la saison choisie, avec l'état de visionnage. */
@Composable
fun EpisodesPage(
    items: List<PlayItem>,
    currentIndex: Int,
    records: Map<ProgressKey, ProgressRecord>,
    policy: WatchedPolicy,
    onSelect: (Int) -> Unit,
) {
    val seasons = remember(items) { items.mapNotNull { it.progress?.season }.distinct().sorted() }
    val currentSeason = items.getOrNull(currentIndex)?.progress?.season ?: seasons.firstOrNull()
    var season by remember { mutableIntStateOf(currentSeason ?: 1) }
    val rows = remember(items, season) { items.withIndex().filter { it.value.progress?.season == season } }
    val currentFocus = remember { FocusRequester() }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = rows.indexOfFirst { it.index == currentIndex }.coerceAtLeast(0).let { (it - 2).coerceAtLeast(0) },
    )
    RequestFocusOnce(currentFocus, season)

    if (seasons.size > 1) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            seasons.forEach { number ->
                ListItem(
                    selected = number == season,
                    onClick = { season = number },
                    modifier = Modifier.weight(1f),
                    headlineContent = { Text(stringResource(R.string.player_episodes_season, number), maxLines = 1) },
                )
            }
        }
    }
    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(rows, key = { _, row -> row.index }) { _, row ->
            val target = row.value.progress
            val record = target?.let { records[it.key] }
            val indicator: WatchIndicator? = indicatorFor(record, policy)
            OptionRow(
                label = row.value.title,
                selected = row.index == currentIndex,
                onClick = { onSelect(row.index) },
                modifier = if (row.index == currentIndex) Modifier.focusRequester(currentFocus) else Modifier,
                leading = {
                    Text(
                        stringResource(R.string.player_season_episode_short, target?.season ?: 0, target?.episode ?: 0),
                        style = MaterialTheme.typography.labelLarge,
                        color = AppColors.TextMuted,
                    )
                },
                trailing = when (indicator?.status) {
                    WatchStatus.WATCHED -> "✓"
                    WatchStatus.STARTED -> formatDuration(indicator.positionMs)
                    else -> null
                },
            )
        }
    }
}

/** Fiche d'infos : uniquement des données reçues de la source ; en LIVE, programme en cours et suivant si l'EPG existe. */
@Composable
fun InfoPage(info: PlayInfo?, epg: List<EpgEntry>?, isLive: Boolean) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        var shown = false
        if (isLive) {
            val now = System.currentTimeMillis()
            val current = epg?.firstOrNull { it.isNow(now) }
            val next = epg?.firstOrNull { it.start >= (current?.end ?: now) }
            when {
                epg == null || (current == null && next == null) ->
                    Text(stringResource(R.string.player_info_epg_unavailable), style = MaterialTheme.typography.bodyLarge, color = AppColors.TextMuted)
                else -> {
                    current?.let {
                        shown = true
                        InfoBlock(stringResource(R.string.player_info_now), "${formatTime(it.start)} – ${formatTime(it.end)}  ${it.title}", it.description)
                    }
                    next?.let {
                        shown = true
                        InfoBlock(stringResource(R.string.player_info_next), "${formatTime(it.start)}  ${it.title}", it.description)
                    }
                }
            }
        } else {
            info?.plot?.let { shown = true; Text(it, style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.9f)) }
            info?.genre?.let { shown = true; InfoLine(stringResource(R.string.info_genre), it) }
            info?.cast?.let { shown = true; InfoLine(stringResource(R.string.info_cast), it) }
            info?.duration?.let { shown = true; InfoLine(stringResource(R.string.info_duration), it) }
            info?.rating?.let { shown = true; InfoLine(stringResource(R.string.info_rating), it) }
            info?.year?.let { shown = true; InfoLine(stringResource(R.string.info_year), it) }
            if (!shown) {
                Text(stringResource(R.string.player_info_none), style = MaterialTheme.typography.bodyLarge, color = AppColors.TextMuted)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun InfoBlock(label: String, headline: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = AppColors.Marquee)
        Text(headline, style = MaterialTheme.typography.titleMedium, color = Color.White)
        if (description.isNotBlank()) {
            Text(description, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.75f))
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted, modifier = Modifier.width(88.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = Color.White, modifier = Modifier.weight(1f))
    }
}

/**
 * Liste rapide des chaînes (OK ou ◀ en LIVE) avec « Dernière chaîne » en tête quand elle existe. OK sur une chaîne la
 * lance ; un appui long ouvre le menu « Ajouter aux favoris » ou « Retirer des favoris » / « Annuler » : la lecture continue
 * derrière et rien n'est lancé tant que le menu est ouvert. Le menu fermé, le focus revient sur la chaîne d'origine.
 */
@Composable
fun ChannelListPanel(
    items: List<PlayItem>,
    currentIndex: Int,
    lastIndex: Int?,
    favoriteKeys: Set<FavoriteKey> = emptySet(),
    onSetFavorite: (FavoriteItem, Boolean) -> Unit = { _, _ -> },
    /**
     * Ticket #90 : groupes du Direct proposés au-dessus de la liste (vide = pas de choix de groupe). [browsedGroup] `null` =
     * la liste en cours ([items]) ; sinon [groupItems] (`null` pendant la lecture locale) et [onSelectInGroup].
     */
    groups: List<GroupId> = emptyList(),
    browsedGroup: GroupId? = null,
    groupItems: List<PlayItem>? = null,
    onBrowseGroup: (GroupId?) -> Unit = {},
    onSelectInGroup: (Int) -> Unit = {},
    onSelect: (Int) -> Unit,
) {
    val currentFocus = remember { FocusRequester() }
    RequestFocusOnce(currentFocus, browsedGroup to (groupItems != null))
    val playingId = items.getOrNull(currentIndex)?.liveStreamId
    // Liste affichée : celle en cours, ou les chaînes du groupe parcouru ; la chaîne en cours y garde le focus si elle y est.
    val shown = if (browsedGroup == null) items else groupItems.orEmpty()
    val shownCurrent = if (browsedGroup == null) currentIndex else shown.indexOfFirst { it.liveStreamId == playingId }.takeIf { it >= 0 } ?: 0
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentIndex - 3).coerceAtLeast(0))
    LaunchedEffect(browsedGroup, groupItems != null) { listState.scrollToItem((shownCurrent - 3).coerceAtLeast(0)) }
    val menu = remember { ContentMenuState() }
    val originFocus = remember { FocusRequester() }
    var originIndex by remember { mutableIntStateOf(-1) }
    var menuClosed by remember { mutableIntStateOf(0) }
    LaunchedEffect(menuClosed) {
        if (menuClosed > 0) originFocus.requestFocusWhenReady()
    }
    fun isFavorite(item: PlayItem): Boolean = item.favorite?.favoriteKey?.let { it in favoriteKeys } == true
    fun openMenu(index: Int) {
        val favorite = shown.getOrNull(index)?.favorite ?: return
        if (menu.open(ContentMenuTarget(favorite = favorite))) originIndex = index
    }

    PanelFrame(stringResource(R.string.player_live_channels)) {
        if (groups.isNotEmpty()) {
            // Groupes du Direct (mêmes groupes que le catalogue) : ◀ ▶ pour choisir, la lecture continue derrière.
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item(key = "current") {
                    GroupChip(stringResource(R.string.player_channels_current_list), browsedGroup == null) { onBrowseGroup(null) }
                }
                items(groups, key = { it.key }) { group ->
                    GroupChip(stringResource(groupLabelRes(group)), browsedGroup == group) { onBrowseGroup(group) }
                }
            }
        }
        if (browsedGroup == null && lastIndex != null && lastIndex in items.indices && lastIndex != currentIndex) {
            OptionRow(
                label = stringResource(R.string.player_channel_last),
                selected = false,
                onClick = { onSelect(lastIndex) },
                trailing = items[lastIndex].title,
            )
        }
        if (browsedGroup != null && groupItems == null) {
            Text(stringResource(R.string.loading), style = MaterialTheme.typography.bodyMedium, color = AppColors.TextMuted)
        }
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(shown, key = { index, _ -> "${browsedGroup?.key}:$index" }) { index, item ->
                OptionRow(
                    label = stringResource(R.string.player_live_title, item.number ?: (index + 1), item.title),
                    selected = if (browsedGroup == null) index == currentIndex else item.liveStreamId == playingId,
                    onClick = { if (browsedGroup == null) onSelect(index) else onSelectInGroup(index) },
                    onLongClick = if (item.favorite != null) ({ openMenu(index) }) else null,
                    favorite = isFavorite(item),
                    modifier = Modifier
                        .then(if (index == shownCurrent) Modifier.focusRequester(currentFocus) else Modifier)
                        .then(if (index == originIndex) Modifier.focusRequester(originFocus) else Modifier),
                )
            }
        }
    }

    ContentContextMenu(
        state = menu,
        favoriteKeys = favoriteKeys,
        onSetFavorite = onSetFavorite,
        onClosed = { _, _ -> menuClosed++ },
    )
}
