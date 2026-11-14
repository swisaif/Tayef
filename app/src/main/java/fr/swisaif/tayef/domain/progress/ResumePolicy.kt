package fr.swisaif.tayef.domain.progress

import kotlinx.serialization.Serializable

/** Choix proposé avant la lecture d'un contenu (maître 3.14). */
sealed interface StartChoice {
    /** Jamais commencé ou déjà regardé : lecture directe depuis le début, sans fenêtre. */
    data object FromBeginning : StartChoice

    /** Contenu commencé : « Reprendre à … » (focus initial) et « Recommencer depuis le début ». */
    data class OfferResume(val positionMs: Long) : StartChoice
}

object ResumePolicy {

    fun choose(record: ProgressRecord?, policy: WatchedPolicy): StartChoice =
        if (policy.status(record) == WatchStatus.STARTED) {
            StartChoice.OfferResume(record!!.positionMs)
        } else {
            StartChoice.FromBeginning
        }

    /** Enchaînement automatique d'épisode : position enregistrée si commencé, sinon début. */
    fun autoNextStartMs(record: ProgressRecord?, policy: WatchedPolicy): Long =
        if (policy.status(record) == WatchStatus.STARTED) record!!.positionMs else 0L
}

/** Référence minimale d'un épisode, dans l'ordre de lecture. */
@Serializable
data class EpisodeRef(val contentId: String, val season: Int, val number: Int)

/** Dérivations propres aux séries : épisode à reprendre et statut « série terminée ». */
object SeriesProgress {

    private val order = compareBy<EpisodeRef>({ it.season }, { it.number }, { it.contentId })

    /**
     * « Reprendre S2 É5 » : la dernière interaction décide (même règle que la rangée « Continuer la lecture » de
     * l'Accueil, [fr.swisaif.tayef.domain.history.WatchHistory]) :
     * - épisode commencé le plus récent → cet épisode ;
     * - épisode regardé le plus récent → le premier épisode non regardé qui le suit (un épisode terminé n'est jamais
     *   proposé de nouveau, et la fin d'un épisode n'est pas la fin de la série) ;
     * - s'il ne reste rien après lui, l'épisode commencé le plus récent, s'il existe.
     * `null` si rien n'a été lu, si tout est regardé ou si rien ne suit.
     */
    fun resumeCandidate(
        sourceId: String,
        episodes: List<EpisodeRef>,
        records: Map<ProgressKey, ProgressRecord>,
        policy: WatchedPolicy,
    ): EpisodeRef? {
        val sorted = episodes.sortedWith(order)
        fun recordOf(episode: EpisodeRef) = records[ProgressKey(sourceId, ProgressType.EPISODE, episode.contentId)]

        val started = sorted.filter { policy.status(recordOf(it)) == WatchStatus.STARTED }
        val latestStarted = started.maxByOrNull { recordOf(it)!!.updatedAt }
        val latestWatched = sorted
            .filter { policy.status(recordOf(it)) == WatchStatus.WATCHED }
            .maxByOrNull { recordOf(it)!!.updatedAt }

        if (latestWatched == null) return latestStarted
        if (latestStarted != null && recordOf(latestStarted)!!.updatedAt > recordOf(latestWatched)!!.updatedAt) return latestStarted
        val after = sorted.dropWhile { it != latestWatched }.drop(1)
        return after.firstOrNull { policy.status(recordOf(it)) != WatchStatus.WATCHED } ?: latestStarted
    }

    /** Vrai seulement si la liste est complète, non vide, et que tous les épisodes sont regardés. */
    fun isCompleted(
        sourceId: String,
        episodes: List<EpisodeRef>,
        listComplete: Boolean,
        records: Map<ProgressKey, ProgressRecord>,
        policy: WatchedPolicy,
    ): Boolean {
        if (!listComplete || episodes.isEmpty()) return false
        return episodes.all {
            policy.status(records[ProgressKey(sourceId, ProgressType.EPISODE, it.contentId)]) == WatchStatus.WATCHED
        }
    }
}