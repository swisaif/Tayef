package fr.swisaif.tayef.server.subscription

import java.net.URI
import java.net.URISyntaxException

/**
 * Identifiants Xtream d'un compte (ticket #160) : adresse du serveur, utilisateur, mot de passe. **Secrets** : l'affichage
 * est masqué (une ligne de journal par mégarde n'écrit rien), et la classe n'est jamais envoyée au navigateur.
 */
class XtreamCredentials private constructor(val serverUrl: String, val username: String, val password: String) {

    override fun toString(): String = "XtreamCredentials(<masqué>)"

    companion object {
        const val MAX_URL = 2048
        const val MAX_FIELD = 256
        private const val MAX_PORT = 65535

        /** Identifiants déjà vérifiés, relus après déchiffrement. */
        internal fun restore(serverUrl: String, username: String, password: String) = XtreamCredentials(serverUrl, username, password)

        /**
         * Saisie de l'utilisateur, ou `null` si elle est invalide. Aucune exception : le message de [URI] recopie l'adresse
         * saisie, qui contient des identifiants.
         *
         * - adresse `http` ou `https` avec un hôte, sans identifiants dans l'adresse, sans paramètres ni ancre ; le `/` final
         *   est retiré ;
         * - utilisateur et mot de passe : 1 à 256 caractères, sans caractère de contrôle.
         */
        fun parse(rawUrl: String, rawUsername: String, rawPassword: String): XtreamCredentials? {
            val url = normalizeUrl(rawUrl) ?: return null
            if (!validField(rawUsername) || !validField(rawPassword)) return null
            return XtreamCredentials(url, rawUsername, rawPassword)
        }

        private fun validField(value: String) = value.length in 1..MAX_FIELD && value.none { it.isISOControl() }

        private fun normalizeUrl(raw: String): String? {
            val text = raw.trim()
            if (text.length !in 1..MAX_URL || text.any { it.isISOControl() || it.isWhitespace() }) return null
            val uri = try {
                URI(text)
            } catch (e: URISyntaxException) {
                return null
            }
            val scheme = uri.scheme?.lowercase()
            val authority = uri.rawAuthority
            val validScheme = scheme == "http" || scheme == "https"
            val validParts = uri.host != null && authority != null && uri.port in -1..MAX_PORT && uri.rawUserInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null
            if (!validScheme || !validParts) return null
            return "$scheme://$authority${uri.rawPath.orEmpty().trimEnd('/')}"
        }
    }
}
