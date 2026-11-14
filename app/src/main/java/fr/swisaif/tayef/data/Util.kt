package fr.swisaif.tayef.data

import fr.swisaif.tayef.R
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import javax.net.ssl.SSLException
import kotlin.coroutines.cancellation.CancellationException

/** Comme runCatching, mais laisse passer l'annulation des coroutines. */
inline fun <T> attempt(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

fun Throwable.toUserMessage(): String = when (this) {
    is UnknownHostException -> UserText.get(R.string.error_host_not_found, "Serveur introuvable. Vérifie l’adresse.")
    is SocketTimeoutException -> UserText.get(R.string.error_timeout, "Le serveur ne répond pas (délai dépassé).")
    is ConnectException -> UserText.get(R.string.error_connect, "Connexion au serveur impossible.")
    is SSLException -> UserText.get(R.string.error_ssl, "Erreur de connexion sécurisée (SSL).")
    is IOException, is IllegalArgumentException, is IllegalStateException -> message ?: UserText.get(R.string.error_network, "Erreur réseau.")
    else -> message ?: UserText.get(R.string.error_unexpected, "Erreur inattendue.")
}

/** Forme normalisée commune à la recherche et au classement des catégories (voir [SearchTextNormalizer]). */
fun String.normalizedForSearch(): String = SearchTextNormalizer.normalize(this)

fun String?.ratingLabel(): String? =
    this?.replace(',', '.')?.trim()?.toDoubleOrNull()?.takeIf { it > 0 }
        ?.let { String.format(Locale.FRANCE, "%.1f", it) }

fun initials(text: String): String =
    text.split(' ', '-', '|', ':', '.')
        .filter { it.isNotBlank() && it.first().isLetterOrDigit() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifEmpty { "TV" }
