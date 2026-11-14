package fr.swisaif.tayef.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/**
 * Palette Tayef v3.0.0 (`docs/design/tayef-pack-v3.0.0/design-tokens/tayef_tokens.json`) : fond bleu nuit, focus et action
 * turquoise, violet pour la profondeur et les états secondaires. `Marquee` est un nom historique : c'est l'accent turquoise.
 * Les noms hérités gardent leur rôle ; les valeurs sont celles de la palette v3.
 */
object AppColors {
    val Night = Color(0xFF090F1D)
    val Night2 = Color(0xFF0D1628)
    val Panel = Color(0xFF172238)
    val PanelHigh = Color(0xFF202E49)
    val Marquee = Color(0xFF37E2CF)
    val MarqueeSoft = Color(0xFF8AF5E9)
    val OnMarquee = Color(0xFF090F1D)
    val Violet = Color(0xFF9580FF)
    val VioletDeep = Color(0xFF6C4DFF)
    val Success = Color(0xFF5BE7A9)
    val Warning = Color(0xFFFFC766)
    val Text = Color(0xFFF4F7FB)

    /** Texte secondaire (v3 `text_secondary`) : sous-titres, métadonnées. */
    val TextMuted = Color(0xFFB8C4D6)

    /** Texte discret (v3 `text_muted`) : fil d'Ariane, indications. */
    val TextDim = Color(0xFF93A4BC)
    val Live = Color(0xFFFF5A5F)
    val Error = Color(0xFFFF6B7A)

    /**
     * États d'un contrôle (maquettes v3) : repos = [Text] sur [Panel] ; focus = contour [Marquee] (jamais la couleur seule) ;
     * sélectionné = fond [Marquee] avec texte [OnMarquee] ; désactivé = [Disabled] (≥ 3:1 sur [Panel], lisible mais éteint).
     */
    val Disabled = Color(0xFF7B8AA3)
    val FocusRing = Marquee
    val SelectedContainer = Marquee
    val OnSelected = OnMarquee

    /** Bordure de repos des puces et des cartes (mesurée sur les maquettes). */
    val Outline = Color(0xFF33445E)
    val ProgressTrack = Color(0xFF405067)
    val CardTextArea = Color(0xFF111A2A)
    val Scrim = Color(0xB3090F1D)
}

/** Marges de sécurité TV (overscan) des écrans hérités : 48 dp sur les côtés, 27 dp en haut et en bas. */
object Dimens {
    val SafeH = 48.dp
    val SafeV = 27.dp
    val ContentStart = 24.dp
}

/**
 * Mesures des maquettes v3, en dp **du canevas de conception** (1 dp = 1 px de la maquette 1920 × 1080).
 * À n'utiliser que sous [TayefDesignCanvas] (spécification chiffrée : `docs/design/tayef-pack-v3.0.0-analysis/UI_SPEC_V3.md`).
 */
object Design {
    val SafeH = 64.dp
    val SafeV = 40.dp

    val RadiusSmall = 8.dp
    val RadiusMedium = 14.dp
    val RadiusLarge = 20.dp

    /** Contour de focus (jetons) et échelle de l'élément focalisé. */
    val FocusStroke = 3.dp
    const val FocusScale = 1.055f
    const val FocusMs = 140

    val TileWidth = 541.dp
    val TileHeight = 236.dp
    val TileGap = 49.dp

    val CardWidth = 247.dp
    val CardHeight = 371.dp
    val CardTextArea = 76.dp
    val CardGap = 38.dp

    val SubCardWidth = 391.dp
    val SubCardHeight = 126.dp
    val SubCardGap = 39.dp

    val ChipHeight = 47.dp
    val ChipGap = 15.dp
    val ProgressHeight = 6.dp
}

/** Typographie des jetons v3 (sans-serif système : le fallback arabe d'Android est conservé, jamais d'espacement de lettres). */
object TayefType {
    val Display = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 46.sp, lineHeight = 54.sp)
    val TileTitle = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 40.sp, lineHeight = 48.sp)
    val Headline = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, lineHeight = 40.sp)
    val Title = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 32.sp)
    val Body = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 20.sp, lineHeight = 28.sp)
    val Label = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 18.sp, lineHeight = 24.sp)
}

/** Largeur du canevas des maquettes, en pixels. */
const val DESIGN_WIDTH_PX = 1920f

/**
 * Facteur du canevas de conception : largeur réelle de la fenêtre en pixels divisée par 1920. Vaut 1,0 en 1080p, 0,667
 * en 720p, 2,0 en 4K natif. La densité système est relue dans la configuration (jamais dans `LocalDensity`) pour qu'un
 * canevas imbriqué ne s'applique pas deux fois.
 */
fun designScale(screenWidthDp: Int, densityDpi: Int, fallbackDensity: Float): Float {
    if (screenWidthDp <= 0 || densityDpi <= 0) return fallbackDensity
    val widthPx = screenWidthDp * (densityDpi / 160f)
    return widthPx / DESIGN_WIDTH_PX
}

/**
 * Canevas de conception : dans [content], 1 dp vaut 1 pixel de la maquette 1920 × 1080 quelle que soit la résolution de
 * l'écran. La Xiaomi Box affiche 1920 × 1080 px à 320 dpi (960 × 540 dp) alors que le pack v3 est dessiné à 1 px = 1 dp :
 * sans ce canevas, tout serait deux fois trop grand. Le `fontScale` du système est conservé.
 */
@Composable
fun TayefDesignCanvas(content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val scale = designScale(configuration.screenWidthDp, configuration.densityDpi, density.density)
    CompositionLocalProvider(LocalDensity provides Density(density = scale, fontScale = density.fontScale)) {
        content()
    }
}

private val TvColors = darkColorScheme(
    primary = AppColors.Marquee,
    onPrimary = AppColors.OnMarquee,
    secondary = AppColors.Violet,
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

/**
 * Thème de l'application. `LocalContentColor` de tv-material vaut **noir** par défaut et `MaterialTheme` ne le fournit
 * pas (vérifié par désassemblage de tv-material 1.0.0) : sans cette valeur, tout `Text` ou `Icon` posé hors d'une
 * `Surface`, sans couleur explicite, s'affichait en noir sur le fond bleu nuit. Elle est donc fournie ici, une fois pour
 * toutes ; les `Surface` et boutons continuent de fournir la leur (texte sombre seulement sur fond turquoise).
 */
@Composable
fun TayefTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TvColors) {
        CompositionLocalProvider(LocalContentColor provides AppColors.Text, content = content)
    }
}

@Composable
fun marqueeButtonColors() = ButtonDefaults.colors(
    containerColor = AppColors.PanelHigh,
    contentColor = AppColors.Text,
    focusedContainerColor = AppColors.Marquee,
    focusedContentColor = AppColors.OnMarquee,
)


