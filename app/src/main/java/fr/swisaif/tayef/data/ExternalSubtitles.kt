package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.player.SubtitleFile
import fr.swisaif.tayef.domain.player.SubtitleFormat
import fr.swisaif.tayef.domain.progress.ProgressTarget
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Sous-titres ajoutés à un contenu : le fichier enregistré par Tayef et son format. */
data class ExternalSubtitle(val file: File, val format: SubtitleFormat)

/**
 * Sous-titres externes choisis par l'utilisateur (ticket #94), **copiés** dans le dossier privé de Tayef ([dir]) : un par
 * film ou épisode, retrouvé à chaque lecture même si la clé USB ou le fichier d'origine n'est plus là. Le nom du fichier
 * enregistré est une empreinte du contenu (source, type, identifiant), jamais un titre. Tout est effacé avec la source.
 * Appels à faire hors du fil principal (fichiers).
 */
class ExternalSubtitles(private val dir: File) {

    /** Fichier ajouté à [target], ou `null`. */
    fun find(target: ProgressTarget): ExternalSubtitle? {
        val base = keyOf(target)
        return SubtitleFormat.entries.firstNotNullOfOrNull { format ->
            File(dir, "$base.${format.extension}").takeIf { it.isFile }?.let { ExternalSubtitle(it, format) }
        }
    }

    /**
     * Lit [input] (au plus [SubtitleFile.MAX_BYTES]), reconnaît le format (d'après [name] ou le contenu), l'enregistre en
     * UTF-8 pour [target] à la place de l'éventuel fichier précédent. `null` si le fichier est trop gros ou n'est ni SRT ni VTT.
     */
    fun import(target: ProgressTarget, name: String?, input: InputStream): ExternalSubtitle? {
        val bytes = input.readUpTo(SubtitleFile.MAX_BYTES + 1)
        if (bytes.isEmpty() || bytes.size > SubtitleFile.MAX_BYTES) return null
        val text = SubtitleFile.decode(bytes)
        val format = SubtitleFile.formatOf(name, text) ?: return null
        dir.mkdirs()
        remove(target)
        val file = File(dir, "${keyOf(target)}.${format.extension}")
        val temp = File(dir, "${file.name}.tmp")
        temp.writeText(text, Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            temp.delete()
            return null
        }
        return ExternalSubtitle(file, format)
    }

    fun remove(target: ProgressTarget) {
        val base = keyOf(target)
        SubtitleFormat.entries.forEach { File(dir, "$base.${it.extension}").delete() }
    }

    /** Efface tous les sous-titres ajoutés (suppression de la source). */
    fun clear() {
        dir.deleteRecursively()
    }

    private fun InputStream.readUpTo(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        /** Empreinte du contenu (source, type, identifiant) : nom de fichier sans titre ni identifiant lisible. */
        fun keyOf(target: ProgressTarget): String {
            val digest = MessageDigest.getInstance("SHA-256").digest("${target.sourceId}|${target.type.name}|${target.contentId}".toByteArray())
            return digest.joinToString("") { "%02x".format(it) }.take(32)
        }
    }
}
