package fr.swisaif.tayef.domain.history

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.ResumePolicy
import fr.swisaif.tayef.domain.progress.WatchedPolicy
import fr.swisaif.tayef.domain.watchnext.ResumeOutcome
import fr.swisaif.tayef.domain.watchnext.WatchNextRef

/**
 * Lecture directe depuis « Continuer à regarder » (ticket #57) : ce qu'une carte d'historique lance, au lieu d'ouvrir la
 * fiche. Même forme que la reprise depuis l'accueil système ([ResumeOutcome.Play]), pour réutiliser la même file de
 * lecture :
 * - film commencé : le film, à sa position enregistrée ;
 * - série, épisode commencé : cet épisode, à sa position ;
 * - série, épisode terminé : l'épisode **suivant**, depuis le début (aucune progression à reprendre).
 *
 * Aucun réseau ici : uniquement la progression locale. [title] : titre affiché sur la carte (film ou série).
 */
object HistoryResume {

    fun of(entry: HistoryEntry, title: String, policy: WatchedPolicy): ResumeOutcome.Play? {
        val sourceId = entry.key.sourceId
        val record = entry.record
        return when (entry.type) {
            ContentType.MOVIE -> ResumeOutcome.Play(
                ref = WatchNextRef(sourceId, ProgressType.MOVIE, entry.contentId),
                title = title,
                record = record,
                startPositionMs = ResumePolicy.autoNextStartMs(record, policy),
            )

            ContentType.SERIES -> {
                val next = entry.upNext
                if (next != null) {
                    ResumeOutcome.Play(
                        ref = WatchNextRef(sourceId, ProgressType.EPISODE, next.contentId, entry.contentId, next.season, next.episode),
                        title = title,
                        // La progression de l'épisode terminé ne décrit pas le suivant : jamais transmise.
                        record = null,
                        startPositionMs = 0L,
                    )
                } else {
                    ResumeOutcome.Play(
                        ref = WatchNextRef(sourceId, ProgressType.EPISODE, record.contentId, entry.contentId, record.season, record.episode),
                        title = title,
                        record = record,
                        startPositionMs = ResumePolicy.autoNextStartMs(record, policy),
                    )
                }
            }

            ContentType.LIVE -> null
        }
    }
}
