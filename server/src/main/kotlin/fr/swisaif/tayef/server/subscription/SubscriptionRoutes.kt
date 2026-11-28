package fr.swisaif.tayef.server.subscription

import fr.swisaif.tayef.server.ErrorBody
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.forbidden
import fr.swisaif.tayef.server.auth.sameOrigin
import fr.swisaif.tayef.server.auth.sessionToken
import fr.swisaif.tayef.server.auth.unauthorized
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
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
data class SubscriptionView(val configured: Boolean, val updatedAt: String? = null)

private fun SubscriptionState.view() = SubscriptionView(configured, updatedAtMs?.let { Instant.ofEpochMilli(it).toString() })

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
            if (!subscriptions.save(account.id, body.serverUrl, body.username, body.password)) {
                return@put call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_subscription"))
            }
            call.respond(subscriptions.state(account.id).view())
        }
        delete {
            if (!call.sameOrigin(publicOrigin)) return@delete call.forbidden()
            val account = auth.current(call.sessionToken()) ?: return@delete call.unauthorized()
            subscriptions.delete(account.id)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
