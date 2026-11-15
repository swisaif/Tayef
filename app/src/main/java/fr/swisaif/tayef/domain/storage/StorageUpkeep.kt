package fr.swisaif.tayef.domain.storage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Entretien du stockage hors navigation (ticket #61) : à la fin d'une synchronisation, [compact] est appelé une fois,
 * **jamais pendant une lecture vidéo** (il attend la fin de la lecture) et **jamais pendant une synchronisation** (une
 * nouvelle synchronisation annule l'attente en cours ; l'entretien reprend à la fin de la suivante).
 *
 * [compact] décide lui-même s'il y a quelque chose à faire (voir [StoragePolicy.shouldCompact]) et ne lève pas : une
 * erreur d'entretien ne doit jamais arrêter l'application ; elle est ignorée ici aussi par prudence.
 */
class StorageUpkeep(
    scope: CoroutineScope,
    syncInProgress: Flow<Boolean>,
    private val playbackActive: StateFlow<Boolean>,
    private val compact: suspend () -> Unit,
) {
    /** Une synchronisation a eu lieu depuis le dernier entretien. */
    @Volatile
    private var syncSeen = false

    init {
        scope.launch {
            syncInProgress.distinctUntilChanged().collectLatest { running ->
                if (running) {
                    syncSeen = true
                    return@collectLatest
                }
                // Valeur initiale « aucune synchronisation » : rien à entretenir.
                if (!syncSeen) return@collectLatest
                do {
                    playbackActive.first { !it }
                } while (playbackActive.value)
                try {
                    compact()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Entretien facultatif : on réessaiera à la fin de la prochaine synchronisation.
                }
                syncSeen = false
            }
        }
    }
}

