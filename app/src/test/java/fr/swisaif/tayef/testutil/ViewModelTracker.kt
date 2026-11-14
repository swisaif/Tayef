package fr.swisaif.tayef.testutil

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * ViewModels créés par un test, **fermés à la fin** comme le ferait l'écran : leur portée est annulée et l'on attend la fin
 * de leurs calculs en cours **avant** `Dispatchers.resetMain()`. Sans cela, un calcul hors du thread principal (groupes,
 * visuels) se terminait après le test et faisait échouer le test suivant (« uncaught exceptions before the test started »).
 */
class ViewModelTracker {
    private val store = ViewModelStore()
    private val created = mutableListOf<ViewModel>()

    fun <T : ViewModel> track(vm: T): T {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <V : ViewModel> create(modelClass: Class<V>): V = vm as V
        }
        ViewModelProvider(store, factory)["vm${created.size}", vm.javaClass]
        created += vm
        return vm
    }

    /** À appeler dans `@After`, avant `Dispatchers.resetMain()`. */
    fun closeAll() {
        val jobs = created.mapNotNull { it.viewModelScope.coroutineContext[Job] }
        store.clear()
        runBlocking { withTimeout(10_000) { jobs.forEach { it.join() } } }
        created.clear()
    }
}
