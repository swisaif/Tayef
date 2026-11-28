package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.catalog.CoverCandidate

/**
 * Ordre d'une page d'éléments : ajouts récents (dates absentes en dernier), ordre de la source, titre normalisé, ou note
 * de la source décroissante ([RATING], ticket #6 ; voir `fr.swisaif.tayef.domain.catalog.MovieRating`).
 */
enum class ItemOrder { RECENT, SOURCE, TITLE, RATING }

/**
 * Catégories retenues par une lecture. Les éléments **sans catégorie** (`categoryId` nul) ne sont retenus que par
 * [All] et [AllExcept] : « Autres catégories » et « Toutes » ne perdent donc jamais un contenu non classé.
 */
sealed interface CategoryScope {
    /** Aucune restriction. */
    data object All : CategoryScope

    /** Seulement ces catégories (ensemble vide : aucun résultat). */
    data class Only(val ids: Set<String>) : CategoryScope

    /** Toutes les catégories sauf celles-ci, éléments sans catégorie compris. */
    data class AllExcept(val ids: Set<String>) : CategoryScope

    fun accepts(categoryId: String?): Boolean = when (this) {
        All -> true
        is Only -> categoryId != null && categoryId in ids
        is AllExcept -> categoryId == null || categoryId !in ids
    }

    companion object {
        /**
         * Représentation la plus courte de « ces catégories parmi [universe] » : la liste directe, ou le complément
         * quand il est plus petit (la requête SQL reste bornée même pour « tout sauf le groupe X »).
         */
        fun of(include: Set<String>, universe: Set<String>): CategoryScope {
            val inside = include.intersect(universe)
            val outside = universe - inside
            return if (inside.size <= outside.size) Only(inside) else AllExcept(outside)
        }
    }
}

/**
 * Lecture du catalogue d'une section, entièrement évaluée par la base (jamais en mémoire) : catégories, identifiants,
 * texte et ordre se combinent.
 *
 * @property text requête **déjà normalisée** ([fr.swisaif.tayef.domain.catalog.SearchTextNormalizer]) ; chaque mot doit
 *   être le début d'un mot du titre (plein texte indexé). Vide : aucun filtre de texte. Avec du texte, les titres égaux
 *   puis commençant par la requête passent d'abord, puis [order] départage (ordre déterministe).
 * @property ids restreint aux identifiants serveur donnés (favoris) ; `null` : pas de restriction.
 * @property collapseVariants une seule entrée par chaîne (variante principale) ou par œuvre (version affichée, #109) ; les
 *   autres restent accessibles (bouton « versions » du Direct, fiche des films et séries).
 * @property priorityCategoryIds catégories dont les éléments passent **avant** les autres (après la pertinence du texte,
 *   avant [order]) : « Tunisie / Maghreb » liste les chaînes tunisiennes d'abord. Vide : aucun passe-droit.
 */
data class CatalogQuery(
    val sourceId: String,
    val type: ContentType,
    val categories: CategoryScope = CategoryScope.All,
    val ids: Set<String>? = null,
    val text: String = "",
    val order: ItemOrder = ItemOrder.RECENT,
    val collapseVariants: Boolean = false,
    val priorityCategoryIds: Set<String> = emptySet(),
    /** Seulement les éléments dont la note de la source est exploitable (`MovieRating`) : « Les mieux notés ». */
    val ratedOnly: Boolean = false,
    /**
     * Langues gardées (ticket #108) : un élément de langue inconnue est **toujours** gardé ; `null` = aucune restriction.
     * Codes de `ContentLanguage` (`fr`, `en`, `ar`…).
     */
    val languages: Set<String>? = null,
    /** Catégories masquées par l'utilisateur (ticket #85) : leurs éléments sont exclus ; sans catégorie, toujours gardés. */
    val excludedCategories: Set<String> = emptySet(),
    /** Seulement les chaînes qui annoncent un rattrapage (groupe « Replay », ticket #146). */
    val catchUpOnly: Boolean = false,
    /** Seulement les chaînes qui donnent un identifiant de guide (`epg_channel_id`, test du guide, ticket #88). */
    val guideIdOnly: Boolean = false,
)

/** Périmètre d'une recherche limitée à un groupe : une seule section, et les catégories de ce groupe. */
data class SearchScope(val type: ContentType, val categories: CategoryScope)

/** Dernière actualisation complète d'une section : heure de récupération et nombre d'éléments conservés. */
data class CatalogMeta(val fetchedAtMs: Long, val itemCount: Int)

/**
 * Persistance locale du catalogue (Room en production, mémoire dans les tests). Toutes les lectures sont paginées ou
 * ponctuelles : la couche qui l'utilise ne charge jamais une section entière en mémoire.
 *
 * Les écritures passent par un [SectionWriter] : par lots, avec une génération par actualisation. Les lignes écrites
 * deviennent visibles aussitôt (affichage progressif) ; les éléments retirés de la source ne sont supprimés qu'au
 * [SectionWriter.commit], en une transaction. Un échec ne détruit donc jamais le dernier contenu valide.
 */
interface CatalogStore {

    /** `null` tant qu'aucune actualisation complète n'a abouti pour cette section. */
    suspend fun meta(sourceId: String, type: ContentType): CatalogMeta?

    /** Date de la dernière actualisation réussie, toutes sections confondues. */
    suspend fun lastFetchedAt(sourceId: String): Long?

    suspend fun categories(sourceId: String, type: ContentType): List<Category>

    /**
     * Nombre d'éléments par catégorie ; la clé `null` regroupe les éléments sans catégorie. [languages] : comme
     * [CatalogQuery.languages] (langue inconnue toujours comptée ; `null` = toutes).
     */
    suspend fun categoryCounts(sourceId: String, type: ContentType, languages: Set<String>? = null): Map<String?, Int>

