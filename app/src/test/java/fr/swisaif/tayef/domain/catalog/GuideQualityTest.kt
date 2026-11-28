package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Ticket #88 : mesure de la qualité du guide sur un échantillon, sans rien inventer. */
class GuideQualityTest {

    private val hour = 3_600_000L
    private val now = 1_794_826_800_000L // 16/11/2026 11:00 UTC

    private fun programme(startMs: Long, hours: Long = 1, serverStart: String? = null) =
        ArchiveProgramme("P", "", startMs, startMs + hours * hour, serverStart, null)

    @Test
    fun `the sample is spread over the whole list, without duplicates`() {
        assertEquals(listOf(25, 75, 125, 175), GuideQuality.sampleOffsets(200, 4))
        assertEquals(listOf(0, 1, 2), GuideQuality.sampleOffsets(3, 20))
        assertEquals(20, GuideQuality.sampleOffsets(4_532, 20).distinct().size)
        assertEquals(4_418, GuideQuality.sampleOffsets(4_532, 20).last())
        assertEquals(emptyList<Int>(), GuideQuality.sampleOffsets(0, 20))
    }

    @Test
    fun `the server clock is compared with the universal start of the same programme`() {
        // 20:00 écrit par le serveur pour un début à 19:00 UTC : le serveur écrit en UTC+1.
        val start = 1_794_855_600_000L // 16/11/2026 19:00 UTC
        assertEquals(60, GuideQuality.serverOffsetMinutes("2026-11-16 20:00:00", start))
        assertEquals(0, GuideQuality.serverOffsetMinutes("2026-11-16 19:00", start))
        assertEquals(-300, GuideQuality.serverOffsetMinutes("2026-11-16 14:00:00", start))
        assertNull(GuideQuality.serverOffsetMinutes("16/11/2026 20:00", start))
        assertNull("écart impossible", GuideQuality.serverOffsetMinutes("2026-11-18 20:00:00", start))
    }

    @Test
    fun `coverage, current programme, depth, volume and server clock are measured on the sample`() {
        val samples = listOf(
            GuideSample("Chaîne A", listOf(programme(now - 48 * hour, serverStart = "2026-11-14 12:00:00"), programme(now - hour / 2, serverStart = "2026-11-16 11:30:00"), programme(now + 10 * hour)), 40_000, 300),
            GuideSample("Chaîne B", listOf(programme(now + 2 * hour, serverStart = "2026-11-16 14:00:00")), 2_000, 100),
            GuideSample("Chaîne C", emptyList(), 50, 80),
            GuideSample("Chaîne D", emptyList(), 0, 5_000, failed = true),
        )
        val report = GuideQuality.summarize(samples, now)

        assertEquals(4, report.sampled)
        assertEquals(1, report.failed)
        assertEquals(2, report.withGuide)
        assertEquals(1, report.withCurrent)
        assertEquals("Chaîne A", report.example!!.first)
        assertEquals(now - hour / 2, report.example!!.second.startMs)
        assertEquals("médiane basse de [0, 48]", 0, report.pastHours)
        assertEquals("médiane basse de [3, 11]", 3, report.futureHours)
        assertEquals(1, report.programmes)
        assertEquals("réponses lues seulement", 2_000L, report.bytes)
        assertEquals(100L, report.elapsedMs)
        assertEquals("UTC+1, écrit pour chaque programme lisible", 60, report.serverOffsetMinutes)
    }

    @Test
    fun `nothing received, nothing invented`() {
        val report = GuideQuality.summarize(listOf(GuideSample("Chaîne", emptyList(), 30, 50)), now)
        assertEquals(0, report.withGuide)
        assertNull(report.pastHours)
        assertNull(report.futureHours)
        assertNull(report.programmes)
        assertNull(report.serverOffsetMinutes)
        assertNull(report.example)
        assertEquals(GuideQuality.summarize(emptyList(), now).sampled, 0)
    }
}
