package fr.swisaif.tayef.testutil

import java.io.File

/**
 * Ticket #149 : quand une attente en temps réel dépasse son délai, garde l'état de la JVM de test à cet instant (tas, fils
 * actifs et leur pile) dans `build/timeout-diagnostics.txt`. Un test intermittent qui n'échoue que dans la suite complète ne
 * peut se comprendre que par ce qui occupait la JVM à ce moment-là.
 */
object TimeoutDiagnostics {

    fun report(label: String) {
        runCatching {
            val runtime = Runtime.getRuntime()
            val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / MB
            val text = buildString {
                appendLine("==== $label")
                appendLine("heure=${System.currentTimeMillis()} tas utilisé=$usedMb Mo / max=${runtime.maxMemory() / MB} Mo processeurs=${runtime.availableProcessors()}")
                val stacks = Thread.getAllStackTraces()
                appendLine("fils=${stacks.size}")
                stacks.entries.sortedBy { it.key.name }.forEach { (thread, stack) ->
                    appendLine("-- ${thread.name} [${thread.state}] daemon=${thread.isDaemon}")
                    stack.take(MAX_FRAMES).forEach { appendLine("     at $it") }
                }
            }
            File("build/timeout-diagnostics.txt").appendText(text)
            System.err.println(text)
        }
    }

    private const val MB = 1024 * 1024
    private const val MAX_FRAMES = 14
}

