package fr.swisaif.tayef.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.catalog.DisplayTitle
import fr.swisaif.tayef.data.AppLanguage
import fr.swisaif.tayef.domain.progress.WatchStatus
import fr.swisaif.tayef.ui.common.FavoriteBadge
import fr.swisaif.tayef.ui.common.RemoteImage
import fr.swisaif.tayef.ui.common.WatchIndicator
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Design
import fr.swisaif.tayef.ui.theme.TayefDesignCanvas
import fr.swisaif.tayef.ui.theme.TayefType

/** Fond des écrans refaits : dégradé diagonal du pack v3 (`tayef_bg_gradient`), puis le contenu dans le canevas de conception. */
@Composable
fun TayefScreen(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    TayefDesignCanvas {
        Box(
            modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        colors = listOf(AppColors.Night, AppColors.Night2, Color(0xFF151536)),
                    ),
                ),
            content = content,
        )
    }
}

private val FocusGlow = Glow(elevationColor = AppColors.Marquee.copy(alpha = 0.24f), elevation = 14.dp)

/** Contour de focus des jetons : 3 dp turquoise, échelle 1,055, halo ; l'état de repos garde sa propre bordure. */
@Composable
private fun focusBorder(shape: RoundedCornerShape, rest: BorderStroke?) = ClickableSurfaceDefaults.border(
    border = if (rest != null) Border(rest, shape = shape) else Border.None,
    focusedBorder = Border(BorderStroke(Design.FocusStroke, AppColors.Marquee), shape = shape),
)

/** Barre supérieure : logo hexagonal v3 et nom, puis Recherche et Réglages (textes, sans pastille au repos). */
@Composable
fun TayefTopBar(
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    searchModifier: Modifier = Modifier,
    settingsModifier: Modifier = Modifier,
    /** Faux sur l'écran de recherche (ou des réglages) lui-même : jamais de bouton qui ne mène nulle part. */
    showSearch: Boolean = true,
    showSettings: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = Design.SafeH, end = Design.SafeH, top = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_tayef_logo),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier.size(52.dp),
        )
        Spacer(Modifier.width(22.dp))
        Text(stringResource(R.string.app_name), style = TayefType.Headline.copy(fontSize = 36.sp), color = AppColors.Text)
        Spacer(Modifier.weight(1f))
        if (showSearch) {
            TopBarAction(R.drawable.ic_tayef_search, stringResource(R.string.nav_search), onSearch, searchModifier)
            Spacer(Modifier.width(40.dp))
        }
        if (showSettings) {
            TopBarAction(R.drawable.ic_tayef_settings, stringResource(R.string.nav_settings), onSettings, settingsModifier)
        }
        Spacer(Modifier.width(32.dp))
        LanguageSwitch()
    }
}

/**
 * Bascule « FR | العربية » de l'en-tête (ticket #3) : accessible partout sans passer par les réglages, à la télécommande
 * (Gauche / Droite, OK). La langue affichée est mise en évidence (fond turquoise, texte sombre) ; le focus garde le
 * contour turquoise commun. Chaque libellé est écrit dans sa propre langue.
 */
@Composable
fun LanguageSwitch(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val current = AppLanguage.displayed(context)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        LanguageChip(stringResource(R.string.language_fr), stringResource(R.string.language_fr_description), current == AppLanguage.FRENCH) {
            AppLanguage.apply(context, AppLanguage.FRENCH)
        }
        Text("|", style = TayefType.Body, color = AppColors.TextDim, modifier = Modifier.padding(horizontal = 8.dp))
        LanguageChip(stringResource(R.string.language_ar), stringResource(R.string.language_ar_description), current == AppLanguage.ARABIC) {
            AppLanguage.apply(context, AppLanguage.ARABIC)
        }
    }
}

