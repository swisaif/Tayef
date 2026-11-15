package fr.swisaif.tayef.data.paging

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.CatalogQuery
import fr.swisaif.tayef.data.ContentType
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicLong

/** Lecture paginée du catalogue local : l'implémentation réseau n'existe pas ici, tout vient de l'index Room. */
interface CatalogReader {
    suspend fun queryPage(query: CatalogQuery, limit: Int, offset: Int): List<CatalogItem>

    suspend fun queryCount(query: CatalogQuery): Int

    /**
     * Compteur d'écritures de la section [type], incrémenté à chaque lot écrit en base (ticket #54). Une page lue après
     * une écriture pourrait dupliquer ou sauter des éléments : la source se déclare alors invalide et la liste se recharge
     * autour de la position affichée. Par défaut constant (lecteur sans écriture concurrente).
     */
    fun dataVersion(type: ContentType): Long = 0L
}

/**
 * Valeurs de pagination initiales (à **mesurer** sur la Xiaomi Box : non mesurées ici) :
 * pages de 40, premier chargement de 80 (deux pages, de quoi remplir une grille de 4 colonnes et plus), préchargement à
 * 10 éléments de la fin, au plus 400 éléments gardés en mémoire (les pages lointaines redeviennent des emplacements vides
 * rechargés au défilement).
 */
object BrowsePaging {
    const val PAGE_SIZE = 40
    const val INITIAL_LOAD_SIZE = 80
    const val PREFETCH_DISTANCE = 10
    const val MAX_SIZE = 400

    /** Avec emplacements (taille de liste connue : défilement et restauration par indice) ou sans (recherche : taille inconnue). */
    fun config(placeholders: Boolean) = PagingConfig(
        pageSize = PAGE_SIZE,
        initialLoadSize = INITIAL_LOAD_SIZE,
        prefetchDistance = PREFETCH_DISTANCE,
        enablePlaceholders = placeholders,
        maxSize = MAX_SIZE,
    )
}

/**
 * Source de pages d'une [CatalogQuery] : `LIMIT` / `OFFSET` sur l'index local (ordre total et stable : date d'ajout
 * décroissante puis ordre de la source puis identifiant), **sans retélécharger ni recharger tout le catalogue** à chaque page.
 *
 * - [placeholders] : le nombre total est lu une seule fois au premier chargement (une requête `COUNT` indexée) et la liste
 *   garde sa taille réelle : le défilement et la restauration par indice fonctionnent sans charger les pages précédentes ;
 *   faux pour une recherche texte (taille inconnue, pas de `COUNT` plein texte à chaque saisie) ;
 * - clé = décalage ; une actualisation du catalogue invalide la source ([invalidate]) et la liste se recharge **autour de
 *   la position affichée** ([getRefreshKey]) : les éléments gardent leur identifiant comme clé, le focus ne saute pas ;
 * - annulation : une recherche obsolète annule son chargement, rien n'est écrit ;
 * - cohérence (ticket #54) : une mise à jour en arrière-plan ne prévient plus les écrans au fil des lots ; si la base a
 *   été écrite depuis la première page ([CatalogReader.dataVersion]), la page suivante n'est pas lue (elle pourrait
 *   répéter un élément déjà affiché, clé en double dans la grille) : [LoadResult.Invalid] recharge la liste autour de la
 *   position affichée, seulement quand l'utilisateur fait défiler.
 */
class CatalogPagingSource(
    private val reader: CatalogReader,
    private val query: CatalogQuery,
    private val placeholders: Boolean,
    private val onCount: (Int) -> Unit = {},
) : PagingSource<Int, CatalogItem>() {

    override val jumpingSupported: Boolean get() = placeholders

    override fun getRefreshKey(state: PagingState<Int, CatalogItem>): Int? =
        state.anchorPosition?.let { anchor -> (anchor - state.config.initialLoadSize / 2).coerceAtLeast(0) }

    /** Version des données lue au premier chargement ; [UNSET] tant qu'aucune page n'a été lue. */
    private val readVersion = AtomicLong(UNSET)

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, CatalogItem> {
        val version = reader.dataVersion(query.type)
        if (!readVersion.compareAndSet(UNSET, version) && readVersion.get() != version) return LoadResult.Invalid()
        return read(params)
    }

    private suspend fun read(params: LoadParams<Int>): LoadResult<Int, CatalogItem> = try {
        val key = params.key ?: 0
        val count = if (placeholders && params is LoadParams.Refresh) reader.queryCount(query).also(onCount) else UNKNOWN
        val offset = when (params) {
            is LoadParams.Prepend -> (key - params.loadSize).coerceAtLeast(0)
            is LoadParams.Append -> key
            is LoadParams.Refresh ->
                if (count != UNKNOWN && key >= count) (count - params.loadSize).coerceAtLeast(0) else key.coerceAtLeast(0)
        }
        val limit = if (params is LoadParams.Prepend) minOf(params.loadSize, key) else params.loadSize
        val data = if (limit <= 0) emptyList() else reader.queryPage(query, limit, offset)
        val after = if (count != UNKNOWN) (count - (offset + data.size)).coerceAtLeast(0) else LoadResult.Page.COUNT_UNDEFINED
        LoadResult.Page(
            data = data,
            prevKey = if (offset <= 0 || data.isEmpty()) null else offset,
            nextKey = if (data.isEmpty() || data.size < limit || (count != UNKNOWN && after == 0)) null else offset + data.size,
            itemsBefore = if (count != UNKNOWN) offset else LoadResult.Page.COUNT_UNDEFINED,
            itemsAfter = after,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LoadResult.Error(e)
    }

    private companion object {
        const val UNKNOWN = -1
        const val UNSET = Long.MIN_VALUE
    }
}

