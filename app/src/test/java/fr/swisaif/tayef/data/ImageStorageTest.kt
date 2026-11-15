package fr.swisaif.tayef.data

import coil.annotation.ExperimentalCoilApi
import fr.swisaif.tayef.domain.storage.StoragePolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Cache disque des images (ticket #61) : borne explicite de 64 Mo dans `cacheDir/image_cache`, place occupée mesurée,
 * vidage sans effet sur le reste. Cache Coil réel sur un dossier temporaire ; aucune image réelle.
 */
@OptIn(ExperimentalCoilApi::class)
class ImageStorageTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun write(cache: coil.disk.DiskCache, key: String, bytes: Int) {
        val editor = checkNotNull(cache.openEditor(key))
        cache.fileSystem.write(editor.data) { write(ByteArray(bytes)) }
        cache.fileSystem.write(editor.metadata) { writeUtf8("m") }
        editor.commit()
    }

    @Test
    fun `the disk cache is bounded explicitly to 64 MiB in the image_cache folder`() {
        val cache = ImageStorage.diskCache(tmp.root)

        assertEquals(64L * 1024 * 1024, cache.maxSize)
        assertEquals(StoragePolicy.IMAGE_DISK_CACHE_BYTES, cache.maxSize)
        assertEquals(tmp.root.resolve("image_cache").path, cache.directory.toFile().path)
    }

    @Test
    fun `the occupied size is measured and clearing the image cache empties it`() = runBlocking<Unit> {
        val cache = ImageStorage.diskCache(tmp.root)
        write(cache, "a", 1_000)
        write(cache, "b", 2_000)
        var memoryCleared = 0
        val usage = StorageUsage(imageCache = { cache }, clearMemoryCache = { memoryCleared++ }, catalogBytes = { 12_345L })

        val before = usage.measure()
        assertTrue("les deux images comptent (${before.imageCacheBytes})", before.imageCacheBytes >= 3_000L)
        assertEquals(12_345L, before.catalogBytes)

        usage.clearImageCache()

        assertEquals(0L, usage.measure().imageCacheBytes)
        assertEquals("le cache mémoire est vidé aussi", 1, memoryCleared)
        assertEquals("le catalogue n'est pas touché", 12_345L, usage.measure().catalogBytes)
    }

    @Test
    fun `without a disk cache the usage is zero and clearing does not fail`() = runBlocking<Unit> {
        val usage = StorageUsage(imageCache = { null }, clearMemoryCache = {}, catalogBytes = { 0L })

        assertEquals(StorageSnapshot(imageCacheBytes = 0L, catalogBytes = 0L), usage.measure())
        usage.clearImageCache()
    }
}

