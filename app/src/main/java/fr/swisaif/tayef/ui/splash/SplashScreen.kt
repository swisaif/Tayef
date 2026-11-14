package fr.swisaif.tayef.ui.splash

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.splash.SplashFrame
import fr.swisaif.tayef.domain.splash.SplashTimeline
import fr.swisaif.tayef.domain.splash.SplashTypography
import fr.swisaif.tayef.domain.splash.StartupCoordinator
import fr.swisaif.tayef.domain.splash.SweepGeometry
import fr.swisaif.tayef.ui.theme.AppColors
import fr.swisaif.tayef.ui.theme.Dimens
import kotlin.math.cos
import kotlin.math.sin

private val LogoSize = 176.dp
private val GlowSize = 440.dp
private const val SweepTiltRadians = 0.35f

/**
 * Introduction animée (≈ 2 s), jouée une seule fois : pilote l'horloge de l'animation et démarre le son au premier
 * instant visible, pour que le reflet (0,2 s à 0,9 s) suive la montée du son. Ne bloque rien : le chargement des
 * données se fait en parallèle et l'introduction ne dure jamais plus que [SplashTimeline.TOTAL_MS].
 *
 * OK passe l'introduction (après [SplashTimeline.SKIP_GUARD_MS]) ; Retour est géré par l'hôte.
 */
@Composable
fun SplashIntro(coordinator: StartupCoordinator, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val reducedMotion = remember { isReducedMotion(context) }
    val elapsedMs = remember { mutableFloatStateOf(0f) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
    LaunchedEffect(Unit) {
        coordinator.awaitSoundReady(SplashTimeline.SOUND_READY_TIMEOUT_MS)
        val startNanos = withFrameNanos { now ->
            coordinator.startPlayback()
            now
        }
        while (elapsedMs.floatValue < SplashTimeline.TOTAL_MS) {
            elapsedMs.floatValue = withFrameNanos { now -> (now - startNanos) / NANOS_PER_MS }
        }
        coordinator.finishIntro()
    }

    SplashContent(
        elapsedMs = { elapsedMs.floatValue },
        reducedMotion = reducedMotion,
        modifier = modifier
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { event ->
                val confirm = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                if (confirm && event.type == KeyEventType.KeyUp) {
                    coordinator.requestSkip()
                    true
                } else {
                    false
                }
            },
    )
}

/** Rendu pur de l'introduction à l'instant donné ; les textes viennent des ressources FR et AR. */
@Composable
fun SplashContent(elapsedMs: () -> Float, reducedMotion: Boolean, modifier: Modifier = Modifier) {
    val frame = { SplashTimeline.frame(elapsedMs(), reducedMotion) }
    // L'espacement des lettres est réservé au latin : en arabe il casserait la liaison des lettres.
    val letterSpacing = SplashTypography.nameLetterSpacingSp(LocalLayoutDirection.current == LayoutDirection.Rtl).sp

    Box(
        modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    0f to AppColors.PanelHigh.copy(alpha = 0.55f),
                    1f to AppColors.Night,
                ),
            )
            .semantics(mergeDescendants = true) {},
    ) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(LogoSize), contentAlignment = Alignment.Center) {
                SplashGlow(frame)
                SplashLogo(frame, Modifier.size(LogoSize))
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.app_name),
                color = AppColors.Text,
                fontSize = 44.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = letterSpacing,
                textAlign = TextAlign.Center,
                modifier = Modifier.graphicsLayer { frame().let { alpha = it.nameAlpha * it.exitAlpha } },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.app_tagline),
                color = AppColors.TextMuted,
                fontSize = 22.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.graphicsLayer { frame().let { alpha = it.taglineAlpha * it.exitAlpha } },
            )
        }
        Text(
            text = stringResource(R.string.splash_credit),
            color = AppColors.TextMuted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = Dimens.SafeV + 12.dp)
                .graphicsLayer { frame().let { alpha = it.creditAlpha * it.exitAlpha } },
        )
    }
}

/** Légère lueur turquoise et violette derrière le logo : un disque dont le bord se fond dans le fond, jamais un rectangle. */
@Composable
private fun SplashGlow(frame: () -> SplashFrame) {
    Box(
        Modifier
            .requiredSize(GlowSize)
            .graphicsLayer { frame().let { alpha = it.glow * it.exitAlpha } }
            .background(
                Brush.radialGradient(
                    0f to AppColors.Marquee.copy(alpha = 0.30f),
                    0.55f to VIOLET.copy(alpha = 0.10f),
                    1f to Color.Transparent,
                ),
                CircleShape,
            ),
    )
}

/**
 * Logo existant (`ic_tayef_logo`) dans une couche hors écran : le reflet est dessiné en `SrcAtop`, donc découpé dans
 * la forme exacte du logo, sans aucun rectangle lumineux autour. Un seul passage, de gauche à droite dans les deux
 * langues.
 */
@Composable
private fun SplashLogo(frame: () -> SplashFrame, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.ic_tayef_logo),
        contentDescription = null,
        modifier = modifier
            .graphicsLayer {
                val f = frame()
                alpha = f.logoAlpha * f.exitAlpha
                scaleX = f.logoScale
                scaleY = f.logoScale
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                drawLight(frame())
            },
    )
}

private fun DrawScope.drawLight(frame: SplashFrame) {
    if (frame.glow > 0f) {
        drawRect(color = AppColors.Marquee.copy(alpha = 0.20f * frame.glow), blendMode = BlendMode.SrcAtop)
    }
    val sweep = frame.sweep ?: return
    val band = SweepGeometry.bandWidth(size.width)
    val center = Offset(x = SweepGeometry.centerX(sweep, size.width), y = size.height / 2f)
    val half = Offset(cos(SweepTiltRadians), sin(SweepTiltRadians)) * (band / 2f)
    drawRect(
        brush = Brush.linearGradient(
            0f to Color.Transparent,
            0.35f to AppColors.Marquee.copy(alpha = 0.45f),
            0.5f to Color.White.copy(alpha = 0.95f),
            0.65f to AppColors.Marquee.copy(alpha = 0.45f),
            1f to Color.Transparent,
            start = center - half,
            end = center + half,
        ),
        blendMode = BlendMode.SrcAtop,
    )
}

private val VIOLET = Color(0xFF8B5CF6)
private const val NANOS_PER_MS = 1_000_000f
