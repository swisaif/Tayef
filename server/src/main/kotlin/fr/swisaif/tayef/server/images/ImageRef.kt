package fr.swisaif.tayef.server.images

import fr.swisaif.tayef.server.catalog.CatalogSection
import java.util.Base64

/**
 * Référence **opaque** d'une image du catalogue (ticket #168) : elle désigne un élément de la copie du compte (section et
 * identifiant), **jamais une adresse**. Sans cela, `/img/…` serait un proxy ouvert (SSRF). En base64 « URL » sans bourrage :
 * les identifiants du fournisseur peuvent contenir `/` ou d'autres caractères d'un chemin.
 */
object ImageRef {

    private const val MAX_ID = 64
    private val KINDS = mapOf(CatalogSection.LIVE to 'l', CatalogSection.MOVIE to 'm', CatalogSection.SERIES to 's')

    /** Référence de l'image de l'élément [itemId] de [section] (logo, affiche ou jaquette). */
    fun of(section: CatalogSection, itemId: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString("${KINDS.getValue(section)}:$itemId".toByteArray(Charsets.UTF_8))

    /** Section et identifiant désignés, ou `null` si la référence n'est pas une des nôtres. */
    fun parse(ref: String): Pair<CatalogSection, String>? {
        if (ref.isEmpty() || ref.length > 200) return null
        val text = try {
            String(Base64.getUrlDecoder().decode(ref), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (text.length < 3 || text[1] != ':') return null
        val section = KINDS.entries.firstOrNull { it.value == text[0] }?.key ?: return null
        val id = text.substring(2)
        return if (id.isEmpty() || id.length > MAX_ID) null else section to id
    }
}
