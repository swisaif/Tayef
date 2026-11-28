package fr.swisaif.tayef.domain.watchnext

import java.net.URLDecoder

/**
 * Vérifie qu'une adresse d'affiche peut être confiée au lanceur du système, qui la télécharge lui-même : seulement
 * `http` ou `https`, jamais d'identifiants dans l'adresse (`user:mot-de-passe@hôte`), jamais le nom d'utilisateur ou le
 * mot de passe de la source, jamais un paramètre qui en porte le nom (`username`, `password`, `token`…).
 * Une affiche refusée n'empêche pas la publication : le lanceur reçoit alors l'image de l'application.
 */
object PosterUriPolicy {

    const val MAX_LENGTH = 2048

    private val NOT_ALPHANUMERIC = "[^A-Za-z0-9]+".toRegex()
    private val SENSITIVE_PARAMETERS = setOf(
        "username", "user", "password", "passwd", "pwd", "pass", "token", "key", "apikey", "api_key", "secret", "auth", "access_token",
    )

    /** L'adresse nettoyée, ou `null` si elle ne doit pas être publiée. */
    fun sanitize(raw: String?, secrets: Collection<String> = emptyList()): String? {
        val url = raw?.trim().orEmpty()
        if (url.isEmpty() || url.length > MAX_LENGTH) return null
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return null
        val scheme = url.substring(0, schemeEnd).lowercase()
        if (scheme != "http" && scheme != "https") return null

        val rest = url.substring(schemeEnd + 3)
        val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
        if (authority.isEmpty() || '@' in authority) return null

        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isNotEmpty() && query.split('&').any { it.substringBefore('=').lowercase() in SENSITIVE_PARAMETERS }) return null

        val decoded = decode(url)
        if (secrets.any { leaks(url, it) || leaks(decoded, it) }) return null
        return url
    }

    private fun decode(url: String): String = try {
        URLDecoder.decode(url, "UTF-8")
    } catch (e: IllegalArgumentException) {
        url
    }

    /** Un secret long est cherché tel quel ; un secret court seulement comme élément entier (sinon presque tout serait refusé). */
    private fun leaks(url: String, secret: String): Boolean {
        val value = secret.trim()
        if (value.isEmpty()) return false
        return if (value.length >= LONG_SECRET) value in url else url.split(NOT_ALPHANUMERIC).any { it == value }
    }

    private const val LONG_SECRET = 4
}

