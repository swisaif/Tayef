package fr.swisaif.tayef.server.catalog

import fr.swisaif.tayef.domain.catalog.DetailExtras
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Un épisode d'une série (ticket #165). **Chaque champ absent de la source est `null`** : ni saison 1, ni numéro 0, ni titre
 * « Épisode N » inventés ; l'affichage choisit son texte.
 */
class SeriesEpisode(
    val id: String,
    val season: Int?,
    val number: Int?,
    val title: String?,
    val plot: String?,
    val image: String?,
    val duration: String?,
    val extension: String?,
)

/**
 * Fiche d'une série lue à la demande (`get_series_info`) et gardée jusqu'à [expiresAtMs] (ticket #165). Les adresses d'images
 * qu'elle contient sont celles du fournisseur : jamais envoyées au navigateur (affichage masqué).
 */
class SeriesInfo(
    val title: String?,
    val cover: String?,
    val backdrop: String?,
    val plot: String?,
    val genre: String?,
    val cast: String?,
    val year: String?,
    val rating: String?,
    val trailer: String?,
    val director: String?,
    val episodeMinutes: Int?,
    val episodes: List<SeriesEpisode>,
    val fetchedAtMs: Long = 0,
    val expiresAtMs: Long = 0,
) {
    fun at(fetchedAtMs: Long, expiresAtMs: Long) = SeriesInfo(
        title, cover, backdrop, plot, genre, cast, year, rating, trailer, director, episodeMinutes, episodes, fetchedAtMs, expiresAtMs,
    )

    override fun toString(): String = "SeriesInfo(<masqué>)"
}

/**
 * Lecture d'une réponse `get_series_info`. **Ce n'est pas une copie de la lecture de la box** (`parseSeries`) : celle-ci donne
 * des valeurs d'affichage par défaut (saison 1, numéro 0, titre « Épisode N »), ici une donnée absente reste absente (`null`).
 * Même tolérance sur la forme : `episodes` est un objet par saison (`{"1": [...]}`), un tableau d'épisodes ou un tableau de
 * tableaux, selon les panels. Un épisode sans identifiant est ignoré.
 */
object SeriesInfoParser {

    const val MAX_EPISODES = 5_000

    /** `null` si la réponse n'est pas un objet. */
    fun parse(root: JsonElement): SeriesInfo? {
        val obj = root as? JsonObject ?: return null
        val info = obj["info"] as? JsonObject
        val episodes = ArrayList<SeriesEpisode>()

        fun add(seasonKey: Int?, raw: JsonElement) {
            if (episodes.size >= MAX_EPISODES) return
            val o = raw as? JsonObject ?: return
            val id = o.text("id", MAX_ID) ?: return
            val detail = o["info"] as? JsonObject
            episodes += SeriesEpisode(
                id = id,
                season = o.text("season", MAX_ID)?.toIntOrNull() ?: seasonKey,
                number = o.text("episode_num", MAX_ID)?.toIntOrNull(),
                title = o.text("title", MAX_NAME),
                plot = detail?.text("plot", MAX_PLOT),
                image = detail?.text("movie_image", MAX_URL),
                duration = detail?.text("duration", MAX_ID),
                extension = o.text("container_extension", MAX_ID),
            )
        }

        when (val raw = obj["episodes"]) {
            is JsonObject -> raw.forEach { (season, list) -> (list as? JsonArray)?.forEach { add(season.toIntOrNull(), it) } }
            is JsonArray -> raw.forEach { entry -> if (entry is JsonArray) entry.forEach { add(null, it) } else add(null, entry) }
            else -> Unit
        }
        return SeriesInfo(
            title = info?.text("name", MAX_NAME),
            cover = info?.text("cover", MAX_URL),
            backdrop = info?.firstText("backdrop_path", MAX_URL),
            plot = info?.text("plot", MAX_PLOT),
            genre = info?.text("genre", MAX_NAME),
            cast = info?.text("cast", MAX_PLOT),
            // L'année est celle de la source, seulement si elle commence bien par quatre chiffres.
            year = (info?.text("releaseDate", MAX_ID) ?: info?.text("release_date", MAX_ID))?.take(4)?.takeIf { y -> y.length == 4 && y.all { it.isDigit() } },
            rating = info?.text("rating", MAX_ID),
            trailer = DetailExtras.trailerId(info?.text("youtube_trailer", MAX_URL)),
            director = info?.text("director", MAX_NAME),
            episodeMinutes = DetailExtras.episodeMinutes(info?.text("episode_run_time", MAX_ID)),
            episodes = episodes,
        )
    }

    private const val MAX_PLOT = 5_000

    private fun JsonObject.text(key: String, max: Int): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.clean(max)?.takeIf { it.isNotEmpty() }

    private fun JsonObject.firstText(key: String, max: Int): String? = when (val value = this[key]) {
        is JsonArray -> (value.firstOrNull() as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.clean(max)
        is JsonPrimitive -> value.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.clean(max)
        else -> null
    }
}
