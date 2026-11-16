package fr.swisaif.tayef.data.db

import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.catalog.CategoryCover
import fr.swisaif.tayef.domain.catalog.ChannelVariants
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.catalog.TitleVersions
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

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

    /**
     * 1 : ticket #132. 2 : mêmes règles, calcul réécrit (#134) ; la synchronisation suivante recalcule tout une fois, pour
     * que les formes enregistrées viennent du nouveau calcul sur l'appareil même (équivalence prouvée sur la JVM seulement).
     */
    const val RULES_VERSION = 2

    /** Colonnes calculées d'un titre. */
    data class Values(val normTitle: String, val language: String?, val variantKey: String?, val ratingScore: Double)

    /**
     * Les quatre colonnes d'un élément, chacune calculée une seule fois (ticket #134) : langue reconnue une fois et passée à
     * la clé de versions (aucune clé sans langue) ; pour le Direct, clé de variantes tirée du titre déjà normalisé.
     */
    fun compute(type: ContentType, title: String, rating: String?): Values {
        val normTitle = SearchTextNormalizer.normalize(title)
        val ratingScore = CategoryCover.ratingScore(rating)
        if (type == ContentType.LIVE) return Values(normTitle, null, ChannelVariants.keyOfNormalized(normTitle), ratingScore)
        val language = ContentLanguage.of(title)
        return Values(normTitle, language, TitleVersions.keyOf(title, language), ratingScore)
    }

    /**
     * [compute] pour chaque élément, dans l'ordre, réparti sur [workers] tâches parallèles quand le lot est assez grand
     * (calcul pur, sans état partagé ; la box a 4 cœurs, un est laissé à l'interface par défaut).
     */
    suspend fun computeAll(
        type: ContentType,
        items: List<CatalogItem>,
        workers: Int = DEFAULT_WORKERS,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): List<Values> {
        if (workers <= 1 || items.size < PARALLEL_MIN_ITEMS) return items.map { compute(type, it.title, it.rating) }
        val chunk = (items.size + workers - 1) / workers
        return coroutineScope {
            items.chunked(chunk)
                .map { part -> async(dispatcher) { part.map { compute(type, it.title, it.rating) } } }
                .awaitAll()
                .flatten()
        }
    }

    /** Rang d'une version pour choisir la carte (0 = affichée en priorité), depuis la langue calculée. */
    fun rank(type: ContentType, language: String?): Int = if (type == ContentType.LIVE) 0 else TitleVersions.rankOf(language)

    /** En dessous, un lot est calculé sur place : répartir coûterait plus que le calcul. */
    const val PARALLEL_MIN_ITEMS = 512

    val DEFAULT_WORKERS: Int = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
}
