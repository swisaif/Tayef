package fr.swisaif.tayef.domain.search

import java.util.Locale

/**
 * Recherche vocale (ticket #95) : la reconnaissance est faite par le service vocal du système (aucun son ni texte
 * conservé par Tayef) ; Tayef ne reçoit que le texte reconnu, traité comme une saisie au clavier.
 */
object VoiceQuery {

    /** Premier texte reconnu non vide, sans espaces superflues ; `null` si rien n'a été reconnu. */
    fun best(results: List<String?>?): String? =
        results.orEmpty().firstNotNullOfOrNull { it?.trim()?.replace(SPACES, " ")?.takeIf { text -> text.isNotEmpty() } }

    /** Langue demandée au service vocal : celle de l'interface (français ou arabe), sinon le français. */
    fun languageTag(interfaceLocale: Locale): String = when (interfaceLocale.language) {
        "ar" -> "ar"
        else -> "fr-FR"
    }

    private val SPACES = Regex("\\s+")
}
