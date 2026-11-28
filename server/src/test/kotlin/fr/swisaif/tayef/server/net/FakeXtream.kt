package fr.swisaif.tayef.server.net

import io.ktor.http.ContentType
import io.ktor.server.application.ApplicationCall
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.path
import io.ktor.server.request.uri
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList

/** Noms de test : aucun DNS réel. Les adresses saisies en chiffres sont lues comme telles. */
object TestResolver : HostResolver {
    private val names = mapOf(
        "example.invalid" to listOf("127.0.0.1"),
        "localhost" to listOf("127.0.0.1"),
        "private.example.invalid" to listOf("10.0.0.1"),
        "metadata.example.invalid" to listOf("169.254.169.254"),
        "mixed.example.invalid" to listOf("93.184.216.34", "10.0.0.1"),
        "unique-local.example.invalid" to listOf("fc00::1"),
    )
    private val literal = Regex("^[0-9a-fA-F:.xX]+$")

    override fun resolve(host: String): List<InetAddress> {
        names[host.lowercase()]?.let { list -> return list.map { InetAddress.getByName(it) } }
        if (literal.matches(host)) return InetAddress.getAllByName(host).toList()
        throw UnknownHostException()
    }
}

/**
 * Faux serveur Xtream : un vrai serveur HTTP (Netty) sur le bouclage, port libre, pour que le vrai client le joigne.
 * Les identifiants sont des fixtures. Par défaut il répond comme un panel : l'utilisateur et le mot de passe reviennent
 * dans `user_info` (c'est ce que font les vrais panels).
 */
class FakeXtream : AutoCloseable {
    /** Chemin et paramètres de chaque requête reçue (fixtures seulement). */
    val requests = CopyOnWriteArrayList<String>()

    @Volatile
    var handler: suspend ApplicationCall.() -> Unit = { respondText(userInfo(), ContentType.Application.Json) }

    private val server = embeddedServer(Netty, port = 0, host = "127.0.0.1") {
        routing {
            get("{path...}") {
                requests += call.request.uri
                call.handler()
            }
        }
    }.start(wait = false)

    val port: Int = runBlocking { server.engine.resolvedConnectors().first().port }

    fun credentialsOk(call: ApplicationCall): Boolean =
        call.request.path().endsWith("/player_api.php") &&
            call.request.queryParameters["username"] == USER && call.request.queryParameters["password"] == PASSWORD

    /** Réponse d'un panel qui accepte les identifiants. */
    fun userInfo(auth: String = "1", status: String? = "Active", exp: String? = "1798761600", max: String? = "2"): String =
        buildString {
            append("""{"user_info":{"username":"$USER","password":"$PASSWORD","auth":$auth""")
            if (status != null) append(""","status":"$status"""")
            if (exp != null) append(""","exp_date":$exp""")
            if (max != null) append(""","max_connections":$max""")
            append("""},"server_info":{"url":"example.invalid","port":"$port"}}""")
        }

    override fun close() = server.stop(0, 0)

    companion object {
        const val USER = "fixture_user"
        const val PASSWORD = "fixture_password_not_real"
    }
}