@Composable
private fun LanguageChip(label: String, description: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Design.RadiusMedium)
    Surface(
        onClick = onClick,
        modifier = Modifier.semantics {
            contentDescription = description
            this.selected = selected
        },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) AppColors.Marquee else Color.Transparent,
            contentColor = if (selected) AppColors.OnMarquee else AppColors.TextMuted,
            focusedContainerColor = if (selected) AppColors.Marquee else AppColors.Panel,
            focusedContentColor = if (selected) AppColors.OnMarquee else AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = focusBorder(shape, null),
    ) {
        Text(label, style = TayefType.Body, maxLines = 1, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

@Composable
private fun TopBarAction(icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(Design.RadiusMedium)
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = AppColors.TextMuted,
            focusedContainerColor = AppColors.Panel,
            focusedContentColor = AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = focusBorder(shape, null),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, style = TayefType.Body, maxLines = 1)
        }
    }
}

/** Fil d'Ariane `Films / Science-fiction` (informatif, non focalisable). */
@Composable
fun Breadcrumb(parts: List<String>, modifier: Modifier = Modifier) {
    Text(
        parts.joinToString("  /  "),
        modifier = modifier.padding(horizontal = Design.SafeH),
        style = TayefType.Body,
        color = AppColors.TextDim,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Tuile de section de l'Accueil : 541 × 236, bordure de la couleur de la section, icône à l'extrémité. */
@Composable
fun SectionTile(
    title: String,
    subtitle: String,
    accent: Color,
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    images: List<String> = emptyList(),
    logos: Boolean = false,
) {
    val shape = RoundedCornerShape(Design.RadiusLarge)
    Surface(
        onClick = onClick,
        modifier = modifier.width(Design.TileWidth).height(Design.TileHeight),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = AppColors.Panel,
            contentColor = AppColors.Text,
            focusedContainerColor = AppColors.PanelHigh,
            focusedContentColor = AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = Design.FocusScale),
        // Seule la tuile focalisée porte le contour turquoise ; au repos, un liseré neutre.
        border = focusBorder(shape, BorderStroke(1.dp, AppColors.Outline)),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = FocusGlow),
    ) {
        Box(Modifier.fillMaxSize()) {
            TileArtwork(images = images, logos = logos)
            Box(Modifier.fillMaxSize().padding(start = 39.dp, end = 38.dp)) {
                Column(Modifier.align(Alignment.CenterStart).padding(top = 6.dp)) {
                    Text(title, style = TayefType.TileTitle, color = AppColors.Text, maxLines = 1)
                    Spacer(Modifier.height(6.dp))
                    Text(subtitle, style = TayefType.Body, color = AppColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (images.isEmpty()) {
                    Icon(
                        painterResource(icon),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 50.dp).size(71.dp),
                    )
                }
            }
        }
    }
}

/**
 * Fond d'une tuile de l'Accueil, sur toute sa surface : illustration locale (toujours dessous : repli si rien n'est
 * choisi, si une image échoue ou tarde), puis les images de la source côté « fin » — affiches 2:3 sur toute la hauteur
 * (jamais étirées), ou logos de chaînes à taille modeste (jamais agrandis au point d'être flous) — et enfin un dégradé
 * sombre côté « début » pour la lisibilité du texte blanc cassé. Respecte le sens de lecture (RTL).
 */
@Composable
private fun TileArtwork(images: List<String>, logos: Boolean) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(Modifier.fillMaxSize()) {
        Image(
            painterResource(R.drawable.tayef_placeholder_backdrop),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (images.isNotEmpty()) {
            if (logos) {
                Row(
                    Modifier.align(Alignment.CenterEnd).padding(end = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    images.forEach { url ->
                        AsyncImage(
                            model = url,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(TileLogoSize).clip(RoundedCornerShape(12.dp))
                                .background(AppColors.Night.copy(alpha = 0.55f)).padding(10.dp),
                        )
                    }
                }
            } else {
                Row(Modifier.align(Alignment.CenterEnd).fillMaxHeight()) {
                    images.forEach { url ->
                        AsyncImage(
                            model = url,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxHeight().aspectRatio(2f / 3f),
                        )
                    }
                }
            }
        }
        val scrim = listOf(AppColors.Night.copy(alpha = 0.96f), AppColors.Night.copy(alpha = 0.78f), Color.Transparent)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(if (rtl) scrim.reversed() else scrim)))
    }
}

private val TileLogoSize = 96.dp

