package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.domain.Clock
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.ReadResult
import fr.swisaif.tayef.server.subscription.CredentialException
import fr.swisaif.tayef.server.subscription.SubscriptionSource
import fr.swisaif.tayef.server.subscription.playerApiUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.sql.SQLException

sealed interface SeriesInfoResult {
    /** [fromCache] : pas d'appel au fournisseur ; [stale] : fiche périmée rendue faute de mieux (le fournisseur ne répond pas). */
    class Found(val info: SeriesInfo, val fromCache: Boolean, val stale: Boolean) : SeriesInfoResult {
        override fun toString(): String = "SeriesInfoResult.Found(<masqué>)"
    }

    /** Compte sans abonnement, ou non actif. */
    data object NoSubscription : SeriesInfoResult

    /** Identifiant absent de la copie des séries de l'abonnement : le serveur ne sert pas à sonder des identifiants au hasard. */
    data object UnknownSeries : SeriesInfoResult

    /** Le fournisseur ne répond pas (ou mal) et aucune fiche n'est gardée. */
    data object Unavailable : SeriesInfoResult
}

/**
 * Épisodes d'une série, lus **à la demande** et gardés [expiryMs] (ticket #165) :
 * - premier accès : un appel `get_series_info` au fournisseur ; ensuite la fiche en base, sans appel ; après expiration, un
 *   nouvel appel (la fiche périmée sert seulement si le fournisseur ne répond pas) ;
 * - **une seule lecture à la fois** par abonnement et série : deux demandes simultanées partagent le même appel, lancé dans la
 *   portée du service (le départ d'un client n'annule pas l'appel de l'autre) ;
 * - seulement pour un compte actif et une série **présente dans la copie** ;
 * - la fiche est lue et analysée en entier **avant** d'écrire, puis écrite dans une transaction courte (aucun verrou pendant le
 *   téléchargement) ; si l'abonnement a changé entre-temps, rien n'est écrit ;
 * - client et limites propres ([http] : quelques Mio, quelques lectures à la fois), distincts de la synchronisation.
 */
class SeriesInfoService(
    private val source: suspend (accountId: Long) -> SubscriptionSource?,
    private val catalog: CatalogStore,
    private val store: SeriesInfoStore,
    private val http: GuardedClient,
    private val clock: Clock,
    private val expiryMs: Long = 12L * 60 * 60 * 1000,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val log = LoggerFactory.getLogger(SeriesInfoService::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val flights = HashMap<Pair<String, String>, Deferred<SeriesInfo?>>()
    private val json = Json { isLenient = true }

    suspend fun get(accountId: Long, seriesId: String): SeriesInfoResult {
        val sourceId = withContext(io) { catalog.activeSourceId(accountId) } ?: return SeriesInfoResult.NoSubscription
        if (seriesId.isBlank() || seriesId.length > MAX_ID || !withContext(io) { catalog.hasItem(sourceId, CatalogSection.SERIES, seriesId) }) {
            return SeriesInfoResult.UnknownSeries
        }
        val cached = withContext(io) { store.load(sourceId, seriesId) }
        if (cached != null && cached.expiresAtMs > clock.nowMs()) return SeriesInfoResult.Found(cached, fromCache = true, stale = false)
        val fetched = flight(accountId, sourceId, seriesId).await()
        return when {
            fetched != null -> SeriesInfoResult.Found(fetched, fromCache = false, stale = false)
            cached != null -> SeriesInfoResult.Found(cached, fromCache = true, stale = true)
            else -> SeriesInfoResult.Unavailable
        }
    }

    /** Arrête les lectures en cours (arrêt du serveur). */
    fun close() = scope.cancel()

    private fun flight(accountId: Long, sourceId: String, seriesId: String): Deferred<SeriesInfo?> = synchronized(flights) {
        val key = sourceId to seriesId
        flights[key] ?: scope.async(start = CoroutineStart.LAZY) {
            try {
                fetch(accountId, sourceId, seriesId)
            } finally {
                synchronized(flights) { flights.remove(key) }
            }
        }.also {
            flights[key] = it
            it.start()
        }
    }

    /** Lit, analyse et garde la fiche ; `null` si le fournisseur ne répond pas (ou mal), sans message. */
    private suspend fun fetch(accountId: Long, sourceId: String, seriesId: String): SeriesInfo? {
        try {
            val src = try {
                source(accountId)
            } catch (e: CredentialException) {
                null
            } ?: return null
            if (src.sourceId != sourceId) return null
            val url = src.credentials.playerApiUrl("get_series_info", "series_id" to seriesId) ?: return null
            val result = withContext(io) { http.read(url, MAX_BYTES) { status, input -> if (status == HTTP_OK) parse(input.readBytes()) else null } }
            val parsed = (result as? ReadResult.Done)?.value ?: return null
            val now = clock.nowMs()
            val info = parsed.at(now, now + expiryMs)
            try {
                withContext(io) { store.replace(sourceId, seriesId, info) }
            } catch (e: SQLException) {
                // L'abonnement a disparu ou changé entre-temps : rien n'est gardé. Le message de l'erreur n'est jamais gardé.
            }
            return info
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log.warn("Lecture d'une fiche de série en échec (${e::class.java.simpleName})")
            return null
        }
    }

    /** Analyse la réponse ; `null` si elle est illisible (l'exception cite le texte reçu : on ne la garde pas). */
    private fun parse(bytes: ByteArray): SeriesInfo? {
        val root = try {
            json.parseToJsonElement(String(bytes, Charsets.UTF_8))
        } catch (e: Exception) {
            return null
        }
        return SeriesInfoParser.parse(root)
    }

    private companion object {
        const val HTTP_OK = 200
        const val MAX_BYTES = 8L * 1024 * 1024
    }
}
