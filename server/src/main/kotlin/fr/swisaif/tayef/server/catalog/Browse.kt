package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.data.CategoryScope
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.data.ItemOrder
import fr.swisaif.tayef.domain.catalog.BrowseFamily
import fr.swisaif.tayef.domain.catalog.BrowseQueries
import fr.swisaif.tayef.domain.catalog.BrowseSelection
import fr.swisaif.tayef.domain.catalog.CatalogLayoutBuilder
import fr.swisaif.tayef.domain.catalog.GroupId
import fr.swisaif.tayef.domain.catalog.GroupSpec
import fr.swisaif.tayef.server.ErrorBody
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.sessionToken
import fr.swisaif.tayef.server.auth.unauthorized
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.Base64

/** Un filtre d'un groupe : identifiants et nom du fournisseur ; le web fabrique ses libellés (aucun texte d'interface ici). */
@Serializable
data class FilterView(val id: String, val dimension: String, val key: String? = null, val categoryName: String? = null, val itemCount: Int)

/** Un groupe de la navigation (`GroupId.key` stable, jamais un libellé). */
@Serializable
data class GroupView(
    val id: String,
    val itemCount: Int,
    val filters: List<FilterView>,
    /** Le groupe laisse choisir entre ajouts récents et ordre du fournisseur (`order=source`). */
    val orderChoice: Boolean,
    /** Ordre du groupe : `recent`, `source` ou `rating` (« Les mieux notés » : imposé). */
    val order: String,
)

@Serializable
data class BrowseStructure(val type: String, val groups: List<GroupView>)

@Serializable
data class BrowsePage(val items: List<CatalogItemView>, val next: String? = null)

sealed interface BrowseItemsResult {
    class Page(val page: BrowsePage) : BrowseItemsResult
    data object NoSubscription : BrowseItemsResult
    data object UnknownGroup : BrowseItemsResult
    data object InvalidFilter : BrowseItemsResult
    data object InvalidOrder : BrowseItemsResult
    data object InvalidCursor : BrowseItemsResult
}

private fun ContentType.section(): CatalogSection = when (this) {
    ContentType.LIVE -> CatalogSection.LIVE
    ContentType.MOVIE -> CatalogSection.MOVIE
    ContentType.SERIES -> CatalogSection.SERIES
}

private fun CatalogSection.contentType(): ContentType = when (this) {
    CatalogSection.LIVE -> ContentType.LIVE
    CatalogSection.MOVIE -> ContentType.MOVIE
    CatalogSection.SERIES -> ContentType.SERIES
}

private fun ItemOrder.apiName(): String = name.lowercase()

/**
 * Navigation du catalogue d'un compte (ticket #167, ADR-151-09) : les **mêmes fonctions de `shared` que la box** font les groupes
 * (`CatalogLayoutBuilder`, ordre des raccourcis par `BrowseQueries.shortcuts`) et la requête d'un groupe
 * (`BrowseQueries.query`) ; le serveur fournit leurs entrées (catégories du fournisseur dans son ordre, effectifs par catégorie,
 * notes, rattrapage) et traduit la requête en SQL, sans rien réécrire de la règle.
 *
 * Variantes et langues comme la box (ticket #210, [Visibility]) : une seule entrée par groupe de variantes et, pour les films et
 * les séries, les langues affichées ([languages], les titres de langue inconnue le sont toujours ; `null` = toutes).
 *
 * **Pas encore** (voir le ticket #210) : catégories masquées par l'utilisateur, réglage « autres langues » par compte, favoris et
 * récentes.
 */
