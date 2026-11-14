package fr.swisaif.tayef.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Surface

@Composable
fun TayefFocusableCard(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.055f else 1f, tween(140), label = "tayefFocus")
    Surface(
        modifier = modifier.scale(scale).focusable(interactionSource = interaction),
        shape = RoundedCornerShape(14.dp),
        colors = androidx.tv.material3.SurfaceDefaults.colors(containerColor = TayefColors.Surface),
        border = if (focused || selected) BorderStroke(3.dp, TayefColors.Turquoise) else BorderStroke(1.dp, Color(0xFF33445E)),
        glow = androidx.tv.material3.SurfaceDefaults.glow(),
    ) { Box(content = content) }
}
