package fr.swisaif.tayef.server.net

import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Résolution d'un nom d'hôte (injectable : les tests n'utilisent jamais le DNS réel). */
fun interface HostResolver {
    fun resolve(host: String): List<InetAddress>
}

/** Résolution du système. Une adresse saisie en chiffres (`2130706433`) est lue comme telle par Java, sans DNS. */
object SystemResolver : HostResolver {
    override fun resolve(host: String): List<InetAddress> = InetAddress.getAllByName(host).toList()
}

/** Résultat d'une lecture : jamais de message d'erreur ni d'adresse (ils pourraient contenir des identifiants). */
sealed interface FetchResult {
    class Ok(val status: Int, val body: ByteArray) : FetchResult {
        override fun toString(): String = "FetchResult.Ok(<masqué>)"
    }

    /** Adresse refusée par [AddressGuard] (y compris après une redirection) ou adresse contraire à la règle. */
    data object Blocked : FetchResult

    /** Injoignable, trop lent, réponse illisible, trop de redirections. */
    data object Unreachable : FetchResult

    data object TooLarge : FetchResult

    /** Trop de lectures en cours. */
    data object Busy : FetchResult
}

/** Levée par la résolution si une adresse est refusée ; sans message. */
class BlockedAddressException : UnknownHostException()

/**
 * **Seul** client HTTP sortant du serveur (ticket #163, ADR-151-04) : toute connexion à une adresse saisie par un
 * utilisateur passe ici.
 *
 * - `http` ou `https` seulement, sans identifiants dans l'adresse ; pour `https`, la vérification normale du certificat
 *   sur le nom d'hôte (aucun contournement TLS) ;
 * - le nom est résolu **une fois** par requête : si une seule des adresses est refusée, la requête est refusée ; la
 *   connexion se fait ensuite à ces adresses vérifiées, sans seconde résolution ;
 * - aucun proxy (un proxy résoudrait le nom lui-même et contournerait la garde) ;
 * - redirections suivies à la main, au plus [maxRedirects], chaque adresse passant la même garde ;
 * - délais : connexion, lecture et durée totale ; taille de la réponse (décompressée) bornée ; lectures simultanées
 *   bornées ([maxConcurrent]).
 *
 * [allowLoopback] : **réglage de test seulement** (faux serveur local), faux par défaut, jamais lu dans l'environnement.
 */
class GuardedClient(
    private val resolver: HostResolver = SystemResolver,
    private val allowLoopback: Boolean = false,
    connectTimeoutMs: Long = 5_000,
    readTimeoutMs: Long = 10_000,
    callTimeoutMs: Long = 20_000,
    private val maxRedirects: Int = 3,
    maxConcurrent: Int = 4,
) {
    private val slots = Semaphore(maxConcurrent)

    private val base: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        // Pas de connexion gardée entre deux lectures : chaque lecture repart de sa propre résolution vérifiée.
        .connectionPool(okhttp3.ConnectionPool(0, 1, TimeUnit.SECONDS))
        .build()

    /** Lit [url] (bloquant : à appeler hors des fils de requête). Au plus [maxBytes] octets de corps. */
    fun fetch(url: HttpUrl, maxBytes: Int): FetchResult {
        if (!slots.tryAcquire()) return FetchResult.Busy
        try {
            var current = url
            repeat(maxRedirects + 1) {
                when (val hop = fetchOnce(current, maxBytes)) {
                    is Hop.Done -> return hop.result
                    is Hop.Redirect -> current = hop.to
                }
            }
            return FetchResult.Unreachable
        } finally {
            slots.release()
        }
    }

    private sealed interface Hop {
        class Done(val result: FetchResult) : Hop
        class Redirect(val to: HttpUrl) : Hop
    }

    private fun fetchOnce(url: HttpUrl, maxBytes: Int): Hop {
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.host.isEmpty()) return Hop.Done(FetchResult.Blocked)
        val addresses = try {
            resolver.resolve(url.host)
        } catch (e: IOException) {
            return Hop.Done(FetchResult.Unreachable)
        } catch (e: RuntimeException) {
            return Hop.Done(FetchResult.Unreachable)
        }
        if (addresses.isEmpty()) return Hop.Done(FetchResult.Unreachable)
        // Une seule adresse refusée suffit : on ne choisit pas « la bonne » parmi elles.
        if (addresses.any { AddressGuard.isBlocked(it, allowLoopback) }) return Hop.Done(FetchResult.Blocked)

        // Connexion aux adresses vérifiées, pour ce nom seulement : aucune seconde résolution.
        val verified = Dns { name -> if (name.equals(url.host, ignoreCase = true)) addresses else throw BlockedAddressException() }
        val client = base.newBuilder().dns(verified).build()
        return try {
            client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                if (response.isRedirect) {
                    val next = response.header("Location")?.let { url.resolve(it) } ?: return Hop.Done(FetchResult.Unreachable)
                    return Hop.Redirect(next)
                }
                val body = response.body
                if (body.contentLength() > maxBytes) return Hop.Done(FetchResult.TooLarge)
                val buffer = Buffer()
                val source = body.source()
                // Octets lus après décompression : un petit fichier compressé ne peut pas remplir la mémoire.
                while (buffer.size <= maxBytes) {
                    if (source.read(buffer, READ_CHUNK) == -1L) break
                }
                if (buffer.size > maxBytes) Hop.Done(FetchResult.TooLarge) else Hop.Done(FetchResult.Ok(response.code, buffer.readByteArray()))
            }
        } catch (e: IOException) {
            Hop.Done(if (e.isBlocked()) FetchResult.Blocked else FetchResult.Unreachable)
        } catch (e: RuntimeException) {
            Hop.Done(FetchResult.Unreachable)
        }
    }

    private fun Throwable.isBlocked(): Boolean =
        generateSequence(this) { it.cause }.take(MAX_CHAIN).any { it is BlockedAddressException } ||
            suppressed.any { it.isBlocked() }

    private companion object {
        const val READ_CHUNK = 8L * 1024
        const val MAX_CHAIN = 10
    }
}
