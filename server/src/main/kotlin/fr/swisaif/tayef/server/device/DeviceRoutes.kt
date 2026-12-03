package fr.swisaif.tayef.server.device

import fr.swisaif.tayef.server.ErrorBody
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.forbidden
import fr.swisaif.tayef.server.auth.sameOrigin
import fr.swisaif.tayef.server.auth.sessionToken
import fr.swisaif.tayef.server.auth.unauthorized
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import java.time.Instant

/** Demande de code de la box : un nom d'appareil facultatif (affiché à l'utilisateur au moment de valider). */
@Serializable
class DeviceCodeRequest(val name: String? = null)

/** Les deux codes sont des secrets de courte durée : jamais dans un journal. */
@Serializable
class DeviceCodeResponse(val deviceCode: String, val userCode: String, val expiresIn: Int, val interval: Int) {
    override fun toString(): String = "DeviceCodeResponse(<masqué>)"
}

@Serializable
class DeviceApproveRequest(val userCode: String) {
    override fun toString(): String = "DeviceApproveRequest(<masqué>)"
}

@Serializable
data class DeviceApproved(val device: String)

@Serializable
class DeviceTokenRequest(val deviceCode: String) {
    override fun toString(): String = "DeviceTokenRequest(<masqué>)"
}

@Serializable
class DeviceTokenResponse(val token: String) {
    override fun toString(): String = "DeviceTokenResponse(<masqué>)"
}

/** Une box connectée : jamais le jeton ni son empreinte. */
@Serializable
data class DeviceView(val id: Long, val name: String, val createdAt: String, val lastUsedAt: String?)

/** Ce que la box apprend d'elle-même avec son jeton. */
@Serializable
data class DeviceMe(val accountId: Long, val email: String, val device: String)

/**
 * Connexion de la box par code affiché (ticket #171) :
 * - `POST /api/device/code` (box, sans session) → `{deviceCode, userCode, expiresIn, interval}` ;
 * - `POST /api/device/approve` (navigateur connecté, origine du site) avec le code affiché ;
 * - `POST /api/device/token` (sondage de la box) → `authorization_pending`, `slow_down`, `expired_token`, `access_denied` ou
 *   `{token}` **une seule fois** ;
 * - `GET /api/device/me` (`Authorization: Bearer`) ; les routes de synchronisation (#170) s'authentifient de la même façon ;
 * - `GET /api/me/devices` et `DELETE /api/me/devices/{id}` (session) : liste et révocation des box du compte.
 *
 * Les routes de la box n'ont pas d'en-tête `Origin` (client hors navigateur) : elles ne passent pas par `sameOrigin`, mais
 * sont limitées en nombre d'appels ([DeviceService]). Codes et jetons voyagent dans le corps ou l'en-tête, jamais dans le
 * chemin, et les réponses qui en portent ne sont jamais mises en cache.
 */
fun Route.deviceRoutes(auth: AuthService, devices: DeviceService, publicOrigin: String) {
    route("/api/device") {
        post("/code") {
            val body = call.receive<DeviceCodeRequest>()
            when (val result = devices.createCode(body.name)) {
                is CodeResult.Created -> {
                    call.noStore()
                    val code = result.code
                    call.respond(DeviceCodeResponse(code.deviceCode, code.userCode, code.expiresInSeconds, code.intervalSeconds))
                }
                CodeResult.TooMany -> {
                    call.response.header(HttpHeaders.RetryAfter, "60")
                    call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too_many_requests"))
                }
            }
        }
        post("/approve") {
            if (!call.sameOrigin(publicOrigin)) return@post call.forbidden()
            val account = auth.current(call.sessionToken()) ?: return@post call.unauthorized()
            val body = call.receive<DeviceApproveRequest>()
            when (val result = devices.approve(account.id, body.userCode)) {
                is ApproveResult.Approved -> call.respond(DeviceApproved(result.deviceName))
                ApproveResult.Malformed -> call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_code"))
                ApproveResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorBody("code_not_found"))
                is ApproveResult.TooManyAttempts -> {
                    call.response.header(HttpHeaders.RetryAfter, ((result.retryAfterMs + 999) / 1000).toString())
                    call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too_many_attempts"))
                }
            }
        }
        post("/token") {
            val body = call.receive<DeviceTokenRequest>()
            call.noStore()
            when (val result = devices.poll(body.deviceCode)) {
                is TokenResult.Granted -> call.respond(DeviceTokenResponse(result.token))
                TokenResult.Pending -> call.respond(HttpStatusCode.BadRequest, ErrorBody("authorization_pending"))
                TokenResult.SlowDown -> call.respond(HttpStatusCode.BadRequest, ErrorBody("slow_down"))
                TokenResult.Expired -> call.respond(HttpStatusCode.BadRequest, ErrorBody("expired_token"))
                TokenResult.Denied -> call.respond(HttpStatusCode.Forbidden, ErrorBody("access_denied"))
            }
        }
        get("/me") {
            when (val result = devices.authenticate(call.bearerToken())) {
                is DeviceAuth.Valid -> call.respond(DeviceMe(result.session.accountId, result.session.email, result.session.deviceName))
                DeviceAuth.Invalid -> call.unauthorized()
                DeviceAuth.TooMany -> {
                    call.response.header(HttpHeaders.RetryAfter, "60")
                    call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too_many_requests"))
                }
            }
        }
        delete("/me") {
            call.noStore()
            when (devices.unlink(call.bearerToken())) {
                DeviceUnlinkResult.Revoked -> call.respond(HttpStatusCode.NoContent)
                DeviceUnlinkResult.Invalid -> call.unauthorized()
                DeviceUnlinkResult.TooMany -> {
                    call.response.header(HttpHeaders.RetryAfter, "60")
                    call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too_many_requests"))
                }
            }
        }
    }
    route("/api/me/devices") {
        get {
            val account = auth.current(call.sessionToken()) ?: return@get call.unauthorized()
            call.respond(devices.devices(account.id).map { DeviceView(it.id, it.name, iso(it.createdAtMs), it.lastUsedAtMs?.let(::iso)) })
        }
        delete("/{id}") {
            if (!call.sameOrigin(publicOrigin)) return@delete call.forbidden()
            val account = auth.current(call.sessionToken()) ?: return@delete call.unauthorized()
            val id = call.parameters["id"]?.toLongOrNull()
            if (id == null || !devices.revoke(account.id, id)) return@delete call.respond(HttpStatusCode.NotFound, ErrorBody("not_found"))
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

/** Jeton d'un en-tête `Authorization: Bearer <jeton>` (schéma insensible à la casse), ou `null`. */
internal fun ApplicationCall.bearerToken(): String? {
    val header = request.headers[HttpHeaders.Authorization] ?: return null
    val parts = header.trim().split(' ', limit = 2)
    if (parts.size != 2 || !parts[0].equals("Bearer", ignoreCase = true)) return null
    return parts[1].trim().takeIf { it.isNotEmpty() }
}

private fun ApplicationCall.noStore() = response.header(HttpHeaders.CacheControl, "no-store")

private fun iso(ms: Long) = Instant.ofEpochMilli(ms).toString()
