package fr.swisaif.tayef.ui

import android.media.AudioAttributes
import android.media.SoundPool
import androidx.annotation.RawRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Sample only: adapt resource package imports and route events to the existing state owner. */
@Composable
fun TayefCustomSplash(
    logoRes: Int,
    @RawRes startupSoundRes: Int,
    playStartupSound: Boolean,
    reduceMotion: Boolean,
    onFinished: () -> Unit,
) {
    val alpha = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val sweep = remember { Animatable(if (reduceMotion) 1f else -1f) }
    LaunchedEffect(Unit) {
        if (!reduceMotion) {
            alpha.animateTo(1f, tween(320))
            sweep.animateTo(1f, tween(700))
            delay(650)
        }
        onFinished()
    }
    // Play audio from an Activity-owned, lifecycle-aware helper. Do not hold SoundPool here
    // in production; this sample intentionally leaves lifecycle integration to the host.
    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(listOf(TayefColors.Midnight, Color(0xFF151536)))
        ),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painterResource(logoRes),
                contentDescription = null,
                modifier = Modifier
                    .size(220.dp)
                    .alpha(alpha.value)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        if (!reduceMotion) {
                            val center = size.width * ((sweep.value + 1f) / 2f)
                            val half = size.width * .22f
                            drawRect(
                                brush = Brush.linearGradient(
                                    colors = listOf(Color.Transparent, Color.White.copy(.58f), TayefColors.Turquoise.copy(.24f), Color.Transparent),
                                    start = Offset(center - half, 0f),
                                    end = Offset(center + half, size.height),
                                ),
                                blendMode = BlendMode.SrcAtop,
                            )
                        }
                    },
            )
            Spacer(Modifier.height(24.dp))
            Text("Tayef / طيف", color = TayefColors.TextPrimary, style = androidx.tv.material3.MaterialTheme.typography.displayLarge)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(id = fr.swisaif.tayef.R.string.splash_tagline), color = TayefColors.TextSecondary)
        }
        Text(stringResource(id = fr.swisaif.tayef.R.string.created_by), color = TayefColors.TextMuted, modifier = Modifier.align(Alignment.BottomCenter).padding(32.dp))
    }
}

/** The application must decide whether this composable is entered at all. */
data class SplashDecisionInput(
    val hasRestorableState: Boolean,
    val returnedFromBackground: Boolean,
    val explicitFullReload: Boolean,
)
fun shouldShowCustomSplash(input: SplashDecisionInput): Boolean =
    input.explicitFullReload || (!input.hasRestorableState && !input.returnedFromBackground)
