package fr.swisaif.tayef.server.stream

import fr.swisaif.tayef.data.XtreamPaths
import fr.swisaif.tayef.server.net.GuardedClient
import fr.swisaif.tayef.server.net.OpenResult
import fr.swisaif.tayef.server.net.Upstream
import fr.swisaif.tayef.server.subscription.CredentialException
import fr.swisaif.tayef.server.subscription.SubscriptionSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.sql.DataSource

/** Ce qu'un navigateur peut demander au relais : `/stream/{live|movie|episode}/{id}`. */
enum class StreamKind(val path: String) {
    LIVE("live"), MOVIE("movie"), EPISODE("episode");

    companion object {
        fun of(path: String?): StreamKind? = entries.firstOrNull { it.path == path }
    }
}

/** Issue de l'ouverture d'une lecture : jamais d'adresse, d'identifiant ni de message du fournisseur. */
sealed interface RelayResult {
    /** Flux ouvert : [upstream] et [lease] sont à fermer et libérer par l'appelant, quoi qu'il arrive. */
    class Open(val upstream: Upstream, val lease: PlaybackLease) : RelayResult {
        override fun toString(): String = "RelayResult.Open(<masqué>)"
    }

    data object NoSubscription : RelayResult
    data object NotFound : RelayResult
    data object TooManyPlaybacks : RelayResult
    data object Blocked : RelayResult
    data object Unreachable : RelayResult
    data object Busy : RelayResult

    /** Le fournisseur a répondu, mais pas par la vidéo (refus, erreur) : seul son code, jamais son texte. */
    class ProviderStatus(val status: Int) : RelayResult
}

/**
 * Relais vidéo (ticket #169). Le navigateur ne voit **jamais** l'adresse du fournisseur, l'utilisateur ni le mot de passe :
 * le serveur construit l'adresse ([XtreamPaths], les mêmes règles que la box) à partir de l'abonnement du compte (#160)
 * et d'un contenu **présent dans la copie du catalogue** de ce compte (#164, #165), l'ouvre par [GuardedClient] (garde
 * d'adresse à chaque redirection, #163) et transmet le flux.
 *
 * Le Direct est relayé en MPEG-TS (`.ts`) : les listes HLS (`.m3u8`) contiennent les adresses des segments chez le
 * fournisseur (avec ses identifiants) et devront être réécrites avant d'être relayées (étape suivante).
 */
class StreamRelay(
    private val source: suspend (accountId: Long) -> SubscriptionSource?,
    private val dataSource: DataSource,
    private val http: GuardedClient,
    private val limiter: PlaybackLimiter,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /**
     * Pendant le relais, la session de la requête est revérifiée toutes les [recheckMs] (#226) : une suspension, une
     * suppression du compte, une coupure des sessions ou une déconnexion arrêtent la lecture au plus tard à ce moment.
     */
    val recheckMs: Long = 10_000,
) {
    init {
        require(recheckMs > 0) { "recheckMs doit être positif" }
    }

    suspend fun open(accountId: Long, kind: StreamKind, id: String, range: String?): RelayResult {
        if (!ID.matches(id)) return RelayResult.NotFound
        val subscription = try {
            source(accountId)
        } catch (e: CredentialException) {
            null
        } ?: return RelayResult.NoSubscription
        val extension = withContext(io) { lookup(subscription.sourceId, kind, id) } ?: return RelayResult.NotFound
        val credentials = subscription.credentials
        val address = when (kind) {
            StreamKind.LIVE -> XtreamPaths.liveBase(credentials.serverUrl, credentials.username, credentials.password, id) + ".ts"
            StreamKind.MOVIE -> XtreamPaths.movie(credentials.serverUrl, credentials.username, credentials.password, id, extension)
            StreamKind.EPISODE -> XtreamPaths.episode(credentials.serverUrl, credentials.username, credentials.password, id, extension)
        }
        val url = address.toHttpUrlOrNull() ?: return RelayResult.Unreachable
        val lease = limiter.acquire(accountId, "${kind.path}:$id") ?: return RelayResult.TooManyPlaybacks
        // Pas de compression : la taille et les plages (`Range`) doivent être celles du fichier.
        val headers = buildMap {
            put("Accept-Encoding", "identity")
            range?.let { put("Range", it) }
        }
        val opened = try {
            withContext(io) { http.open(url, headers) }
        } catch (e: Throwable) {
            lease.release()
            throw e
        }
        return when (opened) {
            is OpenResult.Open -> {
                val status = opened.upstream.status
                if (status == 200 || status == 206 || status == 416) {
                    RelayResult.Open(opened.upstream, lease)
                } else {
                    opened.upstream.close()
                    lease.release()
                    RelayResult.ProviderStatus(status)
                }
            }
            OpenResult.Blocked -> RelayResult.Blocked.also { lease.release() }
            OpenResult.Unreachable -> RelayResult.Unreachable.also { lease.release() }
            OpenResult.Busy -> RelayResult.Busy.also { lease.release() }
        }
    }

    /**
     * Le contenu existe-t-il dans la copie du catalogue de cette source ? Rend son extension (vide pour le Direct), ou `null`.
     * Lecture seule des tables du catalogue (#164, #165).
     */
    private fun lookup(sourceId: String, kind: StreamKind, id: String): String? = dataSource.connection.use { c ->
        val sql = when (kind) {
            StreamKind.LIVE -> "SELECT '' FROM live_stream WHERE source_id = ? AND stream_id = ?"
            StreamKind.MOVIE -> "SELECT coalesce(extension, '') FROM vod_stream WHERE source_id = ? AND stream_id = ?"
            StreamKind.EPISODE -> "SELECT coalesce(extension, '') FROM series_episode WHERE source_id = ? AND episode_id = ? LIMIT 1"
        }
        c.prepareStatement(sql).use { st ->
            st.setString(1, sourceId)
            st.setString(2, id)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }?.let { raw ->
            // Extension recopiée dans l'adresse : lettres et chiffres seulement, sinon le contenu n'est pas relayé.
            if (kind == StreamKind.LIVE) "" else XtreamPaths.extension(raw).takeIf { EXTENSION.matches(it) }
        }
    }

    companion object {
        private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")
        private val EXTENSION = Regex("^[A-Za-z0-9]{1,10}$")
    }
}
