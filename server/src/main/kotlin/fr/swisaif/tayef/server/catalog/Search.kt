package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.domain.catalog.DisplayTitle
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.watchnext.PosterUriPolicy
import fr.swisaif.tayef.server.ErrorBody
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.sessionToken
import fr.swisaif.tayef.server.auth.unauthorized
import fr.swisaif.tayef.server.images.ImageRef
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Un résultat de recherche (ticket #166), compact : [title] est le titre **brut** du fournisseur (`DisplayTitle` est une règle
 * d'affichage) ; [image] est une **référence** du relais d'images (`/img/{largeur}/{image}`, #168), jamais l'adresse du
 * fournisseur ; `null` s'il n'a pas d'image utilisable. Le même schéma servira à l'API de navigation (#167).
 */
@Serializable
data class CatalogItemView(
    val id: String,
    val type: String,
    val title: String,
    /** [title] sans ses étiquettes techniques de tête (« AR | », « 4K - »…) reconnues de façon fiable (`DisplayTitle`, règle d'affichage). */
    val displayTitle: String,
    /** Les étiquettes retirées de [title] (langue, puis qualité), dans l'ordre. */
    val badges: List<String> = emptyList(),
    val image: String? = null,
    /** Films seulement : conteneur annoncé par le fournisseur (`mkv`, `mp4`…), `null` s'il n'en donne pas. */
    val extension: String? = null,
    /**
     * Direct seulement (le bouton « Versions » de la box) : nombre de toutes les entrées du groupe de variantes de la chaîne, sur
     * l'entrée affichée ; 1 sans autre variante, et sur une variante qui n'est pas l'entrée affichée. `null` pour les films et les
     * séries, dont les versions se demandent à l'ouverture de la fiche (ADR-151-11).
     */
    val variantCount: Int? = null,
)

/**
 * Vue d'un élément du catalogue, commune à la recherche (#166) et à la navigation (#167) : le titre brut **et** le titre affiché
 * (`DisplayTitle`), une **référence** d'image du relais (#168) et jamais l'adresse du fournisseur — `null` si le relais refuserait
 * l'adresse. Aucune année : la liste du fournisseur n'en donne pas (la date d'ajout n'est pas l'année de sortie).
 */
fun catalogItemView(section: CatalogSection, id: String, name: String, rawImage: String?, extension: String? = null, variantCount: Int? = null): CatalogItemView {
    val display = DisplayTitle.of(name)
    return CatalogItemView(
        id = id,
        type = section.apiName,
        title = name,
        displayTitle = display.text,
        badges = display.badges,
        image = rawImage?.takeIf { PosterUriPolicy.sanitize(it) != null }?.let { ImageRef.of(section, id) },
        extension = extension,
        variantCount = variantCount,
    )
}

@Serializable
data class SearchResponse(val items: List<CatalogItemView>)

val CatalogSection.apiName: String get() = when (this) {
    CatalogSection.LIVE -> "live"
    CatalogSection.MOVIE -> "movie"
    CatalogSection.SERIES -> "series"
}

fun sectionOf(apiName: String?): CatalogSection? = CatalogSection.entries.firstOrNull { it.apiName == apiName }

/**
 * Recherche dans la copie du catalogue d'un compte (ticket #166, ADR-151-08) : mêmes règles de normalisation que la box
 * (`SearchTextNormalizer` de `shared` : accents, casse, voyelles et allongements arabes), **préfixe de mot** pour chaque mot (tous
 * les mots doivent correspondre), classement de la box (titre égal, puis titre qui commence par la requête, puis le reste), limitée à
 * la copie de **l'abonnement actif du compte**. La requête n'est jamais journalisée (le journal n'écrit que le chemin).
 */
class SearchService(
    private val store: CatalogStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Langues affichées (films et séries) : voir [Visibility] ; `null` = toutes. */
    private val languages: Set<String>? = Visibility.DEFAULT_LANGUAGES,
) {
    /** Résultats, ou `null` si le compte n'a pas d'abonnement actif. Une requête sans aucun mot (`"!!!"`) ne trouve rien. */
    suspend fun search(accountId: Long, section: CatalogSection, query: String, limit: Int): List<CatalogItemView>? = withContext(io) {
        val sourceId = store.activeSourceId(accountId) ?: return@withContext null
        val normalized = SearchTextNormalizer.normalize(query)
        val tokens = SearchTextNormalizer.tokensOf(normalized).take(MAX_TOKENS)
        if (tokens.isEmpty()) return@withContext emptyList()
        store.search(sourceId, section, tokens, tokens.joinToString(" "), limit, Visibility.search(section, languages)).map { hit -> catalogItemView(section, hit.id, hit.name, hit.image, variantCount = hit.variantCount) }
    }

    companion object {
        const val MAX_TOKENS = 8
        const val MAX_QUERY = 100
        const val DEFAULT_LIMIT = 20
        const val MAX_LIMIT = 50
    }
}

/**
 * `GET /api/me/search?q=…&type=live|movie|series&limit=…` (ticket #166) : session obligatoire (compte actif) ; `q` de 1 à 100
 * caractères, `type` obligatoire, `limit` de 1 à 50 (20 par défaut) ; 400 sinon, sans jamais répéter la requête.
 */
fun Route.searchRoutes(auth: AuthService, search: SearchService) {
    get("/api/me/search") {
        val account = auth.current(call.sessionToken()) ?: return@get call.unauthorized()
        val query = call.request.queryParameters["q"]
        val section = sectionOf(call.request.queryParameters["type"])
        val limit = call.request.queryParameters["limit"]?.let { it.toIntOrNull()?.takeIf { n -> n in 1..SearchService.MAX_LIMIT } ?: -1 } ?: SearchService.DEFAULT_LIMIT
        if (query == null || query.isEmpty() || query.length > SearchService.MAX_QUERY || section == null || limit < 0) {
            return@get call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_search"))
        }
        val items = search.search(account.id, section, query, limit) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody("no_subscription"))
        call.respond(SearchResponse(items))
    }
}
