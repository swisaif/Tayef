package fr.swisaif.tayef.domain.history

import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.progress.ProgressRecord
import fr.swisaif.tayef.domain.progress.ProgressType
import fr.swisaif.tayef.domain.progress.WatchStatus
import fr.swisaif.tayef.domain.progress.WatchedPolicy

/**
 * Épisode suivant proposé pour une série dont l'épisode le plus récent est terminé. Il a été **identifié par la liste
 * d'épisodes de la source** à la lecture ([ProgressRecord.next]) : jamais déduit, jamais marqué comme regardé.
 */
data class UpNext(val contentId: String, val season: Int?, val episode: Int?)

/**
 * Une entrée d'historique : le contenu et l'enregistrement de progression qui la justifie.
 *
 * - film : [record] est le film commencé ;
 * - série : une seule entrée par série ; [record] est l'épisode commencé à reprendre, ou, si [upNext] n'est pas nul,
 *   l'épisode terminé dont l'épisode suivant est proposé (sans progression : [resumeRecord] est alors `null`).
 */
data class HistoryEntry(
    val key: HistoryKey,
    val record: ProgressRecord,
    val upNext: UpNext? = null,
    /** Dernière lecture : sert au tri et à décider si une entrée retirée reparaît. */
    val lastWatchedAt: Long = record.updatedAt,
) {
    val type: ContentType get() = key.type
    val contentId: String get() = key.contentId

    /** Vrai si l'entrée propose l'épisode suivant (jamais commencé) plutôt qu'une reprise. */
    val isNextEpisode: Boolean get() = upNext != null

    /** Progression à montrer sur la carte : `null` pour un épisode suivant jamais commencé. */
    val resumeRecord: ProgressRecord? get() = if (upNext == null) record else null

    /** Identifiant de l'épisode à reprendre ou proposé (séries seulement). */
    val episodeContentId: String?
        get() = when {
            type != ContentType.SERIES -> null
            upNext != null -> upNext.contentId
            else -> record.contentId
        }

    val season: Int? get() = if (type != ContentType.SERIES) null else upNext?.season ?: record.season

    val episode: Int? get() = if (type != ContentType.SERIES) null else upNext?.episode ?: record.episode
}

/**
 * Historique de visionnage dérivé de la progression : films commencés et, par série, l'épisode à reprendre (l'entrée
 * ouvre la série). Source unique pour l'Accueil (« Continuer la lecture »), le regroupement local « Reprendre » et la
 * publication Watch Next : les trois montrent toujours les mêmes entrées.
 *
 * Série, une seule entrée, selon la **dernière interaction** (enregistrement commencé ou terminé le plus récent) :
 * - épisode commencé (seuil de [WatchedPolicy]) → il est à reprendre ;
 * - épisode terminé → l'épisode suivant, uniquement s'il est identifié (`next` de l'enregistrement) ; s'il est déjà
 *   regardé on passe au suivant, s'il est commencé on le reprend, sinon il est proposé comme « suivant » sans être
 *   marqué regardé ; s'il n'y en a pas, l'épisode commencé le plus récent de la série (s'il existe), sinon rien : la
 *   fin d'un épisode n'est jamais la fin de la série, mais on n'invente pas non plus un épisode inconnu.
 * La progression de chaque épisode reste intacte.
 *
 * Les entrées retirées par l'utilisateur ([HistoryRepository]) en sont exclues tant que le contenu n'a pas été regardé
 * de nouveau. La progression n'est jamais modifiée : le statut « regardé », les positions et les autres épisodes d'une
 * série restent intacts. Une synchronisation du catalogue ne change rien : seule la progression compte.
 */
object WatchHistory {

    /** Une entrée retirée à [hiddenAt] reparaît dès que sa dernière lecture lui est postérieure. */
    fun isVisible(lastWatchedAt: Long, hiddenAt: Long?): Boolean = hiddenAt == null || lastWatchedAt > hiddenAt

    /** Entrées visibles de la source [sourceId], de la plus récente à la plus ancienne (départage stable). */
    fun entries(
        sourceId: String,
        records: Collection<ProgressRecord>,
        policy: WatchedPolicy,
        hidden: Map<HistoryKey, Long> = emptyMap(),
    ): List<HistoryEntry> {
        val mine = records.filter { it.sourceId == sourceId }
        val movies = mine
            .filter { it.type == ProgressType.MOVIE && policy.status(it) == WatchStatus.STARTED }
            .map { HistoryEntry(HistoryKey(sourceId, ContentType.MOVIE, it.contentId), it) }
        val series = mine
            .filter { it.type == ProgressType.EPISODE && it.seriesId != null }
            .groupBy { it.seriesId!! }
            .mapNotNull { (seriesId, episodes) -> seriesEntry(HistoryKey(sourceId, ContentType.SERIES, seriesId), episodes, policy) }
        return (movies + series)
            .filter { isVisible(it.lastWatchedAt, hidden[it.key]) }
            .sortedByDescending { it.lastWatchedAt }
    }

    private fun seriesEntry(key: HistoryKey, episodes: List<ProgressRecord>, policy: WatchedPolicy): HistoryEntry? {
        val relevant = episodes.filter { policy.status(it) != WatchStatus.NOT_STARTED }
        val latest = relevant.maxByOrNull { it.updatedAt } ?: return null
        if (policy.status(latest) == WatchStatus.STARTED) return HistoryEntry(key, latest)

        // Le plus récent est terminé : on suit la chaîne des épisodes suivants identifiés (bornée : jamais de boucle).
        val byId = episodes.associateBy { it.contentId }
        val visited = hashSetOf(latest.contentId)
        var current = latest
        while (true) {
            val next = current.next ?: break
            if (!visited.add(next.contentId)) break
            val nextRecord = byId[next.contentId]
            when (nextRecord?.let { policy.status(it) }) {
                null, WatchStatus.NOT_STARTED ->
                    return HistoryEntry(key, latest, UpNext(next.contentId, next.season, next.number), latest.updatedAt)
                WatchStatus.STARTED -> return HistoryEntry(key, nextRecord!!, null, latest.updatedAt)
                WatchStatus.WATCHED -> current = nextRecord!!
            }
        }
        return relevant
            .filter { policy.status(it) == WatchStatus.STARTED }
            .maxByOrNull { it.updatedAt }
            ?.let { HistoryEntry(key, it) }
    }
}