    /**
     * Miniature candidate de chacune des catégories [categoryIds] : l'élément avec image le mieux noté, puis le plus
     * récent ([fr.swisaif.tayef.domain.catalog.CategoryCover]). Les catégories sans élément illustré sont absentes du
     * résultat. Lecture ponctuelle : une requête indexée par catégorie, rien n'est chargé en mémoire au-delà du résultat.
     */
    suspend fun categoryCovers(
        sourceId: String,
        type: ContentType,
        categoryIds: Collection<String>,
        languages: Set<String>? = null,
    ): Map<String, CoverCandidate>

    /** Une page d'éléments d'une catégorie, ou de toute la section si [categoryId] est `null`. */
    suspend fun page(
        sourceId: String,
        type: ContentType,
        categoryId: String?,
        order: ItemOrder,
        limit: Int,
        offset: Int,
    ): List<CatalogItem>

    suspend fun count(sourceId: String, type: ContentType, categoryId: String?): Int

    /** Une page de [query] (catégories, identifiants, texte, ordre) : [limit] éléments à partir de [offset]. */
    suspend fun query(query: CatalogQuery, limit: Int, offset: Int): List<CatalogItem>

    /** Nombre d'éléments de [query]. */
    suspend fun queryCount(query: CatalogQuery): Int

    /**
     * Candidats d'une recherche approximative : au plus [limit] éléments dont un mot commence par [prefix] (déjà
     * normalisé, 2 caractères ou plus), du plus récent au plus ancien. Ensemble **borné** sur lequel l'appelant calcule
     * une distance d'édition : jamais un parcours de la section.
     */
    suspend fun candidates(
        sourceId: String,
        type: ContentType,
        prefix: String,
        limit: Int,
        languages: Set<String>? = null,
    ): List<CatalogItem>

    /**
     * Variantes de la chaîne [id] (LIVE), ou versions du film / de la série [id] (ticket #109), elle comprise, dans l'ordre de
     * la source. Vide si l'entrée est inconnue ou sans variante.
     */
    suspend fun variants(sourceId: String, id: String, type: ContentType = ContentType.LIVE): List<CatalogItem>

    suspend fun item(sourceId: String, type: ContentType, id: String): CatalogItem?

    /** Éléments par identifiants (cartes « Continuer la lecture », favoris) ; l'ordre n'est pas garanti. */
    suspend fun itemsByIds(sourceId: String, type: ContentType, ids: Collection<String>): List<CatalogItem>

    /** Nombre de chaînes qui annoncent un rattrapage, par catégorie (groupe « Replay », ticket #146). */
    suspend fun catchUpCounts(sourceId: String): Map<String?, Int>

    suspend fun beginSync(sourceId: String, type: ContentType): SectionWriter

    /** Efface le catalogue d'une source (suppression ou remplacement de la source). */
    suspend fun clear(sourceId: String)

    suspend fun clearAll()
}

/** Écriture d'une actualisation de section, à usage unique : [commit] ou [abort]. */
/**
 * Bilan d'écriture d'une actualisation de section (ticket #130) : ce que la base a réellement fait des éléments reçus.
 * Seulement des nombres, jamais de titre ni d'identifiant.
 */
data class WriteCounts(
    /** Lignes absentes de la base, ajoutées. */
    val inserted: Int = 0,
    /** Lignes présentes mais différentes, réécrites (avec tous leurs index). */
    val changed: Int = 0,
    /** Parmi [changed] : lignes dont seule la position dans la liste de la source a changé. */
    val positionOnly: Int = 0,
    /** Lignes présentes et identiques, laissées telles quelles. */
    val unchanged: Int = 0,
    /** Lignes que la source ne liste plus, supprimées à la validation. */
    val removed: Int = 0,
    /**
     * Lignes dont les valeurs calculées (titre normalisé, langue, clé de versions, score de note) ont été recalculées :
     * les nouvelles, celles dont un champ de la source a changé, ou toutes après un changement de règle (ticket #132).
     */
    val computed: Int = 0,
)

/** Temps d'écriture d'une actualisation de section, par étape (ticket #132), en millisecondes cumulées. */
data class WritePhases(
    /** Lecture des lignes déjà en base des lots. */
    val readMs: Long = 0L,
    /** Calcul des lignes et comparaison avec la base. */
    val computeMs: Long = 0L,
    /** Insertions et mises à jour. */
    val storeMs: Long = 0L,
    /** Validation : retrait des lignes que la source ne liste plus. */
    val removeMs: Long = 0L,
    /** Validation : recomptage des variantes. */
    val recountMs: Long = 0L,
)

interface SectionWriter {
    /** Éléments écrits jusqu'ici (hors doublons éventuels de la source). */
    val itemCount: Int

    /** Bilan des lignes écrites jusqu'ici (ticket #130), ou `null` si ce magasin ne le compte pas. */
    val counts: WriteCounts? get() = null

    /** Temps par étape jusqu'ici (ticket #132), ou `null` si ce magasin ne les mesure pas. */
    val phases: WritePhases? get() = null

    /** Remplace les catégories de la section ; visibles immédiatement. */
    suspend fun putCategories(categories: List<Category>)

    /** Ajoute un lot d'éléments, dans l'ordre de la source ; visibles immédiatement. */
    suspend fun putItems(items: List<CatalogItem>)

    /** Termine : supprime les éléments retirés de la source et enregistre l'heure de récupération, en une transaction. */
    suspend fun commit(fetchedAtMs: Long)

    /** Abandonne : rien n'est supprimé, l'état de la dernière actualisation complète est conservé. */
    suspend fun abort()
}

