package fr.swisaif.tayef.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import fr.swisaif.tayef.data.CategoryRow
import fr.swisaif.tayef.data.initials
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.marqueeButtonColors
import kotlinx.coroutines.delay

// ------------------------------------------------------------------ Focus

/**
 * Donne le focus au premier [requesters] disponible une fois l'écran prêt.
 * Sert aussi à retrouver l'élément qu'on avait ouvert quand on revient en arrière.
 */
@Composable
fun InitialFocus(ready: Boolean, vararg requesters: FocusRequester) {
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(ready) {
        if (!ready || done) return@LaunchedEffect
        repeat(4) {
            withFrameNanos { }
            for (requester in requesters) {
                if (runCatching { requester.requestFocus() }.isSuccess) {
                    done = true
                    return@LaunchedEffect
                }
            }
        }
    }
}

// ------------------------------------------------------- États génériques

@Composable
fun Spinner(modifier: Modifier = Modifier, diameter: Dp = 44.dp, color: Color = AppColors.Marquee) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "angle",
    )
    Canvas(modifier.size(diameter)) {
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 270f,
            useCenter = false,
            style = Stroke(width = diameter.toPx() / 10f, cap = StrokeCap.Round),
        )
    }
}

@Composable
fun LoadingBox(modifier: Modifier = Modifier, text: String = "Chargement…") {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Spinner()
            Text(text, style = MaterialTheme.typography.bodyLarge, color = AppColors.TextMuted)
        }
    }
}

@Composable
fun ErrorBox(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    val retryFocus = remember { FocusRequester() }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.widthIn(max = 520.dp),
        ) {
            Text(message, style = MaterialTheme.typography.titleMedium, color = AppColors.Error, textAlign = TextAlign.Center)
            if (onRetry != null) {
                Button(onClick = onRetry, colors = marqueeButtonColors(), modifier = Modifier.focusRequester(retryFocus)) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Réessayer")
                }
                InitialFocus(true, retryFocus)
            }
        }
    }
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = AppColors.TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 520.dp),
        )
    }
}

// ------------------------------------------------------------- Éléments

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
        Text(text, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            Text(trailing, style = MaterialTheme.typography.labelLarge, color = AppColors.TextMuted)
        }
    }
}

@Composable
fun InfoChips(parts: List<String>, modifier: Modifier = Modifier) {
    if (parts.isEmpty()) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEach { part ->
            Text(
                part,
                style = MaterialTheme.typography.labelLarge,
                color = AppColors.Text,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(AppColors.PanelHigh)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
fun LiveBadge(modifier: Modifier = Modifier) {
    Text(
        "Direct",
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(AppColors.Live)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height))
            .background(Color.White.copy(alpha = 0.18f)),
    ) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(AppColors.Marquee))
    }
}

