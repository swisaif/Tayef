package fr.swisaif.tayef.server.subscription

import fr.swisaif.tayef.server.ErrorBody
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.forbidden
import fr.swisaif.tayef.server.auth.sameOrigin
import fr.swisaif.tayef.server.auth.sessionToken
import fr.swisaif.tayef.server.auth.unauthorized
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import java.time.Instant

/** Saisie de l'abonnement. Le corps ne quitte jamais cette route : il n'est ni renvoyé ni journalisé. */
@Serializable
class SubscriptionRequest(val serverUrl: String, val username: String, val password: String) {
    override fun toString(): String = "SubscriptionRequest(<masqué>)"
}

/** Seul « configuré ou non » et la date de dernière écriture sortent : jamais l'adresse, l'utilisateur ni le mot de passe. */
@Serializable
data class SubscriptionView(
    val configured: Boolean,
    val updatedAt: String? = null,
    /** Dernière vérification chez le fournisseur, date d'expiration et connexions simultanées annoncées (si connues). */
    val checkedAt: String? = null,
    val expiresAt: String? = null,
    val maxConnections: Int? = null,
)

private fun SubscriptionState.view() = SubscriptionView(
    configured,
    updatedAtMs?.let(::iso),
    checkedAtMs?.let(::iso),
    expiresAtMs?.let(::iso),
    maxConnections,
)

private fun iso(ms: Long) = Instant.ofEpochMilli(ms).toString()

/**
 * Routes de l'abonnement Xtream de l'utilisateur connecté (ticket #160) : `GET`, `PUT` (enregistre ou remplace) et `DELETE`
 * sur `/api/subscription`. Session obligatoire (compte actif) ; les écritures viennent de l'origine du site seulement.
 */
fun Route.subscriptionRoutes(auth: AuthService, subscriptions: SubscriptionService, publicOrigin: String) {
    route("/api/subscription") {
        get {
            val account = auth.current(call.sessionToken()) ?: return@get call.unauthorized()
            call.respond(subscriptions.state(account.id).view())
        }
        put {
            if (!call.sameOrigin(publicOrigin)) return@put call.forbidden()
            val account = auth.current(call.sessionToken()) ?: return@put call.unauthorized()
            val body = call.receive<SubscriptionRequest>()
            // Le fournisseur est interrogé avant d'enregistrer ; un refus n'écrit rien et ne répète aucun message d'origine.
            when (val result = subscriptions.save(account.id, body.serverUrl, body.username, body.password)) {
                is SaveResult.Saved -> call.respond(result.state.view())
                SaveResult.InvalidInput -> call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_subscription"))
                is SaveResult.Rejected -> call.respond(
                    if (result.reason == Rejection.UNREACHABLE) HttpStatusCode.BadGateway else HttpStatusCode.UnprocessableEntity,
                    ErrorBody(result.reason.code),
                )
                SaveResult.TooMany -> call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too_many_requests"))
                SaveResult.Busy -> {
                    call.response.header(HttpHeaders.RetryAfter, "2")
                    call.respond(HttpStatusCode.ServiceUnavailable, ErrorBody("busy"))
                }
            }
        }
        delete {
            if (!call.sameOrigin(publicOrigin)) return@delete call.forbidden()
            val account = auth.current(call.sessionToken()) ?: return@delete call.unauthorized()
            subscriptions.delete(account.id)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
