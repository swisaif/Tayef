package fr.swisaif.tayef.data

import kotlin.coroutines.cancellation.CancellationException

/** Comme runCatching, mais laisse passer l'annulation des coroutines. */
inline fun <T> attempt(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
