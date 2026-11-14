package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recherche approximative : bornée, proportionnelle à la longueur du mot, jamais sur les mots courts. */
class FuzzyMatcherTest {

    private fun matches(query: String, title: String) =
        FuzzyMatcher.matches(SearchTextNormalizer.tokens(query), SearchTextNormalizer.normalize(title))

    @Test
    fun `bounded edit distance stops early`() {
        assertEquals(0, FuzzyMatcher.distance("dune", "dune", 2))
        assertEquals(1, FuzzyMatcher.distance("dune", "dunes", 2))
        assertEquals(1, FuzzyMatcher.distance("gladiator", "gladiater", 2))
        assertEquals(3, FuzzyMatcher.distance("abcdef", "uvwxyz", 2))
        assertEquals("longueurs trop différentes : sortie anticipée", 3, FuzzyMatcher.distance("a", "abcdef", 2))
    }

    @Test
    fun `tolerance grows with the word length`() {
        assertEquals(0, FuzzyMatcher.maxEdits(3))
        assertEquals(1, FuzzyMatcher.maxEdits(4))
        assertEquals(1, FuzzyMatcher.maxEdits(6))
        assertEquals(2, FuzzyMatcher.maxEdits(7))
    }

    @Test
    fun `typos are matched, short words and far words are not`() {
        assertTrue(matches("interstelar", "Interstellar"))
        assertTrue(matches("gladiater", "Gladiator (2000)"))
        assertTrue("faute et mot encore en cours de frappe", matches("interstelr", "Interstellar"))
        assertTrue(matches("harry poter", "Harry Potter et la chambre des secrets"))
        assertFalse("mot de 3 lettres : aucune faute tolérée", matches("grx", "Gladiator"))
        assertFalse(matches("matrix", "Gladiator"))
        assertFalse("tous les mots doivent correspondre", matches("harry zzzzzz", "Harry Potter"))
    }

    @Test
    fun `arabic titles are matched with the same rules`() {
        assertTrue(matches("مسلسل الاختيار", "مسلسل الاختيار 3"))
        assertTrue("une lettre différente", matches("الاختيرا", "الاختيار"))
    }

    @Test
    fun `an empty query matches nothing`() {
        assertFalse(FuzzyMatcher.matches(emptyList(), "dune"))
    }
}

