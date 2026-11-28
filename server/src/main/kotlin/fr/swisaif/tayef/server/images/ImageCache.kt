package fr.swisaif.tayef.server.images

import fr.swisaif.tayef.domain.Clock
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * Cache **disque borné** des images réduites (ticket #168). La clé est l'empreinte SHA-256 de l'**adresse de l'image et de la
 * largeur** (jamais la référence : deux sources peuvent donner le même identifiant d'élément à des images différentes) ; le nom
 * du fichier n'en dit rien.
 *
 * - écriture dans un fichier temporaire puis **déplacement atomique** : un lecteur ne voit jamais un fichier à moitié écrit ;
 * - taille totale tenue à jour (recalculée par un parcours au démarrage) ; au-delà de [maxBytes], les fichiers **les plus
 *   anciennement utilisés** sont supprimés (la date de modification est renouvelée à chaque lecture) jusqu'à 90 % du maximum ;
 * - un fichier plus gros que le maximum n'est pas gardé.
 */
class ImageCache(private val dir: Path, private val maxBytes: Long, private val clock: Clock) {

    private val total = AtomicLong(0)
    private val lock = Any()

    init {
        // Un chemin qui n'est pas un dossier fait échouer le démarrage ; un dossier non inscriptible (volume monté en root) ne
        // doit pas passer inaperçu : sinon chaque image est retéléchargée et réduite à chaque page, sans aucun signe.
        Files.createDirectories(dir)
        total.set(files().sumOf { size(it) })
        if (!writable()) LoggerFactory.getLogger(ImageCache::class.java).warn("Cache des images : dossier non inscriptible, aucune image ne sera gardée")
    }

    private fun writable(): Boolean = try {
        Files.deleteIfExists(Files.createTempFile(dir, "probe-", ".part"))
        true
    } catch (e: IOException) {
        false
    }

    /** Octets gardés (pour les tests et la surveillance). */
    val sizeBytes: Long get() = total.get()

    fun get(key: String): ByteArray? {
        val file = path(key)
        return try {
            val bytes = Files.readAllBytes(file)
            Files.setLastModifiedTime(file, FileTime.fromMillis(clock.nowMs()))
            bytes
        } catch (e: IOException) {
            null
        }
    }

    fun put(key: String, bytes: ByteArray) {
        if (bytes.size > maxBytes) return
        val file = path(key)
        try {
            Files.createDirectories(file.parent)
            val temporary = Files.createTempFile(file.parent, "tmp-", ".part")
            try {
                Files.write(temporary, bytes)
                Files.setLastModifiedTime(temporary, FileTime.fromMillis(clock.nowMs()))
                val replaced = if (Files.exists(file)) size(file) else 0L
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                total.addAndGet(bytes.size - replaced)
            } finally {
                Files.deleteIfExists(temporary)
            }
        } catch (e: IOException) {
            return // le cache est une aide : une écriture impossible n'empêche pas de répondre
        }
        evictIfNeeded()
    }

    private fun evictIfNeeded() {
        if (total.get() <= maxBytes) return
        synchronized(lock) {
            if (total.get() <= maxBytes) return
            val target = maxBytes * 9 / 10
            for (file in files().sortedBy { lastModified(it) }) {
                if (total.get() <= target) break
                val length = size(file)
                if (try { Files.deleteIfExists(file) } catch (e: IOException) { false }) total.addAndGet(-length)
            }
        }
    }

    private fun files(): List<Path> = try {
        Files.walk(dir).use { stream -> stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".jpg") }.toList() }
    } catch (e: IOException) {
        emptyList()
    }

    private fun size(file: Path): Long = try { Files.size(file) } catch (e: IOException) { 0L }

    private fun lastModified(file: Path): Long = try { Files.getLastModifiedTime(file).toMillis() } catch (e: IOException) { 0L }

    private fun path(key: String): Path = dir.resolve(key.substring(0, 2)).resolve("$key.jpg")

    companion object {
        /** Clé du cache d'une image à une largeur : empreinte de l'adresse et de la largeur (hexadécimal). */
        fun keyOf(url: String, width: Int): String =
            MessageDigest.getInstance("SHA-256").digest("$width|$url".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
