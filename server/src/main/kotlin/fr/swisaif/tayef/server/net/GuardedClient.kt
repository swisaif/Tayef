package fr.swisaif.tayef.server.net

import okhttp3.Call
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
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

/** Réponse lue en flux (ticket #164) : jamais de message d'erreur ni d'adresse. */
sealed interface ReadResult<out T> {
    /** [value] : ce que le lecteur a produit à partir du corps ; [status] : code HTTP de la réponse. */
    class Done<T>(val status: Int, val value: T) : ReadResult<T> {
        override fun toString(): String = "ReadResult.Done(<masqué>)"
    }

    data object Blocked : ReadResult<Nothing>

    data object Unreachable : ReadResult<Nothing>

    data object TooLarge : ReadResult<Nothing>

    data object Busy : ReadResult<Nothing>
}

/**
 * Permet d'arrêter une lecture en cours **sur le réseau** : interrompre le fil ne suffit pas, une lecture bloquée sur une
 * connexion ne se réveille que si l'appel est annulé. À créer par lecture ; [cancel] peut venir de n'importe quel fil.
 */
class CancelHandle {
    @Volatile
    private var call: Call? = null

    @Volatile
    var cancelled = false
        private set

    internal fun attach(next: Call) {
        call = next
        if (cancelled) next.cancel()
    }

    fun cancel() {
        cancelled = true
        call?.cancel()
    }
}

/** Dépassement de la taille permise du corps (octets lus après décompression) ; interne, jamais montrée. */
private class TooLargeException : IOException()

/** Erreur du lecteur confié à [GuardedClient.read] (pas du réseau) : elle ressort telle quelle, jamais rendue « injoignable ». */
private class ConsumerFailure(val original: RuntimeException) : RuntimeException(null, null, false, false)

/** Flux qui refuse de lire plus de [max] octets. */
private class LimitedInputStream(input: InputStream, private val max: Long) : FilterInputStream(input) {
    private var total = 0L

    override fun read(): Int = super.read().also { if (it >= 0) count(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it.toLong()) }

    private fun count(n: Long) {
        total += n
        if (total > max) throw TooLargeException()
    }
}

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
    private val userAgent: String = USER_AGENT,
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

    /** Lit [url] en entier (bloquant : à appeler hors des fils de requête). Au plus [maxBytes] octets de corps. */
    fun fetch(url: HttpUrl, maxBytes: Int): FetchResult =
        when (val result = read(url, maxBytes.toLong()) { _, input -> input.readBytes() }) {
            is ReadResult.Done -> FetchResult.Ok(result.status, result.value)
            ReadResult.Blocked -> FetchResult.Blocked
            ReadResult.Unreachable -> FetchResult.Unreachable
            ReadResult.TooLarge -> FetchResult.TooLarge
            ReadResult.Busy -> FetchResult.Busy
        }

    /**
     * Lit [url] **en flux** (ticket #164) : [consume] reçoit le code HTTP et le corps, lu au fil de l'eau (jamais en entier en
     * mémoire), limité à [maxBytes] octets **décompressés** ; une [IOException] de [consume] donne `Unreachable`. Mêmes
     * règles de garde que [fetch] à chaque adresse (y compris après redirection). [handle] : arrêt de la lecture sur le réseau.
     * [consume] n'est appelé que pour la réponse finale (pas pour une redirection).
     */
    fun <T> read(url: HttpUrl, maxBytes: Long, handle: CancelHandle? = null, consume: (status: Int, input: InputStream) -> T): ReadResult<T> {
        if (!slots.tryAcquire()) return ReadResult.Busy
        try {
            var current = url
            repeat(maxRedirects + 1) {
                when (val hop = readOnce(current, maxBytes, handle, consume)) {
                    is Hop.Done -> return hop.result
                    is Hop.Redirect -> current = hop.to
                }
            }
            return ReadResult.Unreachable
        } finally {
            slots.release()
        }
    }

    private sealed interface Hop<out T> {
        class Done<T>(val result: ReadResult<T>) : Hop<T>
        class Redirect(val to: HttpUrl) : Hop<Nothing>
    }

    private fun <T> readOnce(url: HttpUrl, maxBytes: Long, handle: CancelHandle?, consume: (Int, InputStream) -> T): Hop<T> {
        if (handle?.cancelled == true) return Hop.Done(ReadResult.Unreachable)
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.host.isEmpty()) return Hop.Done(ReadResult.Blocked)
        val addresses = try {
            resolver.resolve(url.host)
        } catch (e: IOException) {
            return Hop.Done(ReadResult.Unreachable)
        } catch (e: RuntimeException) {
            return Hop.Done(ReadResult.Unreachable)
        }
        if (addresses.isEmpty()) return Hop.Done(ReadResult.Unreachable)
        // Une seule adresse refusée suffit : on ne choisit pas « la bonne » parmi elles.
        if (addresses.any { AddressGuard.isBlocked(it, allowLoopback) }) return Hop.Done(ReadResult.Blocked)

        // Connexion aux adresses vérifiées, pour ce nom seulement : aucune seconde résolution.
        val verified = Dns { name -> if (name.equals(url.host, ignoreCase = true)) addresses else throw BlockedAddressException() }
        val client = base.newBuilder().dns(verified).build()
        return try {
            val call = client.newCall(Request.Builder().url(url).header("User-Agent", userAgent).get().build())
            handle?.attach(call)
            call.execute().use { response ->
                if (response.isRedirect) {
                    val next = response.header("Location")?.let { url.resolve(it) } ?: return Hop.Done(ReadResult.Unreachable)
                    return Hop.Redirect(next)
                }
                val body = response.body
                if (body.contentLength() > maxBytes) return Hop.Done(ReadResult.TooLarge)
                // Octets lus après décompression : un petit fichier compressé ne peut pas remplir la mémoire.
                val value = try {
                    consume(response.code, LimitedInputStream(body.byteStream(), maxBytes))
                } catch (e: IOException) {
                    throw e // lecture de la réponse (réseau, JSON coupé, trop gros) : traitée plus bas
                } catch (e: RuntimeException) {
                    throw ConsumerFailure(e) // une erreur du lecteur lui-même n'est pas une erreur réseau
                }
                Hop.Done(ReadResult.Done(response.code, value))
            }
        } catch (e: ConsumerFailure) {
            throw e.original
        } catch (e: TooLargeException) {
            Hop.Done(ReadResult.TooLarge)
        } catch (e: IOException) {
            Hop.Done(if (e.isBlocked()) ReadResult.Blocked else ReadResult.Unreachable)
        } catch (e: RuntimeException) {
            Hop.Done(ReadResult.Unreachable)
        }
    }

    private fun Throwable.isBlocked(): Boolean =
        generateSequence(this) { it.cause }.take(MAX_CHAIN).any { it is BlockedAddressException } ||
            suppressed.any { it.isBlocked() }

    companion object {
        /** Même idée que la box (`Tayef/1.0 (Linux; Android TV)`) : certains fournisseurs filtrent les clients sans nom. */
        const val USER_AGENT = "Tayef/1.0 (Linux; Web)"
        private const val MAX_CHAIN = 10
    }
}
