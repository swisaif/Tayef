package fr.swisaif.tayef.domain.refresh

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Mise à jour régulière du catalogue pendant que Tayef est au premier plan (ticket #54) : toutes les [checkEveryMs], une
 * demande ordinaire ([RefreshReason.FOREGROUND]) ; [CatalogSync] ne télécharge que les sections plus vieilles que
 * [RefreshPolicy.maxAgeMs] (2 h). Une vérification ne coûte donc presque rien.
 *
 * Jamais pendant une lecture ([playbackActive]) : le téléchargement et l'écriture du catalogue ne concurrencent pas la
 * vidéo sur un boîtier peu puissant ; la vérification attend la fin de la lecture. Sans source ([canRefresh] faux), rien.
 */
class PeriodicRefresh(
    private val sync: CatalogSync,
    private val playbackActive: StateFlow<Boolean>,
    private val canRefresh: () -> Boolean,
    private val checkEveryMs: Long = CHECK_EVERY_MS,
) {

    /** Boucle à lancer tant que l'application est visible (`repeatOnLifecycle(STARTED)`) : l'annulation l'arrête. */
    suspend fun run(): Nothing {
        while (true) {
            delay(checkEveryMs)
            playbackActive.first { !it }
            if (canRefresh()) sync.request(RefreshReason.FOREGROUND)
        }
    }

    companion object {
        const val CHECK_EVERY_MS = 15L * 60 * 1000
    }
}
