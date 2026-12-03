package fr.swisaif.tayef.server.auth

import fr.swisaif.tayef.server.ErrorBody
import fr.swisaif.tayef.server.subscription.SubscriptionChangeListener
import io.ktor.http.Cookie
import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable

@Serializable
data class AccountRequest(val email: String, val password: String)

@Serializable
data class AccountView(val id: Long, val email: String, val role: String, val status: String)

/** Une page de la liste des comptes : [next] = `after` de la page suivante, `null` sur la dernière (ticket #161). */
@Serializable
data class AccountPageView(val items: List<AccountView>, val next: Long?)

@Serializable
data class AccountRequested(val status: String = "requested")

@Serializable
data class Revoked(val revoked: Int)

fun Account.view() = AccountView(id, email, role.db, status.db)

/** Nom du cookie de session : le préfixe `__Host-` impose `Secure`, `Path=/` et aucun domaine (navigateurs récents). */
const val SESSION_COOKIE = "__Host-tayef_session"

/**
 * Routes des comptes (ticket #157).
 *
 * **Requêtes d'un autre site** : toute requête qui modifie quelque chose (`POST`, `PUT`, `PATCH`, `DELETE`) doit venir
 * de [publicOrigin] (en-tête `Origin`) quand elle porte le cookie de session ; sans cookie (demande de compte, connexion),
 * une origine présente et différente est refusée aussi. Avec le cookie `SameSite=Strict` et le corps JSON obligatoire.
 */
fun Route.authRoutes(auth: AuthService, publicOrigin: String, guard: ClientGuard? = null, catalog: SubscriptionChangeListener? = null) {
    route("/api") {
        post("/accounts") {
            if (!call.sameOrigin(publicOrigin)) return@post call.forbidden()
            // Limite par client réel (#162) : chaque demande compte, acceptée ou non ; même réponse que le plafond global.
            guard?.let { g ->
                val key = g.clientKey(call)
                val wait = g.requests.waitMs(key)
                if (wait > 0) return@post call.tooMany(wait, "too_many_requests")
                g.requests.hit(key)
            }
            val body = call.receive<AccountRequest>()
            when (auth.request(body.email, body.password)) {
                AuthService.RequestResult.ACCEPTED -> call.respond(HttpStatusCode.Accepted, AccountRequested())
                AuthService.RequestResult.INVALID -> call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_account_request"))
                AuthService.RequestResult.TOO_MANY -> call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too_many_requests"))
                AuthService.RequestResult.BUSY -> call.busy()
            }
        }
        post("/session") {
            if (!call.sameOrigin(publicOrigin)) return@post call.forbidden()
            // Limite par client réel (#162), vérifiée avant tout calcul d'Argon2id ; même réponse que la limite par adresse.
            val clientKey = guard?.clientKey(call)
            if (guard != null && clientKey != null) {
                val wait = guard.logins.waitMs(clientKey)
                if (wait > 0) return@post call.tooMany(wait, "too_many_attempts")
            }
            val body = call.receive<AccountRequest>()
            val result = auth.login(body.email, body.password)
            if (guard != null && clientKey != null && (result == LoginResult.Invalid || result is LoginResult.TooManyAttempts)) {
                guard.logins.hit(clientKey)
            }
            when (result) {
                is LoginResult.Success -> {
                    call.response.cookies.append(sessionCookie(result.token, maxAge = (auth.sessionTtlMs / 1000).toInt()))
                    call.respond(HttpStatusCode.OK, result.account.view())
                }
                LoginResult.Invalid -> call.respond(HttpStatusCode.Unauthorized, ErrorBody("invalid_credentials"))
                is LoginResult.NotActive -> call.respond(HttpStatusCode.Forbidden, ErrorBody(result.status.db))
                is LoginResult.TooManyAttempts -> {
                    call.response.header(HttpHeaders.RetryAfter, ((result.retryAfterMs + 999) / 1000).toString())
                    call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too_many_attempts"))
                }
                LoginResult.Busy -> call.busy()
            }
        }
        delete("/session") {
            if (!call.sameOrigin(publicOrigin)) return@delete call.forbidden()
            auth.logout(call.sessionToken())
            call.response.cookies.append(sessionCookie("", maxAge = 0))
            call.respond(HttpStatusCode.NoContent)
        }
        get("/me") {
            val account = auth.current(call.sessionToken()) ?: return@get call.unauthorized()
            call.respond(account.view())
        }
        route("/admin/accounts") {
            get {
                call.admin(auth) ?: return@get
                // Paramètre illisible : 400 sans jamais renvoyer ni journaliser la valeur reçue (ticket #161).
                val query = call.request.queryParameters
                val status = query["status"]?.let { raw ->
                    AccountStatus.entries.firstOrNull { it.db == raw } ?: return@get call.badRequest("invalid_status")
                }
                val limit = query["limit"]?.let { raw ->
                    raw.toIntOrNull()?.takeIf { it in 1..MAX_PAGE_SIZE } ?: return@get call.badRequest("invalid_limit")
                } ?: DEFAULT_PAGE_SIZE
                val after = query["after"]?.let { raw ->
                    raw.toLongOrNull()?.takeIf { it >= 0 } ?: return@get call.badRequest("invalid_after")
                } ?: 0L
                val page = auth.accounts(status, after, limit)
                call.respond(AccountPageView(page.items.map { it.view() }, page.next))
            }
            post("/{id}/approve") { call.decide(auth, publicOrigin, AccountStatus.ACTIVE) }
            post("/{id}/refuse") { call.decide(auth, publicOrigin, AccountStatus.REFUSED) }
            post("/{id}/suspend") { call.decide(auth, publicOrigin, AccountStatus.SUSPENDED) }
            // Suppression du compte (#216) : réponse vide, aucune donnée du compte supprimé.
            delete("/{id}") {
                if (!call.sameOrigin(publicOrigin)) return@delete call.forbidden()
                call.admin(auth) ?: return@delete
                val id = call.parameters["id"]?.toLongOrNull() ?: return@delete call.notFound()
                when (auth.deleteAccount(id, catalog)) {
                    Decision.DONE -> call.respond(HttpStatusCode.NoContent)
                    Decision.NOT_FOUND -> call.notFound()
                    Decision.LAST_ADMIN -> call.respond(HttpStatusCode.Conflict, ErrorBody("last_admin"))
                }
            }
            post("/{id}/sessions/revoke") {
                if (!call.sameOrigin(publicOrigin)) return@post call.forbidden()
                call.admin(auth) ?: return@post
                val id = call.parameters["id"]?.toLongOrNull() ?: return@post call.notFound()
                val revoked = auth.revokeSessions(id) ?: return@post call.notFound()
                call.respond(Revoked(revoked))
            }
        }
    }
}

