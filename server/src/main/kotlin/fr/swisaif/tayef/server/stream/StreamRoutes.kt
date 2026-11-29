package fr.swisaif.tayef.server.stream

import fr.swisaif.tayef.server.ErrorBody
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.sessionToken
import fr.swisaif.tayef.server.auth.unauthorized
import fr.swisaif.tayef.server.net.Upstream
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * `GET /stream/{live|movie|episode}/{id}` (ticket #169) : session obligatoire (compte actif). `Range` transmis au
 * fournisseur (une seule plage `bytes=début-fin`) ; réponse `200`, `206` ou `416` avec `Content-Length`, `Content-Range`,
 * `Accept-Ranges` et un `Content-Type` vidéo ; **aucun autre en-tête du fournisseur** (ni `Location`, ni `Server`, ni
 * cookie). Flux relayé au fil de l'eau, jamais gardé en mémoire ; arrêté dès que le navigateur coupe.
 */
fun Route.streamRoutes(auth: AuthService, relay: StreamRelay) {
    get("/stream/{kind}/{id}") {
        val account = auth.current(call.sessionToken()) ?: return@get call.unauthorized()
        val kind = StreamKind.of(call.parameters["kind"]) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody("not_found"))
        val range = call.request.headers[HttpHeaders.Range]?.let { raw ->
            raw.trim().takeIf { RANGE.matches(it) } ?: return@get call.respond(HttpStatusCode.RequestedRangeNotSatisfiable, ErrorBody("invalid_range"))
        }
        when (val result = relay.open(account.id, kind, call.parameters["id"].orEmpty(), range)) {
            is RelayResult.Open -> call.relay(result)
            RelayResult.NoSubscription -> call.respond(HttpStatusCode.Conflict, ErrorBody("no_subscription"))
            RelayResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorBody("not_found"))
            RelayResult.TooManyPlaybacks -> call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too_many_playbacks"))
            RelayResult.Blocked -> call.respond(HttpStatusCode.BadGateway, ErrorBody("blocked_address"))
            RelayResult.Unreachable -> call.respond(HttpStatusCode.BadGateway, ErrorBody("provider_unreachable"))
            RelayResult.Busy -> call.respond(HttpStatusCode.ServiceUnavailable, ErrorBody("busy"))
            is RelayResult.ProviderStatus ->
                if (result.status == 404) {
                    call.respond(HttpStatusCode.NotFound, ErrorBody("not_found"))
                } else {
                    call.respond(HttpStatusCode.BadGateway, ErrorBody("provider_refused"))
                }
        }
    }
}

private suspend fun ApplicationCall.relay(open: RelayResult.Open) {
    val content = RelayContent(open.upstream) { open.lease.release() }
    try {
        respond(content)
    } finally {
        content.close() // si le corps n'a jamais été écrit (erreur avant l'envoi), la connexion et la place sont rendues
    }
}

/** Corps relayé : en-têtes choisis, flux copié par blocs, contre-pression du navigateur respectée. */
private class RelayContent(private val upstream: Upstream, private val onClose: () -> Unit) : OutgoingContent.WriteChannelContent() {
    private val closed = AtomicBoolean(false)

    override val status: HttpStatusCode = HttpStatusCode.fromValue(upstream.status)
    override val contentType: ContentType = upstream.header(HttpHeaders.ContentType)?.let(::videoType) ?: ContentType.Application.OctetStream
    override val contentLength: Long? = upstream.contentLength.takeIf { it >= 0 }
    override val headers: Headers = Headers.build {
        upstream.header(HttpHeaders.ContentRange)?.trim()?.takeIf { CONTENT_RANGE.matches(it) }?.let { append(HttpHeaders.ContentRange, it) }
        if (upstream.header(HttpHeaders.AcceptRanges)?.trim() == "bytes" || upstream.status == 206) append(HttpHeaders.AcceptRanges, "bytes")
        append(HttpHeaders.CacheControl, "private, no-store")
    }

    override suspend fun writeTo(channel: ByteWriteChannel) {
        try {
            withContext(Dispatchers.IO) {
                val input = upstream.body
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    channel.writeFully(buffer, 0, n) // attend que le navigateur lise : contre-pression
                    channel.flush()
                }
            }
        } finally {
            close()
        }
    }

    fun close() {
        if (closed.compareAndSet(false, true)) {
            try {
                upstream.close()
            } finally {
                onClose()
            }
        }
    }
}

/** Type renvoyé au navigateur : vidéo ou audio du fournisseur, sinon `application/octet-stream` (jamais du HTML ni un script). */
private fun videoType(raw: String): ContentType? = runCatching { ContentType.parse(raw) }.getOrNull()
    ?.withoutParameters()
    ?.takeIf { it.contentType == "video" || it.contentType == "audio" }

private const val BUFFER = 64 * 1024
private val RANGE = Regex("^bytes=(\\d{1,15}-\\d{0,15}|-\\d{1,15})$")
private val CONTENT_RANGE = Regex("^bytes (\\d{1,15}-\\d{1,15}|\\*)/(\\d{1,15}|\\*)$")
