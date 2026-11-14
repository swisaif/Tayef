package fr.swisaif.tayef.domain.progress

import fr.swisaif.tayef.domain.Clock

/** Instantané de l'état du lecteur transmis au suivi de progression. */
data class PlaybackPoint(val positionMs: Long, val durationMs: Long, val isPlaying: Boolean)

/** Destination des enregistrements : écriture asynchrone hors thread principal, dans une portée qui survit à l'écran. */
fun interface ProgressSink {
    fun write(record: ProgressRecord)
}

/**
 * Décide quand écrire la progression d'un film ou d'un épisode (maître 3.14) :
 * environ toutes les [intervalMs] pendant la lecture effective, à la pause, après un déplacement stabilisé,
 * à la fin de lecture, à la sortie du lecteur, au passage en arrière-plan et au changement de contenu.
 *
 * Règles : aucune écriture tant que la lecture n'a jamais démarré (erreur de chargement) ; une position valide n'est
 * jamais écrasée par 0 ; la fin de lecture vaut toujours « regardé » ; pas d'écriture identique à la précédente.
 */
class ProgressTracker(
    private val sink: ProgressSink,
    private val watchedPolicy: () -> WatchedPolicy,
    private val clock: Clock,
    private val intervalMs: Long = PERIODIC_INTERVAL_MS,
) {
    private var target: ProgressTarget? = null
    private var started = false
    private var lastWriteElapsedMs = 0L
    private var lastPositionMs = NOTHING_WRITTEN
    private var lastCompleted = false
    private var endReached = false

    /** Nouveau contenu à suivre ; `null` désactive le suivi (LIVE). Appeler [flush] avant de changer de contenu. */
    fun begin(target: ProgressTarget?) {
        this.target = target
        started = false
        lastWriteElapsedMs = 0L
        lastPositionMs = NOTHING_WRITTEN
        lastCompleted = false
        endReached = false
    }

    /** À appeler régulièrement (environ chaque seconde) tant que le lecteur existe. */
    fun onProgress(point: PlaybackPoint) {
        if (target == null || !point.isPlaying) return
        if (!started) {
            started = true
            lastWriteElapsedMs = clock.elapsedMs()
            return
        }
        if (clock.elapsedMs() - lastWriteElapsedMs >= intervalMs) write(point, ended = false)
    }

    fun onPaused(point: PlaybackPoint) = write(point, ended = false)

    fun onSeekSettled(point: PlaybackPoint) = write(point, ended = false)

    fun onEnded(point: PlaybackPoint) = write(point, ended = true)

    /** Sortie du lecteur, arrière-plan ou changement de contenu. */
    fun flush(point: PlaybackPoint) = write(point, ended = false)

    private fun write(point: PlaybackPoint, ended: Boolean) {
        val current = target ?: return
        if (!started) return
        if (ended) endReached = true
        val duration = if (point.durationMs > 0) point.durationMs else current.durationHintMs
        val position = if (ended && duration > 0) duration else point.positionMs.coerceAtLeast(0L)
        if (position <= 0L && !ended) return
        // Durée inconnue : la fin de lecture reste acquise, une écriture de sortie ne retire pas « regardé ».
        val completed = watchedPolicy().completionOf(position, duration, ended) || (endReached && duration <= 0L)
        val now = clock.nowMs()
        if (position == lastPositionMs && completed == lastCompleted) {
            lastWriteElapsedMs = clock.elapsedMs()
            return
        }
        sink.write(
            ProgressRecord(
                sourceId = current.sourceId,
                type = current.type,
                contentId = current.contentId,
                seriesId = current.seriesId,
                season = current.season,
                episode = current.episode,
                positionMs = position,
                durationMs = duration,
                completed = completed,
                updatedAt = now,
                title = current.title,
                image = current.image,
                extension = current.extension,
                next = current.next,
            ),
        )
        lastWriteElapsedMs = clock.elapsedMs()
        lastPositionMs = position
        lastCompleted = completed
    }

    companion object {
        const val PERIODIC_INTERVAL_MS = 10_000L
        private const val NOTHING_WRITTEN = -1L
    }
}
