package fr.swisaif.tayef.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File

/** Contenu d'un fichier de cache : catégories et éléments d'une section, avec l'heure de récupération. */
@Serializable
data class SectionFile<T>(
    val fetchedAtMs: Long,
    val categories: List<Category>,
    val items: List<T>,
)

/**
 * Cache disque du catalogue (métadonnées seulement), un fichier par section et par source.
 * Il ne contient aucun identifiant de connexion ni URL de flux. L'écriture est atomique (fichier temporaire puis
 * renommage) : un cache valide n'est jamais remplacé par un fichier partiel. Appels bloquants : à utiliser hors du
 * thread principal.
 */
class CatalogDiskCache(private val root: File, private val json: Json) {

    fun <T> read(sourceId: String, type: ContentType, itemSerializer: KSerializer<T>): SectionFile<T>? {
        val file = fileFor(sourceId, type)
        if (!file.isFile) return null
        return runCatching {
            file.inputStream().buffered().use { json.decodeFromStream(SectionFile.serializer(itemSerializer), it) }
        }.getOrNull()
    }

    fun <T> write(sourceId: String, type: ContentType, data: SectionFile<T>, itemSerializer: KSerializer<T>) {
        val dir = dirFor(sourceId).apply { mkdirs() }
        val target = fileFor(sourceId, type)
        val temp = File(dir, target.name + ".tmp")
        temp.outputStream().buffered().use { json.encodeToStream(SectionFile.serializer(itemSerializer), data, it) }
        if (!temp.renameTo(target)) {
            target.delete()
            check(temp.renameTo(target)) { "Cache du catalogue : renommage impossible." }
        }
    }

    fun clear(sourceId: String) {
        dirFor(sourceId).deleteRecursively()
    }

    /** Date d'écriture du cache d'une section (dernière actualisation réussie), `null` s'il n'existe pas. */
    fun lastWriteMs(sourceId: String, type: ContentType): Long? =
        fileFor(sourceId, type).takeIf { it.isFile }?.lastModified()?.takeIf { it > 0L }

    fun clearAll() {
        root.deleteRecursively()
    }

    /** Supprime les caches des autres sources (source remplacée). */
    fun purgeExcept(sourceId: String) {
        val keep = dirFor(sourceId).name
        root.listFiles()?.filter { it.name != keep }?.forEach { it.deleteRecursively() }
    }

    private fun dirFor(sourceId: String) = File(root, sourceId.replace(UNSAFE, "_"))

    private fun fileFor(sourceId: String, type: ContentType) = File(dirFor(sourceId), "${type.name.lowercase()}.json")

    private companion object {
        val UNSAFE = "[^A-Za-z0-9_-]".toRegex()
    }
}
