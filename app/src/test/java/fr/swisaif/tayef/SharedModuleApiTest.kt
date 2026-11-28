package fr.swisaif.tayef

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Ticket #152 : le module `shared` compile avec le JDK, mais son code tourne aussi sur la box (Android 7, API 24), et Lint
 * d'Android ne vérifie pas les niveaux d'API d'un module JVM. Ce test refuse dans `shared` les fonctions du JDK absentes
 * d'Android 7 les plus tentantes. Liste non exhaustive : la règle complète est dans `.github/instructions/shared.instructions.md`.
 */
class SharedModuleApiTest {

    /** Paquets et classes du JDK absents d'Android 7 (API 24), avec le niveau d'API où ils apparaissent. */
    private val forbidden = listOf(
        Regex("""\bjava\.time\b""") to "java.time (API 26)",
        Regex("""\bjava\.nio\.file\b""") to "java.nio.file (API 26)",
        Regex("""\bjava\.util\.Base64\b""") to "java.util.Base64 (API 26)",
        Regex("""\bjava\.util\.concurrent\.Flow\b""") to "java.util.concurrent.Flow (API 30)",
        Regex("""\bjava\.lang\.invoke\.VarHandle\b""") to "VarHandle (API 33)",
        Regex("""\bjava\.util\.HexFormat\b""") to "java.util.HexFormat (API 34)",
        Regex("""\bjava\.net\.http\b""") to "java.net.http (absent d'Android)",
        Regex("""\bProcessHandle\b""") to "ProcessHandle (absent d'Android)",
    )

    private val sharedSources: File
        get() {
            val module = listOf(File("").absoluteFile, File("app").absoluteFile).first { File(it, "src/main").isDirectory }
            return File(module.parentFile, "shared/src/main/kotlin")
        }

    @Test
    fun `shared code only uses JDK functions that exist on Android 7`() {
        val files = sharedSources.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("sources de shared introuvables : $sharedSources", files.size > 50)
        val offending = files.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                val code = line.substringBefore("//").trim()
                if (code.startsWith("*") || code.startsWith("/*")) return@mapIndexedNotNull null
                forbidden.firstOrNull { (pattern, _) -> pattern.containsMatchIn(code) }
                    ?.let { (_, name) -> "${file.relativeTo(sharedSources)}:${index + 1} → $name" }
            }
        }
        assertTrue("fonctions absentes d'Android 7 dans shared : $offending", offending.isEmpty())
    }
}
