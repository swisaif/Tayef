package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.server.ErrorBody
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.forbidden
import fr.swisaif.tayef.server.auth.sameOrigin
import fr.swisaif.tayef.server.auth.sessionToken
import fr.swisaif.tayef.server.auth.unauthorized
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import java.time.Instant

/**
 * État de la copie du catalogue : jamais d'adresse, de chaîne ni de message du fournisseur. [failure] : code neutre
 * (`invalid_credentials`, `unreachable`, `blocked_address`, `empty_answer`, `too_large`…), seulement si la dernière tentative a échoué.
 * Les effectifs sont ceux de la **copie** (toutes les lignes reçues du fournisseur, variantes et autres langues comprises), pas ceux
 * des listes : ce sont des statistiques de synchronisation, hors de [Visibility].
 */
@Serializable
data class CatalogStatusView(
    val state: String,
    val lastSyncAt: String? = null,
    val liveCount: Int = 0,
    val movieCount: Int = 0,
    val seriesCount: Int = 0,
    val failure: String? = null,
)

@Serializable
data class RefreshAccepted(val state: String)

/**
 * Routes du catalogue de l'utilisateur connecté (ticket #164) : `GET /api/me/catalog/status` et
 * `POST /api/me/catalog/refresh` (au plus une fois toutes les 5 minutes). Session obligatoire (compte actif) ; l'écriture
 * vient de l'origine du site seulement.
 */
fun Route.catalogRoutes(auth: AuthService, catalog: CatalogSync, publicOrigin: String) {
    route("/api/me/catalog") {
        get("/status") {
            val account = auth.current(call.sessionToken()) ?: return@get call.unauthorized()
            val status = catalog.status(account.id) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody("no_subscription"))
            call.respond(
                CatalogStatusView(
                    status.state, status.lastSyncAtMs?.let { Instant.ofEpochMilli(it).toString() }, status.liveCount, status.movieCount,
                    status.seriesCount, status.lastFailure,
                ),
            )
        }
        post("/refresh") {
            if (!call.sameOrigin(publicOrigin)) return@post call.forbidden()
            val account = auth.current(call.sessionToken()) ?: return@post call.unauthorized()
            when (val result = catalog.refresh(account.id)) {
                RefreshResult.Started -> call.respond(HttpStatusCode.Accepted, RefreshAccepted("running"))
                RefreshResult.AlreadyRunning -> call.respond(HttpStatusCode.Accepted, RefreshAccepted("running"))
                RefreshResult.NoSubscription -> call.respond(HttpStatusCode.NotFound, ErrorBody("no_subscription"))
                is RefreshResult.TooSoon -> {
                    call.response.header(HttpHeaders.RetryAfter, ((result.retryAfterMs + 999) / 1000).toString())
                    call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too_many_requests"))
                }
            }
        }
    }
}
