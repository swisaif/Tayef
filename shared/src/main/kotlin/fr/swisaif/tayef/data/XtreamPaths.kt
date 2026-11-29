package fr.swisaif.tayef.data

/**
 * Adresses de lecture Xtream (`/live/…`, `/movie/…`, `/series/…`), les mêmes pour la box et le serveur de Tayef web
 * (ticket #169). L'utilisateur et le mot de passe sont **dans le chemin** (c'est le protocole Xtream) : ces adresses ne
 * sont jamais affichées, journalisées ni envoyées au navigateur.
 *
 * [server] est l'adresse du serveur déjà normalisée (sans `/` final).
 */
object XtreamPaths {

    /** Chemin du Direct sans extension (la box ajoute `.m3u8` ou `.ts` selon le format de sortie). */
    fun liveBase(server: String, username: String, password: String, streamId: String): String =
        "$server/live/${encode(username)}/${encode(password)}/$streamId"

    fun movie(server: String, username: String, password: String, streamId: String, extension: String?): String =
        "$server/movie/${encode(username)}/${encode(password)}/$streamId.${extension(extension)}"

    fun episode(server: String, username: String, password: String, episodeId: String, extension: String?): String =
        "$server/series/${encode(username)}/${encode(password)}/$episodeId.${extension(extension)}"

    /** Extension d'un film ou d'un épisode : celle de la source sans point, ou `mp4` si elle manque. */
    fun extension(raw: String?): String = raw?.trim()?.trimStart('.')?.takeIf { it.isNotBlank() } ?: "mp4"

    /**
     * Codage d'un segment de chemin, **identique** à `android.net.Uri.encode` (vérifié par un essai Robolectric) : lettres,
     * chiffres et `_-!.~'()*` gardés ; tout le reste en `%XX` (majuscules) des octets UTF-8.
     */
    fun encode(value: String): String {
        val out = StringBuilder(value.length + 8)
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val b = byte.toInt() and 0xff
            val c = b.toChar()
            if (b < 0x80 && (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in ALLOWED)) {
                out.append(c)
            } else {
                out.append('%').append(HEX[b shr 4]).append(HEX[b and 0x0f])
            }
        }
        return out.toString()
    }

    private const val ALLOWED = "_-!.~'()*"
    private const val HEX = "0123456789ABCDEF"
}
