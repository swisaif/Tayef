package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.ContentType
import java.util.concurrent.ConcurrentHashMap

/**
 * Visuels des tuiles de l'Accueil retenus pour la session (processus) : une fois choisis pour une source et une section,
 * ils ne changent plus, même après une actualisation du catalogue ou un retour à l'Accueil (ticket #2 : visuel stable).
 * Seuls les choix **non vides** sont retenus : une section encore sans catalogue sera choisie plus tard.
 */
class HomeTileArtMemory {
    private val chosen = ConcurrentHashMap<String, List<String>>()

    fun get(sourceId: String, type: ContentType): List<String>? = chosen[key(sourceId, type)]

    /** Retient [images] si la section n'a pas encore de visuel ; rend le visuel retenu (le premier choisi gagne). */
    fun remember(sourceId: String, type: ContentType, images: List<String>): List<String> =
        if (images.isEmpty()) chosen[key(sourceId, type)].orEmpty()
        else chosen.putIfAbsent(key(sourceId, type), images) ?: images

    fun clear() = chosen.clear()

    private fun key(sourceId: String, type: ContentType) = "$sourceId:${type.name}"
}