/**
 * Carte de contenu 247 × 371 : visuel de la source (repli : initiales), puis zone de texte (titre, méta) et, pour un
 * contenu commencé, barre de progression ; coche pour un contenu vu ; repère `ST AR` seulement si la source l'annonce.
 */
@Composable
fun ContentCard(
    title: String,
    image: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    meta: String? = null,
    indicator: WatchIndicator? = null,
    isFavorite: Boolean = false,
    arabicSubtitles: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onFocused: () -> Unit = {},
) {
    val shape = RoundedCornerShape(Design.RadiusLarge)
    var focused by remember { mutableStateOf(false) }
    // Ticket #9 : préfixes techniques reconnus retirés à l'affichage seulement, rendus en badges en tête de la ligne méta.
    val display = remember(title) { DisplayTitle.of(title) }
    val metaLine = listOfNotNull(display.badges.joinToString(" · ").ifEmpty { null }, meta).joinToString(" • ").ifEmpty { null }
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier
            .width(Design.CardWidth)
            .height(Design.CardHeight)
            .onFocusChanged {
                focused = it.hasFocus
                if (it.hasFocus) onFocused()
            },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = AppColors.CardTextArea,
            contentColor = AppColors.Text,
            focusedContainerColor = AppColors.PanelHigh,
            focusedContentColor = AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = Design.FocusScale),
        border = focusBorder(shape, null),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = FocusGlow),
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                RemoteImage(image, title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (arabicSubtitles) {
                    val description = stringResource(R.string.badge_subtitles_ar_description)
                    Text(
                        stringResource(R.string.badge_subtitles_ar),
                        style = TayefType.Label,
                        color = AppColors.OnMarquee,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(AppColors.Marquee)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                            .semantics { contentDescription = description },
                    )
                }
                if (isFavorite) {
                    FavoriteBadge(Modifier.align(Alignment.TopEnd).padding(10.dp), size = 36.dp)
                }
                if (indicator?.status == WatchStatus.WATCHED) {
                    val description = stringResource(R.string.watched_description)
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                            .size(34.dp)
                            .clip(RoundedCornerShape(17.dp))
                            .background(AppColors.Marquee)
                            .semantics { contentDescription = description },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_tayef_check),
                            contentDescription = null,
                            tint = AppColors.OnMarquee,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().height(Design.CardTextArea).padding(start = 16.dp, end = 16.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    display.text,
                    style = TayefType.Title.copy(fontSize = 20.sp, lineHeight = 26.sp),
                    color = AppColors.Text,
                    maxLines = 1,
                    overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                )
                if (metaLine != null) {
                    Text(metaLine, style = TayefType.Label, color = AppColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (indicator?.status == WatchStatus.STARTED) {
                val description = stringResource(R.string.resume_available_description, fr.swisaif.tayef.ui.common.formatDuration(indicator.positionMs))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(Design.ProgressHeight)
                        .clip(RoundedCornerShape(3.dp))
                        .background(AppColors.ProgressTrack)
                        .semantics { contentDescription = description },
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(indicator.fraction.coerceIn(0.04f, 1f))
                            .fillMaxHeight()
                            .background(AppColors.Marquee),
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

/**
 * Carte de catégorie ou de sous-catégorie : miniature à l'avant (affiche, ou logo pour une chaîne), titre, nombre
 * d'éléments ; repère « Local » pour un regroupement. La zone miniature est toujours réservée : tant que [imageUrl] est
 * absente, en cours de chargement ou en erreur, elle montre l'icône dossier (aucun décalage quand l'image arrive).
 * [thumbnailFit] : logo entier (LIVE) au lieu d'une affiche recadrée.
 */
@Composable
fun CategoryCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    accent: Color = AppColors.Outline,
    icon: Int = R.drawable.ic_tayef_category,
    local: Boolean = false,
    imageUrl: String? = null,
    thumbnailFit: Boolean = false,
    onFocused: () -> Unit = {},
) {
    val shape = RoundedCornerShape(Design.RadiusLarge)
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { if (it.hasFocus) onFocused() },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = AppColors.Panel,
            contentColor = AppColors.Text,
            focusedContainerColor = AppColors.PanelHigh,
            focusedContentColor = AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = Design.FocusScale),
        border = focusBorder(shape, BorderStroke(2.dp, accent)),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = FocusGlow),
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            CategoryThumbnail(
                imageUrl = imageUrl,
                icon = icon,
                fit = thumbnailFit,
                modifier = Modifier
                    .width(CategoryThumbnailWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topStart = Design.RadiusLarge, bottomStart = Design.RadiusLarge)),
            )
            Row(
                Modifier.weight(1f).padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = TayefType.Title, color = AppColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) {
                        Text(subtitle, style = TayefType.Label, color = AppColors.TextMuted, maxLines = 1)
                    }
                }
                if (local) fr.swisaif.tayef.ui.common.LocalBadge()
            }
        }
    }
}

