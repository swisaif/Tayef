package fr.swisaif.tayef.domain.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dispositions et édition du clavier TV intégré (ticket #21). */
class TvKeyboardLayoutTest {

    private val digits = "1234567890".map { TvKey.Char(it.toString()) }

    @Test
    fun `the digit row is always the first row, on every layout`() {
        KeyboardMode.entries.forEach { mode ->
            assertEquals("$mode", digits, TvKeyboardLayout.rows(mode).first())
        }
    }

    @Test
    fun `french layout is azerty with accents, arabic layout has arabic letters`() {
        val french = TvKeyboardLayout.rows(KeyboardMode.FRENCH)
        assertEquals(TvKey.Char("a"), french[1].first())
        assertTrue(french.flatten().contains(TvKey.Char("é")))

        val arabic = TvKeyboardLayout.rows(KeyboardMode.ARABIC).flatten()
        listOf("ض", "ا", "ة", "ء").forEach { assertTrue(it, arabic.contains(TvKey.Char(it))) }
    }

    @Test
    fun `the command row offers space, delete, clear, search and the other layouts`() {
        val commands = TvKeyboardLayout.rows(KeyboardMode.FRENCH).last()
        assertTrue(commands.containsAll(listOf(TvKey.Space, TvKey.Backspace, TvKey.Clear, TvKey.Search)))
        assertTrue(commands.contains(TvKey.Mode(KeyboardMode.ARABIC)))
        assertTrue(TvKeyboardLayout.rows(KeyboardMode.ARABIC).last().contains(TvKey.Mode(KeyboardMode.FRENCH)))
    }

    @Test
    fun `typing digits and letters appends them`() {
        var text = ""
        listOf("d", "u", "n", "e", "2").forEach { text = TvKeyboardLayout.apply(text, TvKey.Char(it)) }
        assertEquals("dune2", text)
    }

    @Test
    fun `space is never doubled nor leading`() {
        assertEquals("", TvKeyboardLayout.apply("", TvKey.Space))
        assertEquals("a ", TvKeyboardLayout.apply("a", TvKey.Space))
        assertEquals("a ", TvKeyboardLayout.apply("a ", TvKey.Space))
    }

    @Test
    fun `backspace, clear and delete word`() {
        assertEquals("dun", TvKeyboardLayout.apply("dune", TvKey.Backspace))
        assertEquals("", TvKeyboardLayout.apply("", TvKey.Backspace))
        assertEquals("", TvKeyboardLayout.apply("dune 2", TvKey.Clear))
        assertEquals("la casa de ", TvKeyboardLayout.deleteWord("la casa de papel"))
        assertEquals("la ", TvKeyboardLayout.deleteWord("la casa "))
        assertEquals("", TvKeyboardLayout.deleteWord("dune"))
    }

    @Test
    fun `search and layout keys do not change the text`() {
        assertEquals("dune", TvKeyboardLayout.apply("dune", TvKey.Search))
        assertEquals("dune", TvKeyboardLayout.apply("dune", TvKey.Mode(KeyboardMode.ARABIC)))
    }

    @Test
    fun `the query never exceeds the maximum length`() {
        val full = "a".repeat(TvKeyboardLayout.MAX_LENGTH)
        assertEquals(full, TvKeyboardLayout.apply(full, TvKey.Char("b")))
        assertEquals(full, TvKeyboardLayout.apply(full, TvKey.Space))
    }
}
