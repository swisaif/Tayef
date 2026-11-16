package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Ticket #87 : rattrapage seulement si le serveur l'annonce, avec une durée lisible ; jamais simulé. */
class CatchUpTest {

    @Test
    fun `an announced archive gives its days`() {
        assertEquals(7, CatchUp.archiveDays("1", "7"))
        assertEquals(3, CatchUp.archiveDays(" 1 ", " 3 "))
        assertEquals(2, CatchUp.archiveDays("true", "2"))
    }

    @Test
    fun `no announcement or no readable duration means no catch up`() {
        assertNull(CatchUp.archiveDays("0", "7"))
        assertNull(CatchUp.archiveDays(null, "7"))
        assertNull(CatchUp.archiveDays("", "7"))
        assertNull(CatchUp.archiveDays("1", null))
        assertNull(CatchUp.archiveDays("1", "0"))
        assertNull(CatchUp.archiveDays("1", "-2"))
        assertNull(CatchUp.archiveDays("1", "abc"))
    }

    // --------------------------------------------------------------- Étape 2 : programmes et adresse

    private val hour = 3_600_000L
    private val day = 24 * hour

    /** 16/11/2026 12:00 à Paris (11:00 UTC). */
    private val now = 1_794_826_800_000L
    private val paris = java.util.TimeZone.getTimeZone("Europe/Paris")

    private fun programme(startMs: Long, minutes: Long = 60, serverStart: String? = "2026-11-16 08:00:00", archive: Boolean? = null, title: String = "Programme") =
        ArchiveProgramme(title, "", startMs, startMs + minutes * 60_000, serverStart, archive)

    @Test
    fun `only ended programmes inside the announced days, not flagged without archive and with a readable server start`() {
        val ended = programme(now - 3 * hour)
        val running = programme(now - 30 * 60_000)
        val future = programme(now + hour)
        val tooOld = programme(now - 3 * day - hour)
        val unarchived = programme(now - 5 * hour, archive = false)
        val noStart = programme(now - 6 * hour, serverStart = null)
        val flagged = programme(now - 7 * hour, archive = true)
        val offered = CatchUp.offered(listOf(ended, running, future, tooOld, unarchived, noStart, flagged, ended.copy(title = "doublon")), now, archiveDays = 3)
        assertEquals("du plus récent au plus ancien, sans doublon", listOf(ended, flagged), offered)
    }

    @Test
    fun `programmes are grouped by local day, latest day first, broadcast order inside a day`() {
        val todayMorning = programme(now - 4 * hour) // 16/11 08:00
        val todayNoon = programme(now - 2 * hour) // 16/11 10:00
        val yesterday = programme(now - day) // 15/11 12:00
        val days = CatchUp.byDay(listOf(todayNoon, yesterday, todayMorning), paris)
        assertEquals(listOf(CatchUp.dayNumber(now, paris), CatchUp.dayNumber(now - day, paris)), days.map { it.first })
        assertEquals(listOf(todayMorning, todayNoon), days.first().second)
    }

    @Test
    fun `the archive address uses the server start text and the rounded duration`() {
        assertEquals("2026-11-16:20-00", CatchUp.startToken("2026-11-16 20:00:00"))
        assertEquals("2026-11-16:07-05", CatchUp.startToken(" 2026-11-16T07:05 "))
        assertNull(CatchUp.startToken("16/11/2026 20:00"))
        assertNull(CatchUp.startToken(null))
        assertEquals(90L, CatchUp.durationMinutes(programme(now - 3 * hour, minutes = 90)))
        assertEquals("arrondi au-dessus", 2L, CatchUp.durationMinutes(ArchiveProgramme("", "", 0, 61_000, null, null)))

        val (path, query) = CatchUp.urls(
            "https://example.invalid", "fixture_user", "fixture_password_not_real", "42",
            programme(now - 3 * hour, minutes = 45, serverStart = "2026-11-16 08:00:00"),
        )!!
        assertEquals("https://example.invalid/timeshift/fixture_user/fixture_password_not_real/45/2026-11-16:08-00/42.ts", path)
        assertEquals(
            "https://example.invalid/streaming/timeshift.php?username=fixture_user&password=fixture_password_not_real&stream=42&start=2026-11-16:08-00&duration=45",
            query,
        )
        assertNull(CatchUp.urls("https://example.invalid", "u", "p", "42", programme(now, serverStart = "illisible")))
    }
}
