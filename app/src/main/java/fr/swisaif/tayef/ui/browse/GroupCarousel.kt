package fr.swisaif.tayef.ui.browse

import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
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
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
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
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionRight -> {
                        index = if (rtl) CircularCarousel.previous(index, size) else CircularCarousel.next(index, size)
                        true
                    }
                    Key.DirectionLeft -> {
                        index = if (rtl) CircularCarousel.next(index, size) else CircularCarousel.previous(index, size)
                        true
                    }
                    // Appui court seulement : une répétition d'OK maintenu n'ouvre rien une seconde fois.
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (event.nativeKeyEvent.repeatCount == 0) onOpen(shortcuts[index].id)
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        // Plus large que l'écran : la rangée reste centrée et les voisines extrêmes ne sont que partiellement visibles.
        Row(
            modifier = Modifier.wrapContentWidth(unbounded = true),
            horizontalArrangement = Arrangement.spacedBy(CardGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularCarousel.visible(index, size).forEach { (offset, i) ->
                val shortcut = shortcuts[i]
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

@Composable
private fun GroupCard(label: String, image: String?, center: Boolean, focused: Boolean) {
    val shape = RoundedCornerShape(Design.RadiusLarge)
    val width by animateDpAsState(if (center) CenterWidth else SideWidth, tween(AnimationMs), label = "groupCardWidth")
    val height by animateDpAsState(if (center) CenterHeight else SideHeight, tween(AnimationMs), label = "groupCardHeight")
    Box(
        Modifier
            .width(width)
            .height(height)
            .alpha(if (center) 1f else 0.55f)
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

const val GROUP_CAROUSEL_TAG = "group_carousel"
private const val TAG = GROUP_CAROUSEL_TAG
private const val AnimationMs = 160
private val CenterWidth: Dp = 620.dp
private val CenterHeight: Dp = 349.dp
private val SideWidth: Dp = 360.dp
private val SideHeight: Dp = 240.dp
private val CardGap: Dp = 28.dp
