package fr.swisaif.tayef.ui.navigation

import fr.swisaif.tayef.data.Episode
import fr.swisaif.tayef.data.PlayItem
import fr.swisaif.tayef.data.XtreamRepository
import fr.swisaif.tayef.data.attempt
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.watchnext.ResumeOutcome
import kotlinx.coroutines.withTimeoutOrNull

/** File de lecture d'une reprise demandée par l'accueil système : les éléments et l'indice de celui à lancer. */
class ResumeQueue(val items: List<PlayItem>, val index: Int)

/** Au-delà, on lance l'épisode seul avec ce que la progression locale connaît : la reprise n'attend jamais longtemps le réseau. */
private const val SERIES_DETAIL_TIMEOUT_MS = 6_000L

/**
 * Construit la file de lecture d'une reprise, **à l'intérieur de Tayef** : l'adresse du flux et les identifiants
 * sont composés ici, jamais transmis par le lien.
 *
 * - film : un seul élément, depuis la progression locale (titre, affiche, extension), sans aucun accès réseau ;
 * - épisode : la liste d'épisodes de la série (une requête légère, jamais une synchronisation des catalogues), pour
 *   que l'épisode suivant s'enchaîne comme depuis la fiche ; si elle n'est pas joignable, l'épisode seul, depuis la
 *   progression locale (hors connexion, le lecteur signalera l'échec de lecture comme d'habitude) ;
 * - `null` si le contenu n'existe plus (épisode absent de la liste de la série) : l'appelant affiche un message clair.
 */
suspend fun buildResumeQueue(repository: XtreamRepository, outcome: ResumeOutcome.Play): ResumeQueue? {
    val ref = outcome.ref
    val record = outcome.record
    return when (ref.type) {
        ProgressType.MOVIE ->
            ResumeQueue(listOf(repository.movieItem(ref.contentId, outcome.title, record?.extension, record?.image)), 0)

        ProgressType.EPISODE -> {
            val seriesId = ref.seriesId ?: return null
            val detail = withTimeoutOrNull(SERIES_DETAIL_TIMEOUT_MS) { attempt { repository.seriesDetail(seriesId) } }?.getOrNull()
            if (detail != null) {
                val series = detail.copy(title = detail.title.ifBlank { outcome.title }, cover = detail.cover ?: record?.image)
                val index = repository.orderedEpisodes(series).indexOfFirst { it.id == ref.contentId }
                if (index < 0) null else ResumeQueue(repository.episodePlaylist(series), index)
            } else {
                val episode = Episode(
                    id = ref.contentId,
                    season = ref.season ?: 1,
                    number = ref.episode ?: 0,
                    title = outcome.title,
                    plot = null,
                    image = null,
                    duration = null,
                    extension = record?.extension,
                )
                val next = record?.next?.let { Episode(it.contentId, it.season, it.number, "", null, null, null, null) }
                ResumeQueue(listOf(repository.episodeItem(episode, seriesId, outcome.title, record?.image, next)), 0)
            }
        }

        ProgressType.SERIES -> null
    }
}

