package fr.swisaif.tayef.server.images

import fr.swisaif.tayef.server.ErrorBody
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.sessionToken
import fr.swisaif.tayef.server.auth.unauthorized
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/**
 * `GET /img/{largeur}/{référence}` (ticket #168) : l'image réduite (JPEG) d'un élément **du catalogue du compte connecté**.
 * Session obligatoire (compte actif) ; largeur parmi [ImageService.WIDTHS] seulement (400 sinon) ; référence inconnue ou d'un
 * autre compte : 404 ; image du fournisseur refusée ou injoignable : 502 (le web montre son image par défaut). Réponse
 * `Cache-Control: private` : le navigateur la garde, aucun cache partagé ne la garde.
 */
fun Route.imageRoutes(auth: AuthService, images: ImageService) {
    get("/img/{w}/{ref}") {
        val account = auth.current(call.sessionToken()) ?: return@get call.unauthorized()
        val width = call.parameters["w"]?.toIntOrNull()?.takeIf { it in ImageService.WIDTHS }
            ?: return@get call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid_width"))
        when (val result = images.get(account.id, width, call.parameters["ref"].orEmpty())) {
            is ImageResult.Ok -> {
                call.response.header(HttpHeaders.CacheControl, "private, max-age=86400")
                call.respondBytes(result.bytes, ContentType.Image.JPEG)
            }
            ImageResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorBody("not_found"))
            ImageResult.Unavailable -> call.respond(HttpStatusCode.BadGateway, ErrorBody("image_unavailable"))
        }
    }
}