class BrowseService(
    private val catalog: CatalogStore,
    private val store: BrowseStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val languages: Set<String>? = Visibility.DEFAULT_LANGUAGES,
) {
    suspend fun structure(accountId: Long, section: CatalogSection): BrowseStructure? = withContext(io) {
        val sourceId = catalog.activeSourceId(accountId) ?: return@withContext null
        val layout = layout(sourceId, section)
        val shortcuts = BrowseQueries.shortcuts(BrowseFamily.of(section.contentType()), mapOf(section.contentType() to layout))
        BrowseStructure(section.apiName, shortcuts.mapNotNull { it.spec }.map { it.view() })
    }

    suspend fun items(
        accountId: Long,
        section: CatalogSection,
        groupKey: String,
        filterIds: List<String>,
        order: String?,
        after: String?,
        limit: Int,
    ): BrowseItemsResult = withContext(io) {
        val sourceId = catalog.activeSourceId(accountId) ?: return@withContext BrowseItemsResult.NoSubscription
        val type = section.contentType()
        val groupId = GroupId.entries.firstOrNull { it.key == groupKey && it.type == type } ?: return@withContext BrowseItemsResult.UnknownGroup
        val spec = layout(sourceId, section).group(groupId) ?: return@withContext BrowseItemsResult.UnknownGroup

        // Un filtre par dimension, parmi ceux que le groupe propose.
        val chosen = filterIds.map { id -> spec.filters.firstOrNull { it.id == id } ?: return@withContext BrowseItemsResult.InvalidFilter }
        if (chosen.map { it.dimension }.toSet().size != chosen.size) return@withContext BrowseItemsResult.InvalidFilter
        val selection = BrowseSelection(group = groupId, options = chosen.associate { it.dimension to it.id })

        // Seul choix d'ordre de la box : « Ordre de la source » (les mieux notés imposent le leur ; le Direct suit la source).
        val chosenOrder = when (order) {
            null -> null
            "source" -> BrowseQueries.chosenOrder(spec, sourceOrder = true) ?: return@withContext BrowseItemsResult.InvalidOrder
            else -> return@withContext BrowseItemsResult.InvalidOrder
        }
        val query = BrowseQueries.query(sourceId, selection, spec, emptySet(), chosenOrder) ?: return@withContext BrowseItemsResult.UnknownGroup

        val visibility = Visibility.listing(section, query.catchUpOnly, languages)
        val binding = cursorBinding(section, groupKey, filterIds, query.order, visibility)
        val cursor = if (after == null) null else (Cursor.decode(after, binding, query.order, section) ?: return@withContext BrowseItemsResult.InvalidCursor)
        val rows = store.page(
            sourceId, section, query.categories, query.ratedOnly, query.catchUpOnly, query.priorityCategoryIds, query.order, cursor, limit + 1, visibility,
        )
        val page = rows.take(limit)
        val next = if (rows.size > limit) Cursor.encode(binding, page.last().sortKey) else null
        BrowseItemsResult.Page(BrowsePage(page.map { catalogItemView(section, it.id, it.name, it.image, it.extension, it.variantCount) }, next))
    }

    private fun layout(sourceId: String, section: CatalogSection) = CatalogLayoutBuilder.build(
        section.contentType(),
        store.categories(sourceId, section),
        store.categoryCounts(sourceId, section, Visibility.categoryCounts(section, languages)),
        ratedCount = if (section == CatalogSection.MOVIE) store.ratedCount(sourceId, section, Visibility.ratedCount(section, languages)) else 0,
        catchUpCounts = if (section == CatalogSection.LIVE) store.catchUpCounts(sourceId) else emptyMap(),
    )

    private fun GroupSpec.view() = GroupView(
        id = id.key,
        itemCount = itemCount,
        filters = filters.map { FilterView(it.id, it.dimension.name.lowercase(), it.key?.id, it.categoryName, it.itemCount) },
        orderChoice = BrowseQueries.offersOrderChoice(this),
        order = (order ?: BrowseQueries.defaultOrder(id.type)).apiName(),
    )

    /** Empreinte de ce qui définit la liste (section, groupe, filtres, ordre, visibilité) : un curseur ne sert que pour sa propre liste. */
    private fun cursorBinding(section: CatalogSection, group: String, filters: List<String>, order: ItemOrder, visibility: Visibility): String {
        val text = listOf(section.apiName, group, filters.sorted().joinToString(","), order.name, visibility.fingerprint).joinToString("|")
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }
    }

    /**
     * Curseur opaque : empreinte de la liste et clé de tri de la dernière ligne vue. Toute valeur illisible, de la mauvaise
     * liste ou trop longue donne `null` (400), jamais une erreur du serveur.
     */
    private object Cursor {
        private const val MAX = 400

        fun encode(binding: String, key: List<String>): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString((listOf(binding) + key).joinToString("\u001f").toByteArray(Charsets.UTF_8))

        fun decode(raw: String, binding: String, order: ItemOrder, section: CatalogSection): List<String>? {
            if (raw.isEmpty() || raw.length > MAX) return null
            val parts = try {
                String(Base64.getUrlDecoder().decode(raw), Charsets.UTF_8).split('\u001f')
            } catch (e: IllegalArgumentException) {
                return null
            }
            if (parts.size < 2 || parts[0] != binding) return null
            val key = parts.drop(1)
            // Forme attendue de la clé selon l'ordre : priorité, [titre | note, date | date], position.
            val kinds = when {
                order == ItemOrder.SOURCE || section == CatalogSection.LIVE && order != ItemOrder.TITLE -> listOf('i', 'i')
                order == ItemOrder.TITLE -> listOf('i', 's', 'i')
                order == ItemOrder.RATING -> listOf('i', 'd', 'l', 'i')
                else -> listOf('i', 'l', 'i')
            }
            if (key.size != kinds.size) return null
            val valid = key.zip(kinds).all { (value, kind) ->
                when (kind) {
                    'i' -> value.toIntOrNull() != null
                    'l' -> value.toLongOrNull() != null
                    'd' -> value.toDoubleOrNull()?.isFinite() == true
                    else -> value.length <= 600
                }
            }
            return key.takeIf { valid }
        }
    }
}

