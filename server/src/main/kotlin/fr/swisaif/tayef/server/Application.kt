package fr.swisaif.tayef.server

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.CannotTransformContentToTypeException
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.plugins.PayloadTooLargeException
import io.ktor.server.plugins.UnsupportedMediaTypeException
import io.ktor.server.plugins.bodylimit.RequestBodyLimit
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import fr.swisaif.tayef.server.auth.AuthService
import fr.swisaif.tayef.server.auth.ClientGuard
import fr.swisaif.tayef.server.auth.authRoutes
import fr.swisaif.tayef.server.catalog.CatalogSync
import fr.swisaif.tayef.server.catalog.BrowseService
import fr.swisaif.tayef.server.catalog.SearchService
import fr.swisaif.tayef.server.catalog.VariantsService
import fr.swisaif.tayef.server.catalog.browseRoutes
import fr.swisaif.tayef.server.catalog.variantsRoutes
import fr.swisaif.tayef.server.catalog.searchRoutes
import fr.swisaif.tayef.server.images.ImageService
import fr.swisaif.tayef.server.images.imageRoutes
import fr.swisaif.tayef.server.playtest.playbackTestRoutes
import fr.swisaif.tayef.server.stream.StreamRelay
import fr.swisaif.tayef.server.stream.streamRoutes
import fr.swisaif.tayef.server.catalog.catalogRoutes
import fr.swisaif.tayef.server.device.DeviceService
import fr.swisaif.tayef.server.device.deviceRoutes
import fr.swisaif.tayef.server.subscription.SubscriptionService
import fr.swisaif.tayef.server.subscription.subscriptionRoutes
import fr.swisaif.tayef.server.sync.SYNC_MAX_BODY_BYTES
import fr.swisaif.tayef.server.sync.SYNC_PATHS
import fr.swisaif.tayef.server.sync.SyncService
import fr.swisaif.tayef.server.sync.syncRoutes
import kotlinx.serialization.Serializable
import javax.sql.DataSource

/** État du serveur pour la surveillance : jamais de version, d'adresse ni de détail technique. */
@Serializable
data class Health(val status: String, val database: String)

/** Réponse d'erreur : un code court, jamais le message de l'exception (il pourrait contenir une adresse ou un identifiant). */
@Serializable
data class ErrorBody(val error: String)

/**
 * Serveur de Tayef web (ticket #155) : squelette, sans fonction utilisateur encore.
 *
 * - En-têtes : le site n'est pas indexé (`X-Robots-Tag`, `robots.txt`), pas d'affichage dans un cadre, pas de référent.
 * - Journal des requêtes : méthode, **chemin seul** et code de réponse. Jamais les paramètres de l'adresse : les adresses
 *   Xtream contiennent l'utilisateur et le mot de passe.
 * - Erreurs : réponse courte et générique ; le journal ne garde que le type d'erreur et le chemin.
 */
fun Application.tayefModule(
    dataSource: DataSource,
    auth: AuthService,
    publicOrigin: String,
    subscriptions: SubscriptionService? = null,
    catalog: CatalogSync? = null,
    sync: SyncService? = null,
    images: ImageService? = null,
    search: SearchService? = null,
    browse: BrowseService? = null,
    variants: VariantsService? = null,
    devices: DeviceService? = null,
    /** Limites par client réel (#162). `null` dans les essais qui n'en ont pas besoin ; toujours donné par `main`. */
    clientGuard: ClientGuard? = null,
    stream: StreamRelay? = null,
    /** Page de test de lecture de l'administrateur (#175) : source du catalogue d'un compte. */
    playTestSource: (suspend (Long) -> String?)? = null,
) {
    // Corps de requête bornés (#157) : les routes ne reçoivent que de petits JSON (e-mail, mot de passe…), sauf les envois
    // de synchronisation de la reprise et des favoris (#170), jusqu'à 200 écritures.
    install(RequestBodyLimit) { bodyLimit { call -> if (call.request.path() in SYNC_PATHS) SYNC_MAX_BODY_BYTES else MAX_BODY_BYTES } }
    install(DefaultHeaders) {
        header("X-Robots-Tag", "noindex, nofollow")
        header("X-Content-Type-Options", "nosniff")
        header("X-Frame-Options", "DENY")
        header("Referrer-Policy", "no-referrer")
    }
    install(ContentNegotiation) { json() }
    install(CallLogging) {
        format { call -> requestLogLine(call) }
    }
    install(StatusPages) {
        // Erreurs de la requête elle-même (corps mal formé, type non accepté, trop gros) : code précis, sans détail.
        exception<BadRequestException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ErrorBody("bad_request")) }
        exception<NotFoundException> { call, _ -> call.respond(HttpStatusCode.NotFound, ErrorBody("not_found")) }
        exception<CannotTransformContentToTypeException> { call, _ ->
            call.respond(HttpStatusCode.UnsupportedMediaType, ErrorBody("unsupported_media_type"))
        }
        exception<UnsupportedMediaTypeException> { call, _ ->
            call.respond(HttpStatusCode.UnsupportedMediaType, ErrorBody("unsupported_media_type"))
        }
        exception<PayloadTooLargeException> { call, _ -> call.respond(HttpStatusCode.PayloadTooLarge, ErrorBody("payload_too_large")) }
        exception<Throwable> { call, cause ->
            call.application.log.error("Erreur interne (${cause::class.java.simpleName}) sur ${call.request.path()}")
            call.respond(HttpStatusCode.InternalServerError, ErrorBody("internal"))
        }
    }
    routing {
        // La synchronisation du catalogue d'un compte s'arrête avant sa suppression (#216).
        authRoutes(auth, publicOrigin, clientGuard, catalog)
        subscriptions?.let { subscriptionRoutes(auth, it, publicOrigin) }
        catalog?.let { catalogRoutes(auth, it, publicOrigin) }
        sync?.let { syncRoutes(auth, it, publicOrigin, devices) }
        images?.let { imageRoutes(auth, it) }
        search?.let { searchRoutes(auth, it) }
        browse?.let { browseRoutes(auth, it) }
        variants?.let { variantsRoutes(auth, it) }
        stream?.let { streamRoutes(auth, it) }
        playTestSource?.let { playbackTestRoutes(auth, dataSource, it) }
        devices?.let { deviceRoutes(auth, it, publicOrigin) }
        get("/api/health") {
            val databaseUp = withContext(Dispatchers.IO) {
                runCatching { dataSource.connection.use { it.isValid(HEALTH_TIMEOUT_S) } }.getOrDefault(false)
            }
            if (databaseUp) {
                call.respond(HttpStatusCode.OK, Health("ok", "ok"))
            } else {
                call.respond(HttpStatusCode.ServiceUnavailable, Health("degraded", "unavailable"))
            }
        }
        get("/robots.txt") {
            call.respondText("User-agent: *\nDisallow: /\n", ContentType.Text.Plain)
        }
    }
}

/** Ligne du journal d'une requête : méthode, chemin sans paramètres, code de réponse. */
internal fun requestLogLine(call: ApplicationCall): String =
    "${call.request.httpMethod.value} ${call.request.path()} -> ${call.response.status()?.value ?: "-"}"

private const val HEALTH_TIMEOUT_S = 2

/** Taille maximale d'un corps de requête (octets). */
const val MAX_BODY_BYTES = 16L * 1024