/** Largeur de la miniature d'une carte de catégorie : 2:3 sur la hauteur de 180 de la carte (une affiche entière). */
private val CategoryThumbnailWidth = 120.dp

/**
 * Miniature d'une carte de catégorie : l'icône dossier en attendant l'image (ou si elle est cassée), puis l'image de la
 * source par-dessus. Purement décorative (aucune description). Coil dimensionne la requête sur la zone : mémoire bornée.
 */
@Composable
private fun CategoryThumbnail(imageUrl: String?, icon: Int, fit: Boolean, modifier: Modifier = Modifier) {
    var loaded by remember(imageUrl) { mutableStateOf(false) }
    Box(modifier.background(AppColors.PanelHigh), contentAlignment = Alignment.Center) {
        if (!loaded) {
            Icon(painterResource(icon), contentDescription = null, tint = AppColors.Marquee, modifier = Modifier.size(40.dp))
        }
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
                onSuccess = { loaded = true },
                modifier = Modifier.fillMaxSize().then(if (fit) Modifier.padding(14.dp) else Modifier),
            )
        }
    }
}

/** Puce de filtre ou de tri : pastille de 47 de haut ; sélectionnée : fond turquoise et texte sombre. */
@Composable
fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(percent = 50)
    Surface(
        onClick = onClick,
        modifier = modifier.height(Design.ChipHeight),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) AppColors.Marquee else AppColors.Panel,
            contentColor = if (selected) AppColors.OnMarquee else AppColors.Text,
            focusedContainerColor = if (selected) AppColors.Marquee else AppColors.PanelHigh,
            focusedContentColor = if (selected) AppColors.OnMarquee else AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = Design.FocusScale),
        border = focusBorder(shape, BorderStroke(2.dp, if (selected) AppColors.Marquee else AppColors.Outline)),
    ) {
        Box(Modifier.padding(horizontal = 26.dp), contentAlignment = Alignment.Center) {
            Text(label, style = TayefType.Body, maxLines = 1, modifier = Modifier.align(Alignment.Center))
        }
    }
}

/** Titre d'écran des maquettes (≈ 46, semi-gras) avec sous-titre facultatif. */
@Composable
fun ScreenTitle(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier.padding(horizontal = Design.SafeH)) {
        Text(title, style = TayefType.Display, color = AppColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) {
            Text(subtitle, style = TayefType.Body, color = AppColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Titre de rangée (« Continuer la lecture », ≈ 32 semi-gras). */
@Composable
fun RowTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier = modifier.padding(horizontal = Design.SafeH),
        style = TayefType.Headline,
        color = AppColors.Text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Bouton des fenêtres : primaire (turquoise, texte sombre) ou secondaire (surface relevée). */
@Composable
fun DesignButton(
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
) {
    val shape = RoundedCornerShape(Design.RadiusLarge)
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) AppColors.Marquee else AppColors.PanelHigh,
            contentColor = if (primary) AppColors.OnMarquee else AppColors.Text,
            focusedContainerColor = if (primary) AppColors.Marquee else AppColors.PanelHigh,
            focusedContentColor = if (primary) AppColors.OnMarquee else AppColors.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = Design.FocusScale),
        border = focusBorder(shape, null),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = FocusGlow),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(14.dp))
            }
            Text(label, style = TayefType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}



