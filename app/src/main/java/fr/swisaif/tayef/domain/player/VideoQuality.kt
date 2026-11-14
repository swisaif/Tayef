package fr.swisaif.tayef.domain.player

import java.util.Locale

/** Variante vidéo réellement annoncée par le lecteur (HLS : une entrée `EXT-X-STREAM-INF`) ; jamais fabriquée. */
data class VideoVariant(
    val groupIndex: Int,
    val trackIndex: Int,
    val width: Int,
    val height: Int,
    val bitrate: Int,
    val isSupported: Boolean = true,
    val isSelected: Boolean = false,
)

/** Une ligne du menu « Qualité vidéo » : une hauteur d'image et les variantes du même groupe qui la proposent. */
data class QualityLevel(
    val height: Int,
    val groupIndex: Int,
    val trackIndices: List<Int>,
    val maxBitrate: Int,
)

/**
 * Qualité vidéo : « Automatique » (adaptation du lecteur) ou une hauteur choisie (maître 3.8, niveau A).
 * Le menu n'est proposé que si la source annonce au moins deux hauteurs utilisables.
 */
object QualityPolicy {

    /** Niveaux triés du plus haut au plus bas : variantes prises en charge, hauteur connue, une ligne par hauteur. */
    fun levels(variants: List<VideoVariant>): List<QualityLevel> =
        variants
            .filter { it.isSupported && it.height > 0 }
            .groupBy { it.height }
            .map { (height, sameHeight) ->
                // Un remplacement de sélection ne peut viser qu'un seul groupe : on garde celui de la meilleure variante.
                val best = sameHeight.maxWith(compareBy<VideoVariant> { it.bitrate }.thenByDescending { it.groupIndex })
                val inGroup = sameHeight.filter { it.groupIndex == best.groupIndex }
                QualityLevel(
                    height = height,
                    groupIndex = best.groupIndex,
                    trackIndices = inGroup.map { it.trackIndex }.sorted(),
                    maxBitrate = best.bitrate,
                )
            }
            .sortedByDescending { it.height }

    /** Le choix manuel n'a de sens que s'il y a plus d'une hauteur ; sinon l'entrée reste masquée. */
    fun isChoiceAvailable(levels: List<QualityLevel>): Boolean = levels.size >= 2

    /**
     * Niveau à appliquer pour la hauteur mémorisée : la plus haute hauteur inférieure ou égale, sinon la plus basse
     * disponible. `null` si le mode est Automatique ou s'il n'y a rien à choisir.
     */
    fun resolve(levels: List<QualityLevel>, preferredHeight: Int?): QualityLevel? {
        if (preferredHeight == null || preferredHeight <= 0 || levels.isEmpty()) return null
        return levels.firstOrNull { it.height <= preferredHeight } ?: levels.last()
    }

    /** Vrai si le lecteur joue déjà exactement les variantes de [level] (évite de réappliquer la même sélection). */
    fun isApplied(level: QualityLevel, variants: List<VideoVariant>): Boolean {
        val selected = variants.filter { it.isSelected }
        return selected.isNotEmpty() &&
            selected.all { it.groupIndex == level.groupIndex && it.trackIndex in level.trackIndices } &&
            level.trackIndices.all { index -> selected.any { it.groupIndex == level.groupIndex && it.trackIndex == index } }
    }
}

/** Libellés techniques neutres ; les unités sont des symboles, non traduits. */
object QualityLabels {

    /** « 1080p » ; `null` si la hauteur est inconnue. */
    fun resolution(height: Int): String? = height.takeIf { it > 0 }?.let { "${it}p" }

    /** « 5,2 » (Mb/s) ; `null` si le débit est inconnu. */
    fun megabitsPerSecond(bitrate: Int): String? =
        bitrate.takeIf { it > 0 }?.let { String.format(Locale.FRANCE, "%.1f", it / 1_000_000.0) }
}