private suspend fun ApplicationCall.decide(auth: AuthService, publicOrigin: String, status: AccountStatus) {
    if (!sameOrigin(publicOrigin)) return forbidden()
    admin(auth) ?: return
    val id = parameters["id"]?.toLongOrNull() ?: return notFound()
    when (auth.decide(id, status)) {
        Decision.DONE -> auth.account(id)?.let { respond(it.view()) } ?: notFound()
        Decision.NOT_FOUND -> notFound()
        Decision.LAST_ADMIN -> respond(HttpStatusCode.Conflict, ErrorBody("last_admin"))
    }
}

/** 429 avec `Retry-After` (secondes, arrondi au-dessus) et un code neutre. */
private suspend fun ApplicationCall.tooMany(waitMs: Long, code: String) {
    response.header(HttpHeaders.RetryAfter, ((waitMs + 999) / 1000).toString())
    respond(HttpStatusCode.TooManyRequests, ErrorBody(code))
}

/** Administrateur actif de la session, ou réponse 401 / 403 déjà envoyée et `null`. */
private suspend fun ApplicationCall.admin(auth: AuthService): Account? {
    val account = auth.current(sessionToken())
    when {
        account == null -> unauthorized()
        account.role != AccountRole.ADMIN -> forbidden()
        else -> return account
    }
    return null
}

internal fun ApplicationCall.sessionToken(): String? = request.cookies[SESSION_COOKIE, CookieEncoding.RAW]

/**
 * Vrai si la requête peut modifier quelque chose : origine attendue, ou absente sur une requête sans cookie de session
 * (client hors navigateur). Les lectures (`GET`) ne sont pas concernées.
 */
internal fun ApplicationCall.sameOrigin(publicOrigin: String): Boolean {
    if (request.httpMethod == HttpMethod.Get || request.httpMethod == HttpMethod.Head) return true
    val origin = request.headers[HttpHeaders.Origin]
    return when {
        origin != null -> origin == publicOrigin
        else -> sessionToken() == null
    }
}

private fun sessionCookie(token: String, maxAge: Int) = Cookie(
    name = SESSION_COOKIE,
    value = token,
    encoding = CookieEncoding.RAW,
    maxAge = maxAge,
    path = "/",
    secure = true,
    httpOnly = true,
    extensions = mapOf("SameSite" to "Strict"),
)

internal suspend fun ApplicationCall.unauthorized() = respond(HttpStatusCode.Unauthorized, ErrorBody("unauthorized"))

internal suspend fun ApplicationCall.forbidden() = respond(HttpStatusCode.Forbidden, ErrorBody("forbidden"))

private suspend fun ApplicationCall.notFound() = respond(HttpStatusCode.NotFound, ErrorBody("not_found"))

/** 400 avec un code fixe : jamais la valeur reçue. */
private suspend fun ApplicationCall.badRequest(code: String) = respond(HttpStatusCode.BadRequest, ErrorBody(code))

private suspend fun ApplicationCall.busy() {
    response.header(HttpHeaders.RetryAfter, "2")
    respond(HttpStatusCode.ServiceUnavailable, ErrorBody("busy"))
}

