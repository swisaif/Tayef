package fr.swisaif.tayef.data.db

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.catalog.CategoryCover
import fr.swisaif.tayef.domain.catalog.ChannelVariants
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.catalog.TitleVersions

/**
 * Colonnes d'une ligne du catalogue calculées à l'écriture depuis les champs de la source : titre normalisé, langue, clé
 * de variantes (Direct) ou de versions (films, séries), score de note. Une ligne dont les champs de la source n'ont pas
 * changé garde les siennes sans recalcul (ticket #132 : ce calcul coûtait le plus cher d'une resynchronisation sur la box).
 *
 * [RULES_VERSION] est enregistrée avec l'état de chaque section validée ; une version différente fait tout recalculer à la
 * synchronisation suivante. **À augmenter à chaque changement de l'une de ces règles** : `DerivedColumnsTest` échoue tant
 * que l'empreinte attendue n'est pas mise à jour avec elle. Une **nouvelle** colonne calculée n'est pas vue par ce test :
 * augmenter aussi la version (ou la remplir dans sa migration), sinon les lignes inchangées la garderaient vide.
 */
object DerivedColumns {

    const val RULES_VERSION = 1

    fun normTitle(title: String): String = SearchTextNormalizer.normalize(title)

    fun language(type: ContentType, title: String): String? = if (type == ContentType.LIVE) null else ContentLanguage.of(title)

    fun variantKey(type: ContentType, title: String): String? =
        if (type == ContentType.LIVE) ChannelVariants.keyOf(title) else TitleVersions.keyOf(title)

    fun ratingScore(rating: String?): Double = CategoryCover.ratingScore(rating)

    /** Rang d'une version pour choisir la carte (0 = affichée en priorité), depuis la langue calculée. */
    fun rank(type: ContentType, language: String?): Int = if (type == ContentType.LIVE) 0 else TitleVersions.rankOf(language)
}
