package fr.swisaif.tayef.data

import fr.swisaif.tayef.domain.catalog.ArchiveProgramme
import fr.swisaif.tayef.testutil.DataStoreFixture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Ticket #87 : reprise des programmes revus, par source et chaîne, bornée, sans adresse ni identifiant. */
class ReplayResumeStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var fixture: DataStoreFixture
    private lateinit var resume: ReplayResumeStore

    private val minute = 60_000L
    private val day = 24 * 60 * minute
    private val now = 1_794_826_800_000L

    private fun programme(serverStart: String, startMs: Long = now - 3 * 60 * minute, minutes: Long = 60) =
        ArchiveProgramme("Programme", "", startMs, startMs + minutes * minute, serverStart, true)

    @Before
    fun setUp() {
        fixture = DataStoreFixture(folder.newFolder())
        resume = ReplayResumeStore(fixture.store, Json)
    }

    @After
    fun tearDown() = runBlocking { fixture.close() }

    @Test
    fun `a position is kept per source, channel and server start, and survives a restart`() = runBlocking<Unit> {
        resume.save("a", "42", programme("2026-11-16 08:00:00"), 23 * minute, now)
        resume.save("a", "42", programme("2026-11-16 09:00:00"), 5 * minute, now)
        resume.save("a", "43", programme("2026-11-16 08:00:00"), 7 * minute, now)
        resume.save("b", "42", programme("2026-11-16 08:00:00"), 9 * minute, now)

        assertEquals(mapOf("2026-11-16 08:00:00" to 23 * minute, "2026-11-16 09:00:00" to 5 * minute), resume.observe("a", "42").first())
        assertEquals(mapOf("2026-11-16 08:00:00" to 7 * minute), resume.observe("a", "43").first())
        assertEquals(mapOf("2026-11-16 08:00:00" to 9 * minute), resume.observe("b", "42").first())

        fixture.reopen()
        resume = ReplayResumeStore(fixture.store, Json)
        assertEquals(23 * minute, resume.observe("a", "42").first()["2026-11-16 08:00:00"])
        val raw = fixture.file.readText(Charsets.ISO_8859_1)
        listOf("http", "fixture_user", "fixture_password_not_real", "timeshift").forEach { assertEquals(it, false, raw.contains(it)) }
    }

    @Test
    fun `just started is ignored, watched to the end is forgotten, a new position replaces the old one`() = runBlocking<Unit> {
        val p = programme("2026-11-16 08:00:00")
        resume.save("a", "42", p, 20_000, now)
        assertEquals(emptyMap<String, Long>(), resume.observe("a", "42").first())

        resume.save("a", "42", p, 10 * minute, now)
        resume.save("a", "42", p, 31 * minute, now + 1)
        assertEquals(mapOf("2026-11-16 08:00:00" to 31 * minute), resume.observe("a", "42").first())

        resume.save("a", "42", p, 59 * minute, now + 2)
        assertEquals("vu jusqu'au bout : oublié", emptyMap<String, Long>(), resume.observe("a", "42").first())
        resume.save("a", "42", programme("sans heure lisible").copy(serverStart = null), 10 * minute, now)
        assertEquals(emptyMap<String, Long>(), resume.observe("a", "42").first())
    }

    @Test
    fun `programmes out of any archive are dropped, the number kept is bounded, deleting the source clears all`() = runBlocking<Unit> {
        resume.save("a", "42", programme("2026-11-07 08:00:00", startMs = now - 9 * day), 10 * minute, now - 9 * day)
        resume.save("a", "42", programme("2026-11-16 08:00:00"), 10 * minute, now)
        assertEquals(setOf("2026-11-16 08:00:00"), resume.observe("a", "42").first().keys)

        repeat(ReplayResumeStore.MAX_ENTRIES + 5) { i -> resume.save("a", "7$i", programme("2026-11-16 08:00:00"), 10 * minute, now + i) }
        val kept = (0 until ReplayResumeStore.MAX_ENTRIES + 5).count { i -> resume.observe("a", "7$i").first().isNotEmpty() }
        assertEquals(ReplayResumeStore.MAX_ENTRIES, kept)
        assertEquals("les plus récents sont gardés", true, resume.observe("a", "7${ReplayResumeStore.MAX_ENTRIES + 4}").first().isNotEmpty())

        resume.clearAll()
        assertEquals(emptyMap<String, Long>(), resume.observe("a", "70").first())
    }
}
