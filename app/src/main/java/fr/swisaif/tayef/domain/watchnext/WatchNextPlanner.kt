package fr.swisaif.tayef.domain.watchnext

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.history.HistoryEntry
import fr.swisaif.tayef.domain.history.WatchHistory
import fr.swisaif.tayef.domain.progress.ProgressType

/**
 * Détermine ce qui doit figurer à l'accueil du système (Watch Next), uniquement depuis la progression locale et avec
 * **les mêmes entrées que la rangée « Continuer la lecture »** de Tayef ([WatchHistory]) :
 * - films commencés → `CONTINUE` ;
 * - série : une seule carte, l'épisode commencé à reprendre → `CONTINUE`, ou l'épisode suivant identifié → `NEXT` ;
 * - jamais les favoris, les chaînes LIVE, ni un contenu simplement ouvert (aucune progression) ;
 * - un contenu terminé, ou retiré de l'historique par l'utilisateur, n'en fait plus partie.
 *
 * Une entrée sans titre connu, ou dont la durée ou la position ne sont pas valides (CONTINUE), n'est pas publiée : le
 * lanceur ne pourrait ni l'afficher ni en montrer la progression. Elle reste dans la progression locale.
 */
object WatchNextPlanner {

    /** Au plus ce nombre de cartes : on ne publie jamais tout le catalogue ni tout l'historique. */
    const val MAX_ENTRIES = 10

    fun plan(state: WatchNextState): List<WatchNextEntry> =
        WatchHistory.entries(state.sourceId, state.records, state.policy, state.hidden)
            .mapNotNull { entryOf(state, it) }
            .take(MAX_ENTRIES)

    private fun entryOf(state: WatchNextState, entry: HistoryEntry): WatchNextEntry? {
        val record = entry.record
        val title = record.title?.takeIf { it.isNotBlank() } ?: return null
        val poster = PosterUriPolicy.sanitize(record.image, state.secrets)

        val ref: WatchNextRef
        val kind: WatchNextKind
        when (entry.type) {
            ContentType.MOVIE -> {
                ref = WatchNextRef(state.sourceId, ProgressType.MOVIE, entry.contentId)
                kind = WatchNextKind.CONTINUE
            }
            ContentType.SERIES -> {
                val episodeId = entry.episodeContentId ?: return null
                ref = WatchNextRef(state.sourceId, ProgressType.EPISODE, episodeId, entry.contentId, entry.season, entry.episode)
                kind = if (entry.isNextEpisode) WatchNextKind.NEXT else WatchNextKind.CONTINUE
            }
            ContentType.LIVE -> return null
        }

        val resume = entry.resumeRecord
        val position = if (kind == WatchNextKind.CONTINUE) resume?.positionMs ?: 0L else 0L
        val duration = if (kind == WatchNextKind.CONTINUE) resume?.durationMs ?: 0L else 0L
        if (kind == WatchNextKind.CONTINUE && !isValidProgress(position, duration)) return null

        return WatchNextEntry(
            token = WatchNextTokens.of(ref),
            ref = ref,
            kind = kind,
            title = title,
            posterUrl = poster,
            positionMs = position,
            durationMs = duration,
            lastEngagementMs = entry.lastWatchedAt,
        )
    }

    /** Position et durée utilisables par le lanceur : entiers positifs, position strictement avant la fin. */
    fun isValidProgress(positionMs: Long, durationMs: Long): Boolean =
        durationMs in 1..Int.MAX_VALUE && positionMs in 1 until durationMs
}

