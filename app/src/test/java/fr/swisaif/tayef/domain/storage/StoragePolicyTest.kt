package fr.swisaif.tayef.domain.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bornes de stockage (ticket #61) : constantes documentées et décision de compactage, aux bornes exactes. */
class StoragePolicyTest {

    private val mib = 1024L * 1024L

    private fun compact(
        free: Long,
        total: Long,
        disk: Long = Long.MAX_VALUE,
        sync: Boolean = false,
        playback: Boolean = false,
    ) = StoragePolicy.shouldCompact(free, total, disk, sync, playback)

    @Test
    fun `the image cache is bounded to 64 MiB, far below the 250 MiB default of Coil`() {
        assertEquals(64L * mib, StoragePolicy.IMAGE_DISK_CACHE_BYTES)
    }

    @Test
    fun `the WAL journal is bounded and never looser than the 512 KiB default of Android`() {
        assertEquals(512L * 1024L, StoragePolicy.JOURNAL_SIZE_LIMIT_BYTES)
    }

    @Test
    fun `no compaction below the free bytes threshold, one at exactly the threshold`() {
        val total = 40 * mib // 16 Mo = 40 % : seul le seuil en octets est en jeu
        assertFalse(compact(free = StoragePolicy.COMPACT_MIN_FREE_BYTES - 1, total = total))
        assertTrue(compact(free = StoragePolicy.COMPACT_MIN_FREE_BYTES, total = total))
        assertTrue(compact(free = StoragePolicy.COMPACT_MIN_FREE_BYTES + 1, total = total))
    }

    @Test
    fun `no compaction below the free percentage, one at exactly the percentage`() {
        val total = 400 * mib // 25 % = 100 Mo : seul le seuil en pourcentage est en jeu
        val limit = total * StoragePolicy.COMPACT_MIN_FREE_PERCENT / 100
        assertFalse(compact(free = limit - 1, total = total))
        assertTrue(compact(free = limit, total = total))
    }

    @Test
    fun `both thresholds must be reached`() {
        // Beaucoup de pages libres mais une part faible d'une très grosse base : pas de compactage.
        assertFalse(compact(free = 20 * mib, total = 1_000 * mib))
        // Une grosse part libre mais trop peu d'octets : pas de compactage.
        assertFalse(compact(free = 4 * mib, total = 8 * mib))
    }

    @Test
    fun `a compaction needs twice the database size free on the disk`() {
        val total = 40 * mib
        val free = 20 * mib
        assertFalse(compact(free, total, disk = 2 * total - 1))
        assertTrue(compact(free, total, disk = 2 * total))
    }

    @Test
    fun `never during a synchronisation nor during a playback`() {
        val free = 20 * mib
        val total = 40 * mib
        assertTrue(compact(free, total))
        assertFalse(compact(free, total, sync = true))
        assertFalse(compact(free, total, playback = true))
        assertFalse(compact(free, total, sync = true, playback = true))
    }

    @Test
    fun `inconsistent or empty measures never trigger a compaction`() {
        assertFalse(compact(free = 0, total = 40 * mib))
        assertFalse(compact(free = -1, total = 40 * mib))
        assertFalse(compact(free = 20 * mib, total = 0))
        assertFalse(compact(free = 50 * mib, total = 40 * mib))
    }
}

