package fr.swisaif.tayef.ui.common

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Cause du ticket #47 pour l'ouverture d'une section : `BrowseScreen` attendait ses raccourcis avec
 * `snapshotFlow { vm.state.value.shortcuts.isNotEmpty() }.first { it }`. `vm.state` est un `StateFlow`, pas un état Compose :
 * `snapshotFlow` ne le suit pas, ne produit jamais de seconde valeur, et `first { it }` attendait pour toujours dès que les
 * raccourcis étaient absents au premier calcul (cas normal sur la box : ils sont calculés après l'ouverture de l'écran).
 * Le focus n'allait donc jamais au carrousel et restait sur « Rechercher ».
 *
 * Ces tests fixent le comportement de la bibliothèque dont dépend [hold] : ses lectures doivent être des états Compose.
 */
class SnapshotFlowStateFlowTest {

    private suspend fun <T> collectWhile(read: () -> T, change: () -> Unit): List<T> {
        val seen = mutableListOf<T>()
        kotlinx.coroutines.coroutineScope {
            val job = launch(Dispatchers.Default) { snapshotFlow(read).collect { seen += it } }
            delay(150)
            change()
            Snapshot.sendApplyNotifications()
            delay(300)
            job.cancel()
        }
        return seen
    }

    @Test
    fun `a StateFlow read inside snapshotFlow is never observed`() = runBlocking {
        val flow = MutableStateFlow(false)

        val seen = collectWhile(read = { flow.value }, change = { flow.value = true })

        assertEquals("seule la valeur initiale est émise, la suite est perdue", listOf(false), seen)
    }

    @Test
    fun `a Compose state read inside snapshotFlow is observed`() = runBlocking {
        val state = mutableStateOf(false)

        val seen = collectWhile(read = { state.value }, change = { state.value = true })

        assertEquals(listOf(false, true), seen)
    }
}

