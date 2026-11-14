package fr.swisaif.tayef.debug

import fr.swisaif.tayef.data.DevSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Lecture tolérante du fichier de la source de test locale (variante debug) ; valeurs exclusivement fictives. */
class DevSourcePrefillTest {

    private fun parse(text: String) = DevSourcePrefill.parse(text)

    @Test
    fun `a complete file gives the three values`() {
        val source = parse("""{"name":"Test","server":"https://example.invalid","username":"fixture_user","password":"fixture_password_not_real"}""")

        assertEquals(DevSource("https://example.invalid", "fixture_user", "fixture_password_not_real"), source)
    }

    @Test
    fun `the name is optional and unknown fields are ignored`() {
        val source = parse("""{"server":"https://example.invalid","username":"u","password":"p","extra":42}""")

        assertEquals(DevSource("https://example.invalid", "u", "p"), source)
    }

    @Test
    fun `values are trimmed and a byte order mark is tolerated`() {
        val source = parse("\uFEFF" + """{"server":"  https://example.invalid ","username":" u ","password":" p "}""")

        assertEquals(DevSource("https://example.invalid", "u", "p"), source)
    }

    @Test
    fun `a missing or empty field gives nothing`() {
        assertNull(parse("""{"username":"u","password":"p"}"""))
        assertNull(parse("""{"server":"https://example.invalid","password":"p"}"""))
        assertNull(parse("""{"server":"https://example.invalid","username":"u"}"""))
        assertNull(parse("""{"server":"","username":"u","password":"p"}"""))
        assertNull(parse("""{"server":"https://example.invalid","username":"   ","password":"p"}"""))
    }

    @Test
    fun `wrong types or malformed text give nothing and never throw`() {
        assertNull(parse(""))
        assertNull(parse("pas du JSON"))
        assertNull(parse("[1,2,3]"))
        assertNull(parse("""{"server":{"a":1},"username":"u","password":"p"}"""))
        assertNull(parse("""{"server":"s","username":"u","password":"""))
    }
}

