package fr.swisaif.tayef.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/**
 * Palette Tayef (jetons du pack : `docs/design/tayef-pack-v2.0.0/spec/design_tokens.json`) : fond bleu nuit,
 * focus turquoise. Le focus est le seul élément vraiment voyant de l'interface.
 * `Marquee` est un nom historique : c'est l'accent turquoise.
 */
object AppColors {
    val Night = Color(0xFF07111F)
    val Panel = Color(0xFF101C2E)
    val PanelHigh = Color(0xFF17263D)
    val Marquee = Color(0xFF27E1C1)
    val OnMarquee = Color(0xFF07111F)
    val Text = Color(0xFFF7FAFC)
    val TextMuted = Color(0xFFA9B4C5)
    val Live = Color(0xFFFF5A5F)
    val Error = Color(0xFFFF5C6C)
}

/** Marges de sécurité TV (overscan) : 48 dp sur les côtés, 27 dp en haut et en bas. */
object Dimens {
    val SafeH = 48.dp
    val SafeV = 27.dp
    val ContentStart = 24.dp
}

private val TvColors = darkColorScheme(
    primary = AppColors.Marquee,
    onPrimary = AppColors.OnMarquee,
    secondary = AppColors.Marquee,
    onSecondary = AppColors.OnMarquee,
    secondaryContainer = Color(0xFF0D3B3F),
    onSecondaryContainer = AppColors.Marquee,
    background = AppColors.Night,
    onBackground = AppColors.Text,
    surface = AppColors.Panel,
    onSurface = AppColors.Text,
    surfaceVariant = AppColors.PanelHigh,
    onSurfaceVariant = AppColors.TextMuted,
    inverseSurface = AppColors.Marquee,
    inverseOnSurface = AppColors.OnMarquee,
)

@Composable
fun TayefTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TvColors, content = content)
}

@Composable
fun marqueeButtonColors() = ButtonDefaults.colors(
    containerColor = AppColors.PanelHigh,
    contentColor = AppColors.Text,
    focusedContainerColor = AppColors.Marquee,
    focusedContentColor = AppColors.OnMarquee,
)
