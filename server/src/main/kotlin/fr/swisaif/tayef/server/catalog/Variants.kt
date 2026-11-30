package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.domain.catalog.DisplayTitle
import fr.swisaif.tayef.domain.catalog.TitleVersions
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

/**
 * Une entrée d'un groupe de variantes (ticket #214) : les champs d'un élément de liste ([CatalogItemView], dont la **référence**
 * d'image, jamais l'adresse du fournisseur) et son [label] : « FR », « AR · 4K » pour une version d'une œuvre (`VersionChoice` de
 * la box : `TitleVersions.label`, à défaut le titre affiché) ; le nom d'origine pour une chaîne (`VariantsDialog` : un libellé de
 * qualité n'est qu'un libellé, aucun flux n'est testé).
 */
@Serializable
data class VariantView(
    val id: String,
    val type: String,
    val title: String,
    val displayTitle: String,
    val badges: List<String> = emptyList(),
    val label: String,
    val image: String? = null,
    val extension: String? = null,
)

@Serializable
data class VariantsResponse(val items: List<VariantView>)

sealed interface VariantsResult {
    data class Found(val items: List<VariantView>) : VariantsResult
    data object NoSubscription : VariantsResult
    data object NotFound : VariantsResult
}

/**
 * Variantes d'une chaîne et versions d'une œuvre (ticket #214, ADR-151-11), comme la box (`channelVariants`, `titleVersions`) : les
 * entrées du même groupe que l'élément demandé, **lui compris**, dans l'ordre du fournisseur ; vide quand il n'a pas de clé de
 * variante. Films et séries dans les langues affichées ([languages], sans regroupement : une version masquée n'en cache pas une
 * autre), le Direct sans filtre de langue. Limitée à la copie de l'**abonnement actif du compte**.
 */
class VariantsService(
    private val store: CatalogStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val languages: Set<String>? = Visibility.DEFAULT_LANGUAGES,
) {
    suspend fun variants(accountId: Long, section: CatalogSection, id: String): VariantsResult = withContext(io) {
        val sourceId = store.activeSourceId(accountId) ?: return@withContext VariantsResult.NoSubscription
        // Un identifiant de la source ne contient jamais le caractère nul (`clean`) : il n'existe pas, et PostgreSQL refuse ce caractère dans un texte.
        if ('\u0000' in id) return@withContext VariantsResult.NotFound
        val hits = store.variants(sourceId, section, id, Visibility.versions(section, languages)) ?: return@withContext VariantsResult.NotFound
        VariantsResult.Found(hits.map { hit -> view(section, hit) })
    }

    private fun view(section: CatalogSection, hit: VariantHit): VariantView {
        val item = catalogItemView(section, hit.id, hit.name, hit.image, hit.extension)
        val label = if (section == CatalogSection.LIVE) hit.name else TitleVersions.label(hit.name) ?: DisplayTitle.of(hit.name).text
        return VariantView(item.id, item.type, item.title, item.displayTitle, item.badges, label, item.image, item.extension)
    }
}

/**
 * `GET /api/me/variants/{live|movie|series}/{id}` (ticket #214) : session obligatoire (compte actif) ; 400 si l'identifiant est vide
 * ou trop long ; 404 si le type est inconnu, sans abonnement actif (`no_subscription`) ou si l'élément n'est pas dans la copie
 * (`not_found`) ; `200` avec une liste vide quand l'élément n'a pas d'autre version (la box ne distingue pas les deux : ici le
 * serveur les distingue). Jamais l'identifiant demandé dans une erreur.
 */
fun Route.variantsRoutes(auth: AuthService, variants: VariantsService) {
    get("/api/me/variants/{type}/{id}") {
        val account = auth.current(call.sessionToken()) ?: return@get call.unauthorized()
        val section = sectionOf(call.parameters["type"]) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody("not_found"))
        val id = call.parameters["id"]
        if (id.isNullOrEmpty() || id.length > MAX_ID) return@get call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_variants"))
        when (val result = variants.variants(account.id, section, id)) {
            is VariantsResult.Found -> call.respond(VariantsResponse(result.items))
            VariantsResult.NoSubscription -> call.respond(HttpStatusCode.NotFound, ErrorBody("no_subscription"))
            VariantsResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorBody("not_found"))
        }
    }
}
