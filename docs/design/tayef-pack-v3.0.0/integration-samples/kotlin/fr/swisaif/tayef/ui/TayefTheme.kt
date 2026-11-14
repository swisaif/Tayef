package fr.swisaif.tayef.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import androidx.tv.material3.Typography

object TayefColors {
    val Midnight = Color(0xFF090F1D)
    val Surface = Color(0xFF172238)
    val SurfaceRaised = Color(0xFF202E49)
    val TextPrimary = Color(0xFFF4F7FB)
    val TextSecondary = Color(0xFFB8C4D6)
    val TextMuted = Color(0xFF93A4BC)
    val Turquoise = Color(0xFF37E2CF)
    val Violet = Color(0xFF9580FF)
}

private val TayefColorScheme = darkColorScheme(
    primary = TayefColors.Turquoise,
    onPrimary = TayefColors.Midnight,
    secondary = TayefColors.Violet,
    background = TayefColors.Midnight,
    onBackground = TayefColors.TextPrimary,
    surface = TayefColors.Surface,
    onSurface = TayefColors.TextPrimary,
)

private val TayefTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 46.sp, lineHeight = 54.sp),
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, lineHeight = 40.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 32.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 20.sp, lineHeight = 28.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 18.sp, lineHeight = 24.sp),
)

@Composable
fun TayefTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TayefColorScheme, typography = TayefTypography, content = content)
}
