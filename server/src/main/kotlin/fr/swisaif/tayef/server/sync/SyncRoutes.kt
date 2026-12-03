package fr.swisaif.tayef.server.sync

import fr.swisaif.tayef.server.ErrorBody
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.forbidden
import fr.swisaif.tayef.server.auth.sameOrigin
import fr.swisaif.tayef.server.auth.sessionToken
import fr.swisaif.tayef.server.auth.unauthorized
import fr.swisaif.tayef.server.device.DeviceAuth
import fr.swisaif.tayef.server.device.DeviceService
import fr.swisaif.tayef.server.device.bearerToken
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.route

/** Chemins de la synchronisation : seuls à accepter un corps plus grand (jusqu'à [SyncRules.MAX_ITEMS] écritures). */
val SYNC_PATHS = setOf("/api/me/progress", "/api/me/favorites")

/** Taille maximale d'un envoi de synchronisation (octets) : 200 écritures aux textes les plus longs permis. */
const val SYNC_MAX_BODY_BYTES = 1024L * 1024

/**
 * Routes de la reprise et des favoris de l'utilisateur connecté (ticket #170) :
 *
 * - `GET /api/me/progress?after=<curseur>&limit=<1..200>` / `PUT /api/me/progress` (`{"items":[…]}`) ;
 * - `GET /api/me/favorites?after=…` / `PUT /api/me/favorites`.
 *
 * Session web **ou jeton de box** (`Authorization: Bearer`, ticket #171) obligatoire, compte actif ; une écriture vient de
 * l'origine du site seulement quand elle porte le cookie de session (la box n'a pas d'en-tête `Origin`). Un jeton de box
 * présent prime sur le cookie. Sans abonnement → 409 `no_subscription`.
 */
fun Route.syncRoutes(auth: AuthService, sync: SyncService, publicOrigin: String, devices: DeviceService? = null) {
    route("/api/me/progress") {
        get {
            val accountId = call.accountId(auth, devices) ?: return@get
            val (after, limit) = call.cursor() ?: return@get call.badRequest("invalid_cursor")
            call.answer(sync.progress(accountId, after, limit))
        }
        put {
            if (!call.sameOrigin(publicOrigin)) return@put call.forbidden()
            val accountId = call.accountId(auth, devices) ?: return@put
            call.answer(sync.putProgress(accountId, call.receive<ProgressBatch>().items))
        }
    }
    route("/api/me/favorites") {
        get {
            val accountId = call.accountId(auth, devices) ?: return@get
            val (after, limit) = call.cursor() ?: return@get call.badRequest("invalid_cursor")
            call.answer(sync.favorites(accountId, after, limit))
        }
        put {
            if (!call.sameOrigin(publicOrigin)) return@put call.forbidden()
            val accountId = call.accountId(auth, devices) ?: return@put
            call.answer(sync.putFavorites(accountId, call.receive<FavoriteBatch>().items))
        }
    }
}

/**
 * Compte de la requête : jeton de box (compte actif et box non révoquée, appels limités) ou, sans jeton, session web.
 * Rend `null` après avoir répondu 401 (ou 429 pour trop d'appels d'un jeton).
 */
private suspend fun ApplicationCall.accountId(auth: AuthService, devices: DeviceService?): Long? {
    val bearer = bearerToken()
    if (bearer != null) {
        val deviceService = devices ?: return null.also { unauthorized() }
        return when (val result = deviceService.authenticate(bearer)) {
            is DeviceAuth.Valid -> result.session.accountId
            DeviceAuth.Invalid -> null.also { unauthorized() }
            DeviceAuth.TooMany -> null.also {
                response.header(HttpHeaders.RetryAfter, "60")
                respond(HttpStatusCode.TooManyRequests, ErrorBody("too_many_requests"))
            }
        }
    }
    return auth.current(sessionToken())?.id ?: null.also { unauthorized() }
}

/** `after` (≥ 0, défaut 0) et `limit` (1 à 200, défaut 200) ; `null` si l'un est illisible. */
private fun ApplicationCall.cursor(): Pair<Long, Int>? {
    val after = request.queryParameters["after"]?.let { raw -> raw.toLongOrNull()?.takeIf { it >= 0 } ?: return null } ?: 0L
    val limit = request.queryParameters["limit"]?.let { raw ->
        raw.toIntOrNull()?.takeIf { it in 1..SyncRules.MAX_ITEMS } ?: return null
    } ?: SyncRules.MAX_ITEMS
    return after to limit
}

private suspend inline fun <reified T : Any> ApplicationCall.answer(result: SyncResult<T>) = when (result) {
    is SyncResult.Done -> respond(result.value)
    SyncResult.NoSubscription -> respond(HttpStatusCode.Conflict, ErrorBody("no_subscription"))
    SyncResult.TooMany -> badRequest("too_many_items")
    SyncResult.Invalid -> badRequest("invalid_item")
}

private suspend fun ApplicationCall.badRequest(code: String) = respond(HttpStatusCode.BadRequest, ErrorBody(code))
