package fr.swisaif.tayef.ui.common

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop

/**
 * Recharge un écran à chaque mise à jour du catalogue **sans jamais affamer le chargement** (ticket #66).
 *
 * Pendant une première synchronisation, le catalogue prévient les écrans toutes les 1,5 s. Avant, chaque mise à jour
 * annulait le chargement en cours pour en relancer un : sur la box, un chargement (catégories, comptages sur une base en
 * cours d'écriture) dure plus de 1,5 s, il n'aboutissait donc jamais et l'écran restait en « chargement » jusqu'à la fin
 * de la synchronisation.
 *
 * Ici, une mise à jour **laisse finir** le chargement en cours ([current]), puis en lance un seul ([reload]) et attend sa
 * fin ; les mises à jour arrivées entre-temps sont regroupées en une seule (la plus récente). La première valeur (état
 * actuel, déjà chargé à l'ouverture) est ignorée. Un chargement demandé par l'utilisateur peut toujours remplacer celui-ci.
 */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun reloadOnEachUpdate(updates: StateFlow<Long>, current: () -> Job?, reload: () -> Unit) {
    updates.drop(1).conflate().collect {
        current()?.join()
        reload()
        current()?.join()
    }
}
