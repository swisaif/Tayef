package fr.swisaif.tayef.server.subscription

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Adresse `player_api.php` d'un abonnement (tickets #163 et #164), avec l'utilisateur et le mot de passe en paramètres
 * (c'est le protocole Xtream), codés par OkHttp. **Jamais** écrite dans un journal ni renvoyée. `null` si l'adresse du
 * serveur n'est pas lisible.
 */
fun XtreamCredentials.playerApiUrl(action: String? = null, vararg extra: Pair<String, String>): HttpUrl? {
    val base = serverUrl.toHttpUrlOrNull() ?: return null
    return base.newBuilder()
        .addPathSegment("player_api.php")
        .addQueryParameter("username", username)
        .addQueryParameter("password", password)
        .apply { if (action != null) addQueryParameter("action", action) }
        .apply { extra.forEach { (key, value) -> addQueryParameter(key, value) } }
        .build()
}
