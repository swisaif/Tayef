package fr.swisaif.tayef.ui.common

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Demande le focus une fois la mise en page faite. Un élément qui vient d'entrer dans la composition (panneau, barre,
 * liste paresseuse) n'est parfois attaché qu'à l'image suivante : la demande est donc retentée sur [maxFrames] images au
 * plus, puis abandonnée. Ce n'est ni un délai arbitraire ni une boucle : une seule demande aboutit, ou aucune.
 *
 * À appeler depuis un `LaunchedEffect` dont la clé est l'événement qui rend l'élément visible (jamais à chaque
 * recomposition), pour ne pas voler le focus pendant les mises à jour de contenu.
 *
 * @return `true` si le focus a été obtenu.
 */
suspend fun FocusRequester.requestFocusWhenReady(maxFrames: Int = 4): Boolean {
    repeat(maxFrames) {
        withFrameNanos { }
        if (runCatching { requestFocus() }.isSuccess) return true
    }
    return false
}


/**
 * Réessaie [attempt] toutes les [intervalMs] ms jusqu'à ce qu'il réussisse, pendant [timeoutMs] ms au plus (ticket #42 :
 * le contenu d'une catégorie qui vient de s'ouvrir n'est affiché qu'après son chargement). Borné : jamais de boucle
 * infinie, rien n'est retenté après la réussite ou l'échéance.
 *
 * @return `true` si une tentative a réussi avant l'échéance.
 */
suspend fun retryUntil(timeoutMs: Long, intervalMs: Long, attempt: suspend () -> Boolean): Boolean =
    withTimeoutOrNull(timeoutMs) {
        while (!attempt()) delay(intervalMs)
        true
    } ?: false
