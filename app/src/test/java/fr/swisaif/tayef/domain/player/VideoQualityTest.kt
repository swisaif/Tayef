package fr.swisaif.tayef.domain.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Qualité vidéo : niveaux dérivés des variantes réellement annoncées, résolution du choix mémorisé, libellés. */
class VideoQualityTest {

    private fun variant(height: Int, bitrate: Int, track: Int, group: Int = 0, supported: Boolean = true, width: Int = height * 16 / 9) =
        VideoVariant(groupIndex = group, trackIndex = track, width = width, height = height, bitrate = bitrate, isSupported = supported)

    private val ladder = listOf(
        variant(480, 1_200_000, 0),
        variant(1080, 5_200_000, 1),
        variant(720, 2_800_000, 2),
    )

    // ---------------------------------------------------------------- levels

    @Test
    fun `levels are sorted from the highest to the lowest height`() {
        assertEquals(listOf(1080, 720, 480), QualityPolicy.levels(ladder).map { it.height })
    }

    @Test
    fun `each level points to its own track and bitrate`() {
        val level = QualityPolicy.levels(ladder).first { it.height == 720 }
        assertEquals(listOf(2), level.trackIndices)
        assertEquals(2_800_000, level.maxBitrate)
        assertEquals(0, level.groupIndex)
    }

    @Test
    fun `variants with the same height are merged into one level and keep every track of the group`() {
        val levels = QualityPolicy.levels(
            listOf(variant(720, 2_000_000, 0), variant(720, 3_000_000, 1), variant(480, 1_000_000, 2)),
        )
        assertEquals(listOf(720, 480), levels.map { it.height })
        assertEquals(listOf(0, 1), levels[0].trackIndices)
        assertEquals(3_000_000, levels[0].maxBitrate)
    }

    @Test
    fun `a level never mixes tracks from two groups`() {
        val levels = QualityPolicy.levels(
            listOf(variant(720, 2_000_000, 0, group = 0), variant(720, 4_000_000, 0, group = 1), variant(720, 3_000_000, 1, group = 1)),
        )
        val level = levels.single()
        assertEquals(1, level.groupIndex)
        assertEquals(listOf(0, 1), level.trackIndices)
        assertEquals(4_000_000, level.maxBitrate)
    }

    @Test
    fun `unsupported variants and variants without a height are ignored`() {
        val levels = QualityPolicy.levels(
            listOf(
                variant(2160, 15_000_000, 0, supported = false),
                variant(0, 800_000, 1),
                variant(-1, 800_000, 2),
                variant(720, 2_800_000, 3),
            ),
        )
        assertEquals(listOf(720), levels.map { it.height })
    }

    @Test
    fun `no variant gives no level`() {
        assertTrue(QualityPolicy.levels(emptyList()).isEmpty())
    }

    // ---------------------------------------------------------------- isChoiceAvailable

    @Test
    fun `the manual choice needs at least two heights`() {
        assertFalse(QualityPolicy.isChoiceAvailable(emptyList()))
        assertFalse(QualityPolicy.isChoiceAvailable(QualityPolicy.levels(listOf(variant(720, 1, 0)))))
        assertFalse(QualityPolicy.isChoiceAvailable(QualityPolicy.levels(listOf(variant(720, 1, 0), variant(720, 2, 1)))))
        assertTrue(QualityPolicy.isChoiceAvailable(QualityPolicy.levels(ladder)))
    }

    // ---------------------------------------------------------------- resolve

    @Test
    fun `automatic resolves to nothing`() {
        assertNull(QualityPolicy.resolve(QualityPolicy.levels(ladder), null))
        assertNull(QualityPolicy.resolve(QualityPolicy.levels(ladder), 0))
        assertNull(QualityPolicy.resolve(QualityPolicy.levels(ladder), -1))
    }

    @Test
    fun `an exact height is honoured`() {
        assertEquals(720, QualityPolicy.resolve(QualityPolicy.levels(ladder), 720)?.height)
        assertEquals(1080, QualityPolicy.resolve(QualityPolicy.levels(ladder), 1080)?.height)
        assertEquals(480, QualityPolicy.resolve(QualityPolicy.levels(ladder), 480)?.height)
    }

    @Test
    fun `a missing height falls back to the highest one below it`() {
        assertEquals(720, QualityPolicy.resolve(QualityPolicy.levels(ladder), 900)?.height)
        assertEquals(1080, QualityPolicy.resolve(QualityPolicy.levels(ladder), 2160)?.height)
        assertEquals(480, QualityPolicy.resolve(QualityPolicy.levels(ladder), 576)?.height)
    }

    @Test
    fun `a height below every level falls back to the lowest one`() {
        assertEquals(480, QualityPolicy.resolve(QualityPolicy.levels(ladder), 240)?.height)
    }

    @Test
    fun `nothing to choose from resolves to nothing`() {
        assertNull(QualityPolicy.resolve(emptyList(), 720))
    }

    // ---------------------------------------------------------------- isApplied

    @Test
    fun `quality is applied only when exactly the wanted tracks are selected`() {
        fun ladderWith(vararg selected: Int) = ladder.map { it.copy(isSelected = it.trackIndex in selected) }
        val level = QualityPolicy.levels(ladder).first { it.height == 720 } // piste 2

        assertTrue(QualityPolicy.isApplied(level, ladderWith(2)))
        assertFalse("adaptatif : tout est sélectionné", QualityPolicy.isApplied(level, ladderWith(0, 1, 2)))
        assertFalse("une autre hauteur", QualityPolicy.isApplied(level, ladderWith(1)))
        assertFalse("rien de sélectionné", QualityPolicy.isApplied(level, ladderWith()))
        assertFalse("la bonne piste plus une autre", QualityPolicy.isApplied(level, ladderWith(1, 2)))
    }

    @Test
    fun `a level with several tracks needs all of them selected`() {
        val variants = listOf(variant(720, 2_000_000, 0), variant(720, 3_000_000, 1), variant(480, 1_000_000, 2))
        val level = QualityPolicy.levels(variants).first { it.height == 720 }

        assertTrue(QualityPolicy.isApplied(level, variants.map { it.copy(isSelected = it.trackIndex <= 1) }))
        assertFalse(QualityPolicy.isApplied(level, variants.map { it.copy(isSelected = it.trackIndex == 0) }))
    }

    @Test
    fun `a selection in another group is never the wanted level`() {
        val variants = listOf(variant(720, 2_000_000, 0, group = 0), variant(720, 4_000_000, 0, group = 1))
        val level = QualityPolicy.levels(variants).single() // groupe 1
        assertFalse(QualityPolicy.isApplied(level, variants.map { it.copy(isSelected = it.groupIndex == 0) }))
        assertTrue(QualityPolicy.isApplied(level, variants.map { it.copy(isSelected = it.groupIndex == 1) }))
    }

    // ---------------------------------------------------------------- labels

    @Test
    fun `resolution label is the height followed by p`() {
        assertEquals("1080p", QualityLabels.resolution(1080))
        assertEquals("480p", QualityLabels.resolution(480))
        assertNull(QualityLabels.resolution(0))
        assertNull(QualityLabels.resolution(-1))
    }

    @Test
    fun `bitrate label uses one decimal with a comma`() {
        assertEquals("5,2", QualityLabels.megabitsPerSecond(5_200_000))
        assertEquals("0,8", QualityLabels.megabitsPerSecond(800_000))
        assertEquals("12,0", QualityLabels.megabitsPerSecond(12_000_000))
        assertNull(QualityLabels.megabitsPerSecond(0))
        assertNull(QualityLabels.megabitsPerSecond(-1))
    }
}
