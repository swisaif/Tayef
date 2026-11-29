package fr.swisaif.tayef.server.images

import fr.swisaif.tayef.server.auth.TestClock
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

/** Ticket #168 : cache disque borné — clé, écriture atomique, éviction des plus anciens, taille retrouvée au démarrage. */
class ImageCacheTest {

    private val dir: Path = Files.createTempDirectory("tayef-cache-test")
    private val clock = TestClock()

    @After
    fun clean() {
        dir.toFile().deleteRecursively()
    }

    private fun bytes(n: Int, fill: Int = 1) = ByteArray(n) { fill.toByte() }

    private fun key(n: Int) = ImageCache.keyOf("http://example.invalid/$n.png", 160)

    @Test
    fun `an entry is kept and read back, and the key depends on the address and the width`() {
        val cache = ImageCache(dir, 1_000_000, clock)
        assertNull(cache.get(key(1)))
        cache.put(key(1), bytes(500, 7))
        assertArrayEquals(bytes(500, 7), cache.get(key(1)))
        assertEquals(500, cache.sizeBytes)
        assertTrue(key(1) != key(2))
        assertTrue(ImageCache.keyOf("http://example.invalid/1.png", 160) != ImageCache.keyOf("http://example.invalid/1.png", 320))
        assertEquals(64, key(1).length)
        // Remplacer une entrée ne double pas la taille.
        cache.put(key(1), bytes(300, 8))
        assertEquals(300, cache.sizeBytes)
        // Le nom du fichier ne dit rien de l'adresse.
        val names = Files.walk(dir).use { s -> s.filter { Files.isRegularFile(it) }.map { it.fileName.toString() }.toList() }
        assertTrue(names.toString(), names.none { it.contains("example") || it.contains("invalid") })
        assertTrue("aucun fichier temporaire oublié : $names", names.none { it.endsWith(".part") })
    }

    @Test
    fun `past the maximum the oldest are removed, and a read renews an entry`() {
        val cache = ImageCache(dir, 20_000, clock)
        cache.put(key(1), bytes(8_000)); clock.now += 1000
        cache.put(key(2), bytes(8_000)); clock.now += 1000
        assertNotNull("lue : devient la plus récente", cache.get(key(1))); clock.now += 1000
        cache.put(key(3), bytes(8_000))
        assertTrue("taille bornée : ${cache.sizeBytes}", cache.sizeBytes <= 20_000)
        assertNull("la plus ancienne (2) est supprimée", cache.get(key(2)))
        assertNotNull(cache.get(key(1)))
        assertNotNull(cache.get(key(3)))
        // Beaucoup d'entrées : la taille ne dépasse jamais le maximum.
        repeat(50) { clock.now += 10; cache.put(key(100 + it), bytes(3_000)) }
        assertTrue("taille bornée : ${cache.sizeBytes}", cache.sizeBytes <= 20_000)
        assertNotNull("la dernière est gardée", cache.get(key(149)))
    }

    @Test
    fun `a cache folder that is not a folder stops the startup, and a good one leaves no probe file behind`() {
        val file = Files.createTempFile(dir, "pas-un-dossier", ".txt")
        org.junit.Assert.assertThrows(java.io.IOException::class.java) { ImageCache(file, 10_000, clock) }
        ImageCache(dir.resolve("neuf"), 10_000, clock)
        val left = Files.walk(dir).use { s -> s.filter { it.fileName.toString().startsWith("probe-") }.toList() }
        assertTrue("fichier d'essai oublié : $left", left.isEmpty())
    }

    @Test
    fun `an entry bigger than the whole cache is not kept, and the size is found again at startup`() {
        val cache = ImageCache(dir, 10_000, clock)
        cache.put(key(1), bytes(50_000))
        assertNull(cache.get(key(1)))
        assertEquals(0, cache.sizeBytes)
        cache.put(key(2), bytes(4_000))
        cache.put(key(3), bytes(3_000))
        val reopened = ImageCache(dir, 10_000, clock)
        assertEquals("taille retrouvée par un parcours", 7_000, reopened.sizeBytes)
        assertNotNull(reopened.get(key(2)))
    }
}
