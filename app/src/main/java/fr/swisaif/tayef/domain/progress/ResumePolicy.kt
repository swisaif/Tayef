package fr.swisaif.tayef.domain.progress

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
data class EpisodeRef(val contentId: String, val season: Int, val number: Int)

/** Dérivations propres aux séries : épisode à reprendre et statut « série terminée ». */
object SeriesProgress {

    private val order = compareBy<EpisodeRef>({ it.season }, { it.number }, { it.contentId })

    /**
     * « Reprendre S2 É5 » : l'épisode commencé le plus récent, sinon l'épisode non regardé qui suit le dernier regardé
     * (le plus récemment lu). `null` si rien n'a été lu, si tout est regardé ou si rien ne suit.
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
        if (started.isNotEmpty()) return started.maxBy { recordOf(it)!!.updatedAt }

        val lastWatched = sorted
            .filter { policy.status(recordOf(it)) == WatchStatus.WATCHED }
            .maxByOrNull { recordOf(it)!!.updatedAt } ?: return null
        val after = sorted.dropWhile { it != lastWatched }.drop(1)
        return after.firstOrNull { policy.status(recordOf(it)) != WatchStatus.WATCHED }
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
