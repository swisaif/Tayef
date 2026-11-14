package fr.swisaif.tayef.ui.browse

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.catalog.CircularCarousel
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.catalog.Shortcut
import fr.swisaif.tayef.ui.common.LocalNavigationSound
import fr.swisaif.tayef.ui.common.LocalReducedMotion
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Design
import fr.swisaif.tayef.ui.theme.TayefType

/**
 * Carrousel horizontal **circulaire** des grands groupes (ticket #4) : grande carte illustrée au centre, voisines
 * partiellement visibles et atténuées. Gauche / Droite parcourent (sens inversé en arabe, RTL), la dernière carte mène à
 * la première ; OK ouvre les contenus ; Haut sort vers la barre supérieure (recherche normale du focus).
 *
 * Un **seul** élément focalisable, stable ([focusRequester]) : changer de carte ne déplace jamais le focus, il n'y a ni
 * liste infinie ni élément dupliqué ([CircularCarousel.visible]). Aucune rotation automatique, aucun effet 3D.
 */
@Composable
fun GroupCarousel(
    shortcuts: List<Shortcut>,
    current: GroupId?,
    covers: Map<GroupId, String>,
    onOpen: (GroupId) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    if (shortcuts.isEmpty()) return
    val size = shortcuts.size
    var index by remember(shortcuts) {
        mutableStateOf(shortcuts.indexOfFirst { it.id == current }.coerceAtLeast(0))
    }
    var focused by remember { mutableStateOf(false) }
    // Appui d'OK commencé sur le carrousel : seul son relâchement ouvre le groupe (un relâchement venu d'ailleurs est ignoré).
    var okPressed by remember { mutableStateOf(false) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val navigationSound = LocalNavigationSound.current
    val centerLabel = stringResource(groupLabelRes(shortcuts[index].id))

    Box(
        modifier
            .fillMaxWidth()
            .height(CenterHeight + 40.dp)
            .testTag(TAG)
            .semantics {
                contentDescription = centerLabel
                role = Role.Button
                onClick { onOpen(shortcuts[index].id); true }
            }
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                // OK s'ouvre au **relâchement** (ticket #28) : ouvrir à l'appui faisait disparaître le carrousel, et le
                // relâchement de la même touche cliquait le bouton qui recevait le focus (« Rechercher »).
                if (event.key in OkKeys) {
                    when (event.type) {
                        KeyEventType.KeyDown -> if (event.nativeKeyEvent.repeatCount == 0) okPressed = true
                        KeyEventType.KeyUp -> if (okPressed) {
                            okPressed = false
                            onOpen(shortcuts[index].id)
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionRight -> {
                        index = if (rtl) CircularCarousel.previous(index, size) else CircularCarousel.next(index, size)
                        if (size > 1) navigationSound()
                        true
                    }
                    Key.DirectionLeft -> {
                        index = if (rtl) CircularCarousel.next(index, size) else CircularCarousel.previous(index, size)
                        if (size > 1) navigationSound()
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        // Glissement court à chaque changement de carte (ticket #26) : la rangée part d'un cran dans le sens du déplacement
        // et revient au centre, pendant que la nouvelle carte centrale grandit et l'ancienne rétrécit.
        val slide = remember { Animatable(0f) }
        var previous by remember { mutableStateOf(index) }
        val step = with(LocalDensity.current) { (SideWidth + CardGap).toPx() }
        val reducedMotion = LocalReducedMotion.current
        LaunchedEffect(index) {
            // Animations réduites (ticket #14) : changement de carte immédiat, sans glissement.
            if (index == previous || size < 2 || reducedMotion) {
                previous = index
                return@LaunchedEffect
            }
            val forward = index == CircularCarousel.next(previous, size)
            previous = index
            val direction = (if (forward) 1f else -1f) * (if (rtl) -1f else 1f)
            slide.snapTo(direction * step)
            slide.animateTo(0f, tween(AnimationMs, easing = FastOutSlowInEasing))
        }
        // Plus large que l'écran : la rangée reste centrée et les voisines extrêmes ne sont que partiellement visibles.
        Row(
            modifier = Modifier.wrapContentWidth(unbounded = true).graphicsLayer { translationX = slide.value },
            horizontalArrangement = Arrangement.spacedBy(CardGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularCarousel.visible(index, size).forEach { (offset, i) ->
                val shortcut = shortcuts[i]
                // Clé = la carte elle-même (pas sa place) : sa taille s'anime quand elle arrive au centre ou le quitte.
                key(shortcut.id) {
                    GroupCard(
                        label = stringResource(groupLabelRes(shortcut.id)),
                        image = covers[shortcut.id],
                        center = offset == 0,
                        focused = focused && offset == 0,
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupCard(label: String, image: String?, center: Boolean, focused: Boolean) {
    val shape = RoundedCornerShape(Design.RadiusLarge)
    val duration = if (LocalReducedMotion.current) 0 else AnimationMs
    val spec = tween<Dp>(duration, easing = FastOutSlowInEasing)
    val width by animateDpAsState(if (center) CenterWidth else SideWidth, spec, label = "groupCardWidth")
    val height by animateDpAsState(if (center) CenterHeight else SideHeight, spec, label = "groupCardHeight")
    val alpha by animateFloatAsState(if (center) 1f else 0.6f, tween(duration), label = "groupCardAlpha")
    Box(
        Modifier
            .width(width)
            .height(height)
            .alpha(alpha)
            .clip(shape)
            .background(AppColors.Panel)
            .border(
                if (focused) BorderStroke(Design.FocusStroke, AppColors.Marquee) else BorderStroke(1.dp, AppColors.Outline),
                shape,
            ),
    ) {
        Image(
            painterResource(R.drawable.tayef_placeholder_backdrop),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (image != null) {
            AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color.Transparent, AppColors.Night.copy(alpha = 0.55f), AppColors.Night.copy(alpha = 0.95f))),
            ),
        )
        Text(
            label,
            style = if (center) TayefType.TileTitle else TayefType.Title,
            color = AppColors.Text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 28.dp, vertical = 22.dp),
        )
    }
}

private val OkKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

const val GROUP_CAROUSEL_TAG = "group_carousel"
private const val TAG = GROUP_CAROUSEL_TAG
// Ticket #26 : cartes agrandies, carte centrale nettement plus grande (16:9), animation courte. Les animations Compose
// suivent l'échelle d'animation du système : « Supprimer les animations » les rend instantanées.
private const val AnimationMs = 220
private val CenterWidth: Dp = 800.dp
private val CenterHeight: Dp = 450.dp
private val SideWidth: Dp = 440.dp
private val SideHeight: Dp = 264.dp
private val CardGap: Dp = 32.dp