/**
 * `GET /api/me/browse/{live|movie|series}` : groupes et filtres (ids, effectifs). `GET /api/me/browse/{type}/items?group=…
 * &filter=…&order=source&after=…&limit=…` : page d'un groupe, `limit` de 1 à 100 (30 par défaut), curseur opaque `next`.
 * Session obligatoire (compte actif) ; erreurs 400 neutres (jamais la saisie) ; groupe inconnu 404.
 */
fun Route.browseRoutes(auth: AuthService, browse: BrowseService) {
    get("/api/me/browse/{type}") {
        val account = auth.current(call.sessionToken()) ?: return@get call.unauthorized()
        val section = sectionOf(call.parameters["type"]) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody("not_found"))
        call.respond(browse.structure(account.id, section) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody("no_subscription")))
    }
    get("/api/me/browse/{type}/items") {
        val account = auth.current(call.sessionToken()) ?: return@get call.unauthorized()
        val section = sectionOf(call.parameters["type"]) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody("not_found"))
        val q = call.request.queryParameters
        val limit = q["limit"]?.let { it.toIntOrNull()?.takeIf { n -> n in 1..MAX_LIMIT } ?: -1 } ?: DEFAULT_LIMIT
        val group = q["group"]
        val filters = q.getAll("filter").orEmpty()
        if (group == null || limit < 0 || filters.size > MAX_FILTERS || filters.any { it.isEmpty() || it.length > MAX_FILTER_LENGTH }) {
            return@get call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_browse"))
        }
        when (val result = browse.items(account.id, section, group, filters, q["order"], q["after"], limit)) {
            is BrowseItemsResult.Page -> call.respond(result.page)
            BrowseItemsResult.NoSubscription -> call.respond(HttpStatusCode.NotFound, ErrorBody("no_subscription"))
            BrowseItemsResult.UnknownGroup -> call.respond(HttpStatusCode.NotFound, ErrorBody("unknown_group"))
            BrowseItemsResult.InvalidFilter -> call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_filter"))
            BrowseItemsResult.InvalidOrder -> call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_order"))
            BrowseItemsResult.InvalidCursor -> call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_cursor"))
        }
    }
}

private const val DEFAULT_LIMIT = 30
private const val MAX_LIMIT = 100
private const val MAX_FILTERS = 6
private const val MAX_FILTER_LENGTH = 200
