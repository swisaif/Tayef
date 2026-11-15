package fr.swisaif.tayef.data

import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.disk.DiskCache
import fr.swisaif.tayef.domain.storage.StoragePolicy
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cache disque des images (ticket #61) : dossier `cacheDir/image_cache` — celui que Coil utilise par défaut, donc le
 * contenu déjà présent est repris puis réduit à la limite — **borné explicitement** à [StoragePolicy.IMAGE_DISK_CACHE_BYTES]
 * au lieu de la valeur par défaut de Coil (2 % du disque, jusqu'à 250 Mo).
 */
object ImageStorage {

    const val DIRECTORY_NAME = "image_cache"

    fun diskCache(cacheDir: File): DiskCache =
        DiskCache.Builder()
            .directory(cacheDir.resolve(DIRECTORY_NAME))
            .maxSizeBytes(StoragePolicy.IMAGE_DISK_CACHE_BYTES)
            .build()

    /** Vide le cache mémoire des images de [loader] (le cache disque est vidé par [StorageUsage.clearImageCache]). */
    fun clearMemory(loader: ImageLoader) {
        @OptIn(ExperimentalCoilApi::class)
        loader.memoryCache?.clear()
    }
}

/** Place occupée par Tayef, pour l'écran Compte : cache d'images et catalogue (base, journal, mémoire partagée). */
data class StorageSnapshot(val imageCacheBytes: Long, val catalogBytes: Long)

/**
 * Mesure de la place occupée et vidage du cache d'images (ticket #61). Lectures et vidage hors du thread principal.
 * Vider le cache d'images ne touche ni au catalogue ni aux données utilisateur : les images sont retéléchargées au besoin.
 */
@OptIn(ExperimentalCoilApi::class)
class StorageUsage(
    private val imageCache: () -> DiskCache?,
    private val clearMemoryCache: () -> Unit,
    private val catalogBytes: suspend () -> Long,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    suspend fun measure(): StorageSnapshot = withContext(io) {
        StorageSnapshot(imageCacheBytes = imageCache()?.size ?: 0L, catalogBytes = catalogBytes())
    }

    suspend fun clearImageCache() {
        withContext(io) {
            clearMemoryCache()
            imageCache()?.clear()
        }
    }
}





