package fr.swisaif.tayef.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import fr.swisaif.tayef.ui.theme.TayefColors
import fr.swisaif.tayef.ui.theme.TayefTvDimens

/** Reference component: merge with the existing TV Material stack instead of duplicating it. */
@Composable
fun TayefFocusableCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) TayefTvDimens.FocusScale else 1f, label = "tayefFocus")
    Card(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused }.scale(scale).focusable(),
        shape = CardDefaults.shape(RoundedCornerShape(12.dp)),
        border = CardDefaults.border(
            focusedBorder = BorderStroke(TayefTvDimens.FocusStroke, TayefColors.Accent),
            border = BorderStroke(1.dp, TayefColors.Outline),
        ),
        colors = CardDefaults.colors(
            containerColor = TayefColors.Surface,
            focusedContainerColor = TayefColors.SurfaceRaised,
        ),
    ) { Box(Modifier.padding(contentPadding)) { content() } }
}
