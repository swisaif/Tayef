package fr.swisaif.tayef.server.subscription

import fr.swisaif.tayef.server.net.FetchResult
import fr.swisaif.tayef.server.net.GuardedClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Ce que le fournisseur annonce de l'abonnement ; `null` quand il ne le dit pas (rien n'est inventé). */
class ProviderInfo(val expiresAtMs: Long?, val maxConnections: Int?) {
    override fun toString(): String = "ProviderInfo(<masqué>)"
}

/** Résultat de la vérification d'un abonnement chez le fournisseur : jamais de message d'origine. */
sealed interface ProviderCheck {
    class Verified(val info: ProviderInfo) : ProviderCheck

    /** Le fournisseur refuse l'utilisateur ou le mot de passe (`auth` ≠ 1, réponse sans `user_info`, statut 401 ou 403). */
    data object InvalidCredentials : ProviderCheck

    /** Le fournisseur répond, mais le compte n'est pas actif (expiré, désactivé…). */
    data object AccountInactive : ProviderCheck

    data object Unreachable : ProviderCheck

    /** Adresse refusée par la garde d'adresse du serveur. */
    data object BlockedAddress : ProviderCheck

    data object Busy : ProviderCheck
}

/**
 * Vérification d'un abonnement Xtream côté serveur (ticket #163) : `player_api.php` avec l'utilisateur et le mot de passe,
 * lu par le [GuardedClient]. Comme la box : `user_info.auth` égal à `1` ou `true`, un `user_info` absent = identifiants
 * refusés, `status` autre qu'« Active » = compte inactif.
 *
 * Le fournisseur **renvoie l'utilisateur et le mot de passe dans sa réponse** : le corps n'est jamais journalisé ni
 * recopié, et les erreurs de lecture JSON (qui citent le texte) n'en sortent pas.
 */
class XtreamClient(
    private val http: GuardedClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json { isLenient = true }

    suspend fun check(credentials: XtreamCredentials): ProviderCheck = withContext(io) {
        val base = credentials.serverUrl.toHttpUrlOrNull() ?: return@withContext ProviderCheck.Unreachable
        // Les identifiants passent dans la requête (c'est le protocole Xtream), codés par OkHttp ; jamais dans un journal.
        val url = base.newBuilder()
            .addPathSegment("player_api.php")
            .addQueryParameter("username", credentials.username)
            .addQueryParameter("password", credentials.password)
            .build()
        when (val result = http.fetch(url, MAX_BYTES)) {
            FetchResult.Blocked -> ProviderCheck.BlockedAddress
            FetchResult.Busy -> ProviderCheck.Busy
            FetchResult.Unreachable, FetchResult.TooLarge -> ProviderCheck.Unreachable
            is FetchResult.Ok -> when (result.status) {
                200 -> interpret(result.body)
                401, 403 -> ProviderCheck.InvalidCredentials
                else -> ProviderCheck.Unreachable
            }
        }
    }

    private fun interpret(body: ByteArray): ProviderCheck {
        val root = try {
            json.parseToJsonElement(String(body, Charsets.UTF_8))
        } catch (e: Exception) {
            // Le message de l'exception cite le texte reçu : on ne le garde pas.
            return ProviderCheck.Unreachable
        } as? JsonObject ?: return ProviderCheck.Unreachable
        val info = root["user_info"] as? JsonObject ?: return ProviderCheck.InvalidCredentials
        val auth = info.text("auth")
        if (auth != "1" && !auth.equals("true", ignoreCase = true)) return ProviderCheck.InvalidCredentials
        val status = info.text("status")
        if (status != null && !status.equals("Active", ignoreCase = true)) return ProviderCheck.AccountInactive
        // Chaîne ou nombre selon les panels ; absent ou illisible = inconnu.
        val expires = info.text("exp_date")?.toLongOrNull()?.takeIf { it in 1..MAX_EXPIRY_S }?.times(1000)
        val maxConnections = info.text("max_connections")?.toIntOrNull()?.takeIf { it in 0..MAX_CONNECTIONS }
        return ProviderCheck.Verified(ProviderInfo(expires, maxConnections))
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val MAX_BYTES = 256 * 1024

        /** 31/12/9999 : au-delà, la date est illisible plutôt qu'une date. */
        const val MAX_EXPIRY_S = 253_402_300_799L
        const val MAX_CONNECTIONS = 10_000
    }
}
