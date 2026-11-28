package fr.swisaif.tayef.testutil

import kotlinx.coroutines.delay

/**
 * Exécute [block] et renvoie l'exception de type [T] qu'il doit lever.
 * Échoue (AssertionError) si rien n'est levé ou si l'exception a un autre type.
 * Inline : [block] peut appeler des fonctions `suspend` depuis un test coroutine.
 */
inline fun <reified T : Throwable> expectFailure(block: () -> Unit): T {
    try {
        block()
    } catch (e: Throwable) {
        if (e is T) return e
        throw AssertionError("Exception attendue de type ${T::class.java.name}, reçue : $e", e)
    }
    throw AssertionError("Exception attendue de type ${T::class.java.name}, aucune exception levée.")
}

/**
 * Attend (temps RÉEL, sondage toutes les 10 ms) qu'une condition devienne vraie : réservé aux tests dont le travail
 * se fait sur de vrais threads (DataStore, OkHttp, `Dispatchers.IO`). Échoue avec [description] après [timeoutMs].
 * Les tests à temps virtuel (`runTest`) n'ont jamais besoin de cette fonction.
 */
suspend fun awaitCondition(description: String, timeoutMs: Long = 10_000, condition: suspend () -> Boolean) {
    val deadline = System.nanoTime() + timeoutMs * 1_000_000
    while (!condition()) {
        if (System.nanoTime() > deadline) {
            TimeoutDiagnostics.report("awaitCondition : $description")
            throw AssertionError("Délai dépassé ($timeoutMs ms) : $description")
        }
        delay(10)
    }
}
