package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Test

/** Titres affichés et badges (ticket #9) : préfixes techniques retirés seulement s'ils sont fiables. */
class DisplayTitleTest {

    private fun check(raw: String, text: String, vararg badges: String) =
        assertEquals(raw, DisplayTitle(text, badges.toList()), DisplayTitle.of(raw))

    @Test
    fun `language and quality prefixes become badges`() {
        check("AR | Le Caire", "Le Caire", "AR")
        check("[FR] Les Misérables", "Les Misérables", "FR")
        check("4K - Dune", "Dune", "4K")
        check("|EN| Breaking Bad", "Breaking Bad", "EN")
        check("FR: Lupin", "Lupin", "FR")
    }

    @Test
    fun `several prefixes give language badges first, then quality`() {
        check("4K | AR | Dune", "Dune", "AR", "4K")
        check("VOSTFR - HD - Shogun", "Shogun", "VOSTFR", "HD")
    }

    @Test
    fun `unknown or country prefixes are kept, never guessed`() {
        check("TN | Hannibal TV", "TN | Hannibal TV")
        check("Dune: Part Two", "Dune: Part Two")
        check("Up - Là-haut", "Up - Là-haut")
    }

    @Test
    fun `a title written in lower or mixed case is never cut`() {
        check("It: Chapter Two", "It: Chapter Two")
        check("Hd - Titre", "Hd - Titre")
    }

    @Test
    fun `a tag without separator is part of the title`() {
        check("HD", "HD")
        check("AR Comedy", "AR Comedy")
    }

    @Test
    fun `a title that would become empty is shown as it is`() {
        check("FR -", "FR -")
        check("  AR |  ", "AR |")
    }

    @Test
    fun `plain titles are untouched`() {
        check("La Casa de Papel", "La Casa de Papel")
        check("مسلسل الاختيار", "مسلسل الاختيار")
    }

    @Test
    fun `badges are not repeated`() {
        check("FR | FR | Lupin", "Lupin", "FR")
    }
}
