package fr.swisaif.tayef.server.images

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.domain.watchnext.PosterUriPolicy
import fr.swisaif.tayef.server.catalog.CatalogStore
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.ReadResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.slf4j.LoggerFactory

sealed interface ImageResult {
    class Ok(val bytes: ByteArray) : ImageResult {
        override fun toString(): String = "ImageResult.Ok(<masqué>)"
    }

    /** Référence inconnue, élément absent de la copie du compte, ou sans image utilisable. */
    data object NotFound : ImageResult

    /** L'image du fournisseur est injoignable ou refusée (format, taille, contenu) : le web montre son image par défaut. */
    data object Unavailable : ImageResult
}

/**
 * Images réduites du relais (ticket #168, ADR-151-07) : le navigateur ne reçoit jamais l'adresse d'une image du fournisseur
 * (souvent en `http`, donc bloquée dans une page `https`, et lourde) mais une référence **opaque** ([ImageRef]) d'un élément de
 * **sa propre copie** du catalogue.
 *
 * - l'élément doit être dans la copie du compte (compte actif) : aucune adresse libre, donc aucun proxy ouvert ; l'adresse
 *   garde la règle de `PosterUriPolicy` (http ou https, sans identifiants) ;
 * - téléchargement par le [GuardedClient] **de ce service** (garde d'adresse : un fournisseur qui met `http://169.254…` dans un
 *   logo n'obtient rien), 5 Mio d'entrée au plus, délais courts ;
 * - les téléchargements simultanés attendent une place ([FETCH_SLOTS], égale aux places du client : une grille de 50 affiches
 *   n'en laisse pas la moitié cassée) ; la réduction a sa propre limite de calcul ([RESIZE_SLOTS]) ;
 * - **une seule lecture à la fois** par image et largeur (portée du service : le départ d'un client ne l'annule pas) ;
 * - cache disque borné ([ImageCache]) ; un échec est retenu quelques minutes en mémoire (borné) : une image cassée n'est pas
 *   retéléchargée à chaque page.
 * Aucune adresse d'image dans le journal : seul le type d'une exception.
 */
class ImageService(
    private val catalog: CatalogStore,
    private val cache: ImageCache,
    private val http: GuardedClient,
    private val clock: Clock,
    private val negativeTtlMs: Long = 10L * 60 * 1000,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val resizeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val log = LoggerFactory.getLogger(ImageService::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val fetchSlots = Semaphore(FETCH_SLOTS)
    private val resizeSlots = Semaphore(RESIZE_SLOTS)
    private val flights = HashMap<String, Deferred<ByteArray?>>()
    private val failures = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > MAX_FAILURES
    }

    suspend fun get(accountId: Long, width: Int, ref: String): ImageResult {
        val (section, itemId) = ImageRef.parse(ref) ?: return ImageResult.NotFound
        val sourceId = withContext(io) { catalog.activeSourceId(accountId) } ?: return ImageResult.NotFound
        val raw = withContext(io) { catalog.imageUrl(sourceId, section, itemId) } ?: return ImageResult.NotFound
        val address = PosterUriPolicy.sanitize(raw) ?: return ImageResult.NotFound
        val url = address.toHttpUrlOrNull() ?: return ImageResult.NotFound
        val key = ImageCache.keyOf(address, width)

        withContext(io) { cache.get(key) }?.let { return ImageResult.Ok(it) }
        if (recentlyFailed(key)) return ImageResult.Unavailable
        val bytes = flight(key) { download(url, width, key) }.await()
        if (bytes == null) {
            synchronized(failures) { failures[key] = clock.nowMs() + negativeTtlMs }
            return ImageResult.Unavailable
        }
        return ImageResult.Ok(bytes)
    }

    /** Arrête les lectures en cours (arrêt du serveur). */
    fun close() = scope.cancel()

    private fun recentlyFailed(key: String): Boolean = synchronized(failures) {
        val until = failures[key] ?: return false
        if (clock.nowMs() < until) true else { failures.remove(key); false }
    }

    private fun flight(key: String, work: suspend () -> ByteArray?): Deferred<ByteArray?> = synchronized(flights) {
        flights[key] ?: scope.async(start = CoroutineStart.LAZY) {
            try {
                work()
            } finally {
                synchronized(flights) { flights.remove(key) }
            }
        }.also {
            flights[key] = it
            it.start()
        }
    }

    /** Télécharge, réduit et garde l'image ; `null` si le fournisseur ne répond pas ou si l'image est refusée. */
    private suspend fun download(url: okhttp3.HttpUrl, width: Int, key: String): ByteArray? {
        try {
            val source = fetchSlots.withPermit {
                val read = withContext(io) { http.read(url, MAX_INPUT_BYTES) { status, input -> if (status == HTTP_OK) input.readBytes() else null } }
                (read as? ReadResult.Done)?.value
            } ?: return null
            val resized = resizeSlots.withPermit { withContext(resizeDispatcher) { ImageResizer.resize(source, width) } }
            val bytes = (resized as? ImageResizer.Result.Ok)?.bytes ?: return null
            withContext(io) { cache.put(key, bytes) }
            return bytes
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log.warn("Image du relais en échec (${e::class.java.simpleName})")
            return null
        }
    }

    companion object {
        /** Largeurs permises (pixels) : une petite liste fixe, pour que le cache ne se remplisse pas de tailles quelconques. */
        val WIDTHS = setOf(160, 320, 480)

        /** Téléchargements simultanés ; le [GuardedClient] du service doit avoir autant de places. */
        const val FETCH_SLOTS = 6
        const val RESIZE_SLOTS = 2
        const val MAX_INPUT_BYTES = 5L * 1024 * 1024
        private const val MAX_FAILURES = 10_000
        private const val HTTP_OK = 200
    }
}
