package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.domain.watchnext.PosterUriPolicy

/**
 * Visuels des trois tuiles de l'Accueil (ticket #2) : au plus [MAX_IMAGES] images de la source, jamais inventées.
 * Liste vide = l'interface affiche l'illustration locale de repli.
 *
 * Règles (aucune statistique fabriquée) :
 * - **FILMS / SÉRIES** : les éléments les plus récemment ajoutés (ordre « ajouts récents » de l'index local, borné à
 *   [CANDIDATES]) qui ont une image valide. La source ne fournit aucune popularité fiable et une note n'est pas un
 *   nombre de lectures : aucun critère « plus regardés » n'est appliqué.
 * - **LIVE** : logos des chaînes des catégories tunisiennes ([LiveCategoryRules]), dans l'ordre de la source. Aucune
 *   catégorie tunisienne ou aucun logo valide : repli local (jamais une autre chaîne présentée comme tunisienne).
 *
 * Une image n'est retenue que si [PosterUriPolicy] l'accepte (http/https, sans identifiants ni paramètre sensible) ;
 * doublons retirés. Aucun flux vidéo n'est lancé et aucune fiche détaillée n'est chargée pour choisir un visuel.
 */
object HomeTileArt {

    const val MAX_IMAGES = 3

    /** Éléments récents lus au plus par section (une seule requête indexée, bornée). */
    const val CANDIDATES = 30

    /** Catégories tunisiennes parcourues au plus pour trouver des logos. */
    const val MAX_LIVE_CATEGORIES = 3

    /** Images d'affiches ou de vignettes, dans l'ordre reçu (déjà trié « ajouts récents »). */
    fun posters(recent: List<CatalogItem>): List<String> = usable(recent.map { it.image })

    /** Catégories LIVE tunisiennes, dans l'ordre de la source, bornées à [MAX_LIVE_CATEGORIES]. */
    fun tunisianCategories(categories: List<Category>, rules: LiveCategoryRules = LiveCategoryRules.DEFAULT): List<Category> =
        categories.filter { rules.classify(it.name).group == LiveGroup.TUNISIAN }.take(MAX_LIVE_CATEGORIES)

    /** Logos des chaînes tunisiennes, dans l'ordre reçu (catégories puis chaînes, ordre de la source). */
    fun channelLogos(channels: List<CatalogItem>): List<String> = usable(channels.map { it.image })

    private fun usable(images: List<String?>): List<String> =
        images.asSequence().mapNotNull { PosterUriPolicy.sanitize(it) }.distinct().take(MAX_IMAGES).toList()
}
