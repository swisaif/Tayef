package fr.swisaif.tayef.domain.player

import fr.swisaif.tayef.domain.player.ReplaySeek.Jump
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Ticket #87 : avance et retour dans un programme revu, dans le flux ou par une adresse à la minute voulue. */
class ReplaySeekTest {

    private val minute = ReplaySeek.MINUTE_MS
    private val second = 1_000L
    private val hourProgramme = 60 * minute

    @Test
    fun `a seekable stream moves to the second inside the current address`() {
        assertEquals(Jump.InStream(15 * second, 135 * second), ReplaySeek.jump(125 * second, 10 * second, 2, hourProgramme, seekable = true))
        assertEquals(Jump.InStream(155 * second, 155 * second), ReplaySeek.jump(125 * second, 30 * second, 0, hourProgramme, seekable = true))
        assertEquals(Jump.InStream(5 * second, 125 * second), ReplaySeek.jump(135 * second, -10 * second, 2, hourProgramme, seekable = true))
    }

    @Test
    fun `before the start of the current address, even a seekable stream needs a new address`() {
        assertEquals(Jump.Reload(1), ReplaySeek.jump(125 * second, -10 * second, 2, hourProgramme, seekable = true))
    }

    @Test
    fun `a stream that cannot move gets a new address at the whole minute, always in the pressed direction`() {
        assertEquals("retour : minute inférieure", Jump.Reload(1), ReplaySeek.jump(125 * second, -10 * second, 0, hourProgramme, seekable = false))
        assertEquals("avance : minute supérieure, jamais en arrière", Jump.Reload(3), ReplaySeek.jump(125 * second, 30 * second, 0, hourProgramme, seekable = false))
        assertEquals(Jump.Reload(2), ReplaySeek.jump(130 * second, -10 * second, 2, hourProgramme, seekable = false))
        assertEquals("cible pile sur une minute", Jump.Reload(3), ReplaySeek.jump(150 * second, 30 * second, 0, hourProgramme, seekable = false))
    }

    @Test
    fun `bounds - never before the start, at least one minute left, nothing when nothing moves`() {
        assertEquals(Jump.None, ReplaySeek.jump(0, -10 * second, 0, hourProgramme, seekable = false))
        assertEquals(Jump.Reload(0), ReplaySeek.jump(5 * second, -10 * second, 0, hourProgramme, seekable = false))
        assertEquals("fin du programme : dernière minute", Jump.Reload(59), ReplaySeek.jump(58 * minute, 5 * minute, 0, hourProgramme, seekable = false))
        assertEquals("déjà dans la dernière minute : pas d'avance en arrière", Jump.None, ReplaySeek.jump(59 * minute + 30 * second, 30 * second, 0, hourProgramme, seekable = false))
        assertEquals(Jump.None, ReplaySeek.jump(10 * minute, 0, 0, hourProgramme, seekable = false))
        assertEquals(Jump.None, ReplaySeek.jump(10 * minute, 10 * second, 0, 0, seekable = false))
        assertEquals(Jump.InStream(hourProgramme, hourProgramme), ReplaySeek.jump(59 * minute + 50 * second, 30 * second, 0, hourProgramme, seekable = true))
    }

    @Test
    fun `positions and resume minute`() {
        assertEquals(2 * minute + 15 * second, ReplaySeek.position(2, 15 * second, hourProgramme))
        assertEquals(hourProgramme, ReplaySeek.position(59, 5 * minute, hourProgramme))
        assertEquals(0L, ReplaySeek.position(0, -1, hourProgramme))
        assertEquals(23, ReplaySeek.startMinute(23 * minute + 40 * second, hourProgramme))
        assertEquals(59, ReplaySeek.startMinute(2 * hourProgramme, hourProgramme))
        assertEquals(0, ReplaySeek.lastMinute(30 * second))
        assertEquals(44, ReplaySeek.lastMinute(45 * minute))
    }

    @Test
    fun `after an error, playback starts again at the minute being watched, not at the start of the current address`() {
        // Adresse commencée à la minute 3, 25 min 40 s lues depuis : on repart de la minute 28, pas de la minute 3.
        val here = ReplaySeek.position(3, 25 * minute + 40 * second, hourProgramme)
        assertEquals(28 * minute + 40 * second, here)
        assertEquals(28, ReplaySeek.startMinute(here, hourProgramme))
    }

    @Test
    fun `random jumps always go the pressed way, stay in the programme and leave a minute to play`() {
        val rnd = Random(87)
        repeat(20_000) {
            val programme = (1 + rnd.nextInt(240)) * minute + rnd.nextInt(60) * second
            val base = rnd.nextInt(ReplaySeek.lastMinute(programme) + 1)
            val from = (rnd.nextDouble() * programme).toLong()
            val delta = (if (rnd.nextBoolean()) 1 else -1) * (1 + rnd.nextInt(600)) * second
            val seekable = rnd.nextBoolean()
            when (val jump = ReplaySeek.jump(from, delta, base, programme, seekable)) {
                is Jump.InStream -> {
                    assertTrue(seekable && jump.playerPositionMs >= 0 && jump.programmePositionMs in 0..programme)
                    assertTrue("sens", if (delta > 0) jump.programmePositionMs > from else jump.programmePositionMs < from)
                }
                is Jump.Reload -> {
                    assertTrue(jump.minute in 0..ReplaySeek.lastMinute(programme))
                    assertTrue("sens", if (delta > 0) jump.programmePositionMs > from else jump.programmePositionMs < from)
                }
                Jump.None -> assertTrue(if (delta > 0) from >= ReplaySeek.lastMinute(programme) * minute else from == 0L)
            }
        }
    }
}
