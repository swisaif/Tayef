package fr.swisaif.tayef.domain.progress

import fr.swisaif.tayef.testutil.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Choix proposé avant la lecture (D14) : jamais commencé ou regardé ⇒ début direct ; commencé ⇒ « Reprendre à … ».
 */
class ResumePolicyTest {

    private val policy = WatchedPolicy()

    private fun record(positionMs: Long, durationMs: Long = 7_200_000, completed: Boolean = false) =
        Fixtures.progressRecord(positionMs = positionMs, durationMs = durationMs, completed = completed)

    // ---------------------------------------------------------------- choose

    @Test
    fun `never started content starts from the beginning`() {
        assertEquals(StartChoice.FromBeginning, ResumePolicy.choose(null, policy))
    }

    @Test
    fun `position below the 30 second minimum starts from the beginning`() {
        assertEquals(StartChoice.FromBeginning, ResumePolicy.choose(record(0), policy))
        assertEquals(StartChoice.FromBeginning, ResumePolicy.choose(record(29_999), policy))
    }

    @Test
    fun `started content offers to resume at the saved position`() {
        assertEquals(StartChoice.OfferResume(30_000), ResumePolicy.choose(record(30_000), policy))
        assertEquals(StartChoice.OfferResume(3_600_000), ResumePolicy.choose(record(3_600_000), policy))
    }

    @Test
    fun `last position still below the threshold offers to resume`() {
        // 92 % de 7 200 000 = 6 624 000.
        assertEquals(StartChoice.OfferResume(6_623_999), ResumePolicy.choose(record(6_623_999), policy))
    }

    @Test
    fun `watched content starts from the beginning without a prompt`() {
        assertEquals(StartChoice.FromBeginning, ResumePolicy.choose(record(6_624_000), policy))
        assertEquals(StartChoice.FromBeginning, ResumePolicy.choose(record(7_200_000), policy))
    }

    @Test
    fun `completed content starts from the beginning even with a mid position`() {
        assertEquals(StartChoice.FromBeginning, ResumePolicy.choose(record(3_600_000, completed = true), policy))
    }

    @Test
    fun `unknown duration with a long position still offers to resume`() {
        assertEquals(StartChoice.OfferResume(600_000), ResumePolicy.choose(record(600_000, durationMs = 0), policy))
    }

    @Test
    fun `choice depends on the configured threshold`() {
        val position = 6_000_000L // 83 % de 7 200 000
        assertEquals(StartChoice.OfferResume(position), ResumePolicy.choose(record(position), WatchedPolicy(92)))
        assertEquals(StartChoice.FromBeginning, ResumePolicy.choose(record(position), WatchedPolicy(80)))
    }

    // ---------------------------------------------------------------- autoNextStartMs

    @Test
    fun `auto next episode resumes a started episode`() {
        assertEquals(1_200_000L, ResumePolicy.autoNextStartMs(record(1_200_000), policy))
        assertEquals(30_000L, ResumePolicy.autoNextStartMs(record(30_000), policy))
    }

    @Test
    fun `auto next episode starts at zero when never started`() {
        assertEquals(0L, ResumePolicy.autoNextStartMs(null, policy))
        assertEquals(0L, ResumePolicy.autoNextStartMs(record(29_999), policy))
        assertEquals(0L, ResumePolicy.autoNextStartMs(record(0), policy))
    }

    @Test
    fun `auto next episode starts at zero when already watched`() {
        assertEquals(0L, ResumePolicy.autoNextStartMs(record(6_624_000), policy))
        assertEquals(0L, ResumePolicy.autoNextStartMs(record(1_000_000, completed = true), policy))
    }
}
