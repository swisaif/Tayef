package fr.swisaif.tayef.domain.sync

import fr.swisaif.tayef.domain.progress.EpisodeRef

/**
 * Limites des reprises et favoris échangés entre la box et le serveur Tayef (#170, #230), une seule source de vérité :
 * le serveur refuse **tout** un envoi dont une valeur en sort (`SyncRules`) ; la box n'envoie que ce qui y entre.
 */
object SyncLimits {
    const val MAX_TITLE = 300
    const val MAX_IMAGE = 2048

    /** Position et durée bornées (7 jours) : au-delà, la valeur est fausse. */
    const val MAX_MEDIA_MS = 7 * 24 * 60 * 60 * 1000L
    const val MAX_NUMBER = 100_000

    private val ID = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val EXTENSION = Regex("^[A-Za-z0-9]{1,10}$")
    private const val NUL = '\u0000'

    fun progress(
        contentId: String,
        seriesId: String?,
        season: Int?,
        episode: Int?,
        positionMs: Long,
        durationMs: Long,
        updatedAt: Long,
        title: String?,
        image: String?,
        extension: String?,
        next: EpisodeRef?,
    ): Boolean =
        id(contentId) && (seriesId == null || id(seriesId)) && number(season) && number(episode) &&
            media(positionMs) && media(durationMs) && updatedAt >= 0 &&
            title(title) && image(image) && extension(extension) && (next == null || next(next))

    fun favorite(id: String, title: String, deleted: Boolean, updatedAt: Long, image: String?, extension: String?): Boolean =
        id(id) && title(title) && (deleted || title.isNotBlank()) && updatedAt >= 0 && image(image) && extension(extension)

    fun id(value: String): Boolean = ID.matches(value)

    fun number(value: Int?): Boolean = value == null || value in 0..MAX_NUMBER

    fun media(value: Long): Boolean = value in 0..MAX_MEDIA_MS

    /** Titre borné, sans caractère nul : PostgreSQL le refuse dans un texte (erreur 500, #218, #234). */
    fun title(value: String?): Boolean = value == null || (value.length <= MAX_TITLE && NUL !in value)

    fun extension(value: String?): Boolean = value == null || EXTENSION.matches(value)

    /** Affiche : adresse http ou https sans espace ni caractère nul, bornée ; jamais une autre forme. */
    fun image(value: String?): Boolean = value == null ||
        (value.length <= MAX_IMAGE && (value.startsWith("http://") || value.startsWith("https://")) && value.none { it.isWhitespace() || it == NUL })

    fun next(ref: EpisodeRef): Boolean = id(ref.contentId) && ref.season in 0..MAX_NUMBER && ref.number in 0..MAX_NUMBER

    /**
     * Titre tel qu'envoyé par la box : caractère nul retiré (il n'a pas de sens dans un titre), puis ramené à [MAX_TITLE]
     * caractères sans couper un caractère en deux (paire de substitution : emoji…).
     */
    fun cleanTitle(value: String): String = clipTitle(if (NUL in value) value.replace(NUL.toString(), "") else value)

    /** Titre ramené à [MAX_TITLE] caractères sans couper un caractère en deux (paire de substitution : emoji…). */
    fun clipTitle(value: String): String {
        if (value.length <= MAX_TITLE) return value
        val end = if (Character.isHighSurrogate(value[MAX_TITLE - 1])) MAX_TITLE - 1 else MAX_TITLE
        return value.substring(0, end)
    }
}
