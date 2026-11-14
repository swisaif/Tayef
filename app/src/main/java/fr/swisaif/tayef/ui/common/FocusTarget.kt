package fr.swisaif.tayef.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester

/**
 * Élément qui doit recevoir le focus après une action : le contenu d'origine d'un menu fermé, ou le voisin d'un élément
 * retiré de la liste. Un seul élément porte le [requester] à la fois ([focusTargetFor]) ; [request] retente quelques images
 * (l'élément peut ne pas être encore recomposé) sans jamais boucler.
 *
 * À utiliser depuis un `LaunchedEffect` dont la clé est l'événement (fermeture du menu, mise à jour de la liste), jamais à
 * chaque recomposition : le focus n'est ainsi pas volé pendant les mises à jour de Room ou de pagination.
 */
@Stable
class FocusTarget<K : Any> {
    val requester = FocusRequester()

    var key: K? by mutableStateOf(null)

    /** @return `true` si le focus a été obtenu. */
    suspend fun request(): Boolean = requester.requestFocusWhenReady()
}

/** Donne le demandeur de focus de [target] à l'élément [candidate], seulement s'il est la cible actuelle. */
fun <K : Any> Modifier.focusTargetFor(target: FocusTarget<K>, candidate: K): Modifier =
    if (candidate == target.key) this.focusRequester(target.requester) else this

