package fr.swisaif.tayef

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier

/**
 * Ticket #152 : `compose-stability.conf` déclare stables, pour le compilateur Compose de app, des classes du module shared.
 * Le compilateur ignore sans rien dire un nom inconnu ; une classe déclarée stable à tort (champ modifiable) pourrait ne
 * plus être redessinée. Chaque nom doit donc exister et désigner une classe sans champ d'instance modifiable.
 */
class SharedComposeStabilityTest {

    private val config: File
        get() {
            val module = listOf(File("").absoluteFile, File("app").absoluteFile).first { File(it, "src/main").isDirectory }
            return File(module, "compose-stability.conf")
        }

    /** Nom Kotlin (classes imbriquées séparées par des points) → classe JVM (séparées par `$`). */
    private fun load(name: String): Class<*>? {
        val parts = name.split('.')
        for (split in parts.indices.reversed()) {
            val candidate = parts.take(split + 1).joinToString(".") + parts.drop(split + 1).joinToString("") { "$$it" }
            runCatching { return Class.forName(candidate, false, javaClass.classLoader) }
        }
        return null
    }

    @Test
    fun `every class declared stable exists in shared and has no mutable instance field`() {
        val names = config.readLines().map { it.substringBefore("//").trim() }.filter { it.isNotEmpty() }
        assertTrue("liste vide ou introuvable : $config", names.size > 100)
        val missing = names.filter { load(it) == null }
        assertTrue("classes inconnues dans compose-stability.conf : $missing", missing.isEmpty())
        val mutable = names.mapNotNull { name ->
            val type = load(name)!!
            type.declaredFields
                .filter { !Modifier.isStatic(it.modifiers) && !Modifier.isFinal(it.modifiers) }
                .takeIf { it.isNotEmpty() }
                ?.let { fields -> "$name : ${fields.map { it.name }}" }
        }
        assertTrue("classes déclarées stables avec un champ modifiable : $mutable", mutable.isEmpty())
        val outside = names.filter { !it.startsWith("fr.swisaif.tayef.domain.") && !it.startsWith("fr.swisaif.tayef.data.") }
        assertTrue("seulement des classes de shared : $outside", outside.isEmpty())
    }
}