/** Image distante avec des initiales en attendant (ou si l'image est cassée). */
@Composable
fun RemoteImage(
    url: String?,
    fallbackText: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    var loaded by remember(url) { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (!loaded) {
            Box(
                Modifier.fillMaxSize().background(Brush.linearGradient(listOf(AppColors.PanelHigh, AppColors.Panel))),
                contentAlignment = Alignment.Center,
            ) {
                Text(initials(fallbackText), style = MaterialTheme.typography.titleLarge, color = AppColors.TextMuted)
            }
        }
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = contentScale,
                onSuccess = { loaded = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Affiche de film ou de série : grossit et s'entoure d'or au focus, le titre défile.
 * [indicator] : coche (regardé) ou fine barre (commencé) ; [subtitle] : date d'ajout relative, issue de la source.
 */
@Composable
fun PosterCard(
    title: String,
    image: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cardModifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isFavorite: Boolean = false,
    rating: String? = null,
    onFocused: () -> Unit = {},
    indicator: WatchIndicator? = null,
    subtitle: String? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Column(modifier) {
        Card(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = cardModifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .onFocusChanged {
                    focused = it.hasFocus
                    if (it.hasFocus) onFocused()
                },
            shape = CardDefaults.shape(shape),
            colors = CardDefaults.colors(containerColor = AppColors.Panel),
            scale = CardDefaults.scale(focusedScale = 1.08f),
            border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, AppColors.Marquee), shape = shape)),
        ) {
            Box(Modifier.fillMaxSize()) {
                RemoteImage(image, title, Modifier.fillMaxSize())
                if (rating != null) {
                    Text(
                        "★ $rating",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (isFavorite) {
                    Icon(
                        Icons.Default.Star,
                        contentDescription = "Favori",
                        tint = AppColors.Marquee,
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp),
                    )
                }
                WatchIndicatorOverlay(indicator)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            title,
            maxLines = 1,
            overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge,
            color = if (focused) AppColors.Text else AppColors.TextMuted,
            modifier = if (focused) Modifier.basicMarquee() else Modifier,
        )
        if (subtitle != null) {
            Text(
                subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 13.sp),
                color = AppColors.TextMuted,
            )
        }
    }
}

/** Vignette 16:9 avec logo de chaîne. */
@Composable
fun LogoCard(
    title: String,
    image: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cardModifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.width(168.dp)) {
        Card(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = cardModifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .onFocusChanged { focused = it.hasFocus },
            shape = CardDefaults.shape(shape),
            colors = CardDefaults.colors(containerColor = AppColors.PanelHigh),
            scale = CardDefaults.scale(focusedScale = 1.08f),
            border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, AppColors.Marquee), shape = shape)),
        ) {
            RemoteImage(image, title, Modifier.fillMaxSize().padding(14.dp), contentScale = ContentScale.Fit)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            title,
            maxLines = 1,
            overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge,
            color = if (focused) AppColors.Text else AppColors.TextMuted,
            modifier = if (focused) Modifier.basicMarquee() else Modifier,
        )
    }
}

/** Rangée horizontale titrée (recherche, favoris). */
@Composable
fun ContentRow(title: String, count: Int, content: LazyListScope.() -> Unit) {
    Column {
        SectionTitle(title, trailing = count.toString())
        LazyRow(
            modifier = Modifier.safeFocusRestorer(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
            content = content,
        )
    }
}

/**
 * Colonne de catégories : la catégorie survolée s'ouvre toute seule après un court
 * délai, pas besoin d'appuyer sur OK.
 */
@Composable
fun CategoryList(
    categories: List<CategoryRow>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    val select by rememberUpdatedState(onSelect)
    var pending by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pending) {
        val id = pending ?: return@LaunchedEffect
        delay(300)
        select(id)
    }
    val selectedIndex = categories.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIndex - 3).coerceAtLeast(0))

    LazyColumn(
        modifier = modifier.safeFocusRestorer(),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
    ) {
        itemsIndexed(categories, key = { _, category -> category.id }) { index, category ->
            ListItem(
                selected = category.id == selectedId,
                onClick = { select(category.id) },
                headlineContent = {
                    Text(
                        category.labelRes?.let { stringResource(it) } ?: category.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = if (category.isLocal) {
                    { LocalBadge() }
                } else {
                    null
                },
                modifier = Modifier
                    .then(if (index == selectedIndex && focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                    .onFocusChanged { if (it.hasFocus) pending = category.id },
            )
        }
    }
}

// ------------------------------------------------------------ Saisie texte

/** Champ texte adapté à la télécommande (le clavier s'ouvre avec OK). */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    label: String = "",
    placeholder: String = "",
    leadingIcon: ImageVector? = null,
    isPassword: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onImeAction: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label.isNotEmpty()) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = if (focused) AppColors.Marquee else AppColors.TextMuted,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium.copy(color = AppColors.Text),
            cursorBrush = SolidColor(AppColors.Marquee),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (isPassword) KeyboardType.Password else keyboardType,
                imeAction = imeAction,
            ),
            keyboardActions = KeyboardActions(onAny = { onImeAction() }),
            modifier = fieldModifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(if (focused) AppColors.PanelHigh else AppColors.Panel)
                        .border(2.dp, if (focused) AppColors.Marquee else AppColors.PanelHigh, shape)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (leadingIcon != null) {
                        Icon(leadingIcon, contentDescription = null, tint = AppColors.TextMuted, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                    }
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty()) {
                            Text(
                                placeholder,
                                style = MaterialTheme.typography.titleMedium,
                                color = AppColors.TextMuted.copy(alpha = 0.7f),
                                maxLines = 1,
                            )
                        }
                        inner()
                    }
                }
            },
        )
    }
}
