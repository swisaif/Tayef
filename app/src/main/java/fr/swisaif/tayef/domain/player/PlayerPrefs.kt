package fr.swisaif.tayef.domain.player

/** Format d'image : Auto, Remplir, Zoom, 16:9, 4:3 (maître 3.8). */
enum class AspectMode { AUTO, FILL, ZOOM, RATIO_16_9, RATIO_4_3 }

enum class SubtitleSize(val fraction: Float) { SMALL(0.042f), MEDIUM(0.0533f), LARGE(0.07f), EXTRA_LARGE(0.09f) }

enum class SubtitleColor(val argb: Long) { WHITE(0xFFFFFFFFL), YELLOW(0xFFFFE066L), TURQUOISE(0xFF27E1C1L) }

enum class SubtitleBackground(val argb: Long) { NONE(0x00000000L), SEMI(0x99000000L), SOLID(0xFF000000L) }

enum class SubtitleEdge { NONE, OUTLINE, SHADOW }

enum class SubtitlePosition(val bottomFraction: Float) { LOW(0.04f), MEDIUM(0.10f), HIGH(0.18f) }

/** Style des sous-titres : taille, couleur, fond, contour, position verticale ; mémorisé. */
data class SubtitleStyle(
    val size: SubtitleSize = SubtitleSize.MEDIUM,
    val color: SubtitleColor = SubtitleColor.WHITE,
    val background: SubtitleBackground = SubtitleBackground.NONE,
    val edge: SubtitleEdge = SubtitleEdge.OUTLINE,
    val position: SubtitlePosition = SubtitlePosition.LOW,
)

/** Minuteur de sommeil (niveau A, faisable avec Media3 : simple arrêt programmé). */
enum class SleepTimer(val minutes: Int) { OFF(0), MIN_15(15), MIN_30(30), MIN_60(60), MIN_90(90), END_OF_ITEM(-1) }

/** Préférences de lecture persistantes, distinctes de l'instantané de session (maître 3.16). */
data class PlayerPrefs(
    val subtitleMode: SubtitleMode = SubtitleMode.AUTO_ARABIC,
    val subtitleLanguage: String? = null,
    val audioLanguage: String? = null,
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    val speed: Float = 1f,
    val aspect: AspectMode = AspectMode.AUTO,
    val seekBackMs: Long = DEFAULT_SEEK_BACK_MS,
    val seekForwardMs: Long = DEFAULT_SEEK_FORWARD_MS,
    val autoplayNext: Boolean = true,
    /** Hauteur d'image choisie à la main (par exemple 720) ; `null` = Automatique. */
    val videoQualityHeight: Int? = null,
) {
    companion object {
        const val DEFAULT_SEEK_BACK_MS = 10_000L
        const val DEFAULT_SEEK_FORWARD_MS = 30_000L
        val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    }
}
