package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.testutil.expectFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Règles de classement des catégories LIVE (D18) : motifs normalisés comme la recherche, comparés par jeton ou
 * expression complète (jamais en sous-chaîne), motifs trop courts ou vides refusés.
 */
class LiveCategoryRulesTest {

    private val rules = LiveCategoryRules.DEFAULT

    private fun classify(name: String) = rules.classify(name)

    private fun assertGroup(group: LiveGroup, vararg names: String) {
        for (name in names) assertEquals("catégorie <$name>", group, classify(name).group)
    }

    // ---------------------------------------------------------------- Chaînes tunisiennes

    @Test
    fun `french tunisian names are classified as tunisian`() {
        assertGroup(LiveGroup.TUNISIAN, "Chaînes Tunisiennes", "TUNISIE | Sport", "Tunisie", "tunisienne HD", "Tunisiens", "TUNISIE 🇹🇳")
    }

    @Test
    fun `english tunisian names are classified as tunisian`() {
        assertGroup(LiveGroup.TUNISIAN, "Tunisia", "TUNISIA | News", "Tunisian TV", "tunisian")
    }

    @Test
    fun `arabic tunisian names are classified as tunisian`() {
        assertGroup(LiveGroup.TUNISIAN, "قنوات تونسية", "تونس", "التونسية", "تونسي", "قنوات تونس الرياضية")
    }

    // ---------------------------------------------------------------- beIN Sports

    @Test
    fun `french and english bein names are classified as bein`() {
        assertGroup(LiveGroup.BEIN, "beIN SPORTS", "BEIN SPORT 1", "beIN Sports HD", "beINSports", "bein-sports 3", "FR | beIN")
    }

    @Test
    fun `arabic bein names are classified as bein`() {
        assertGroup(LiveGroup.BEIN, "بي إن سبورت", "بي ان سبورت", "بين سبورت", "بين سبورتس", "بي ان سبورتس")
    }

    // ---------------------------------------------------------------- Événements sportifs

    @Test
    fun `world cup names are event zero`() {
        for (name in listOf("World Cup", "Coupe du monde 2026", "Mondial 2026", "Mundial", "Worldcup", "كأس العالم")) {
            assertEquals("<$name>", LiveClassification(LiveGroup.SPORT_EVENT, 0), classify(name))
        }
    }

    @Test
    fun `champions league names are event one`() {
        for (name in listOf("Ligue des champions", "Champions League", "دوري أبطال أوروبا", "دوري الأبطال")) {
            assertEquals("<$name>", LiveClassification(LiveGroup.SPORT_EVENT, 1), classify(name))
        }
    }

    @Test
    fun `other events follow the table order`() {
        assertEquals(2, classify("Europa League").eventIndex)
        assertEquals(2, classify("Ligue Europa").eventIndex)
        assertEquals(2, classify("الدوري الأوروبي").eventIndex)
        assertEquals(3, classify("Coupe d'Afrique des nations").eventIndex)
        assertEquals(3, classify("Africa Cup of Nations").eventIndex)
        assertEquals(3, classify("كأس أمم أفريقيا").eventIndex)
        assertEquals(4, classify("Coupe arabe").eventIndex)
        assertEquals(4, classify("Arab Cup").eventIndex)
        assertEquals(4, classify("كأس العرب").eventIndex)
        assertEquals(5, classify("Jeux olympiques").eventIndex)
        assertEquals(5, classify("Olympics").eventIndex)
        assertEquals(5, classify("الألعاب الأولمبية").eventIndex)
        for (name in listOf("Europa League", "Arab Cup", "Olympics")) assertEquals(LiveGroup.SPORT_EVENT, classify(name).group)
    }

    @Test
    fun `a name matching several events takes the first one of the table`() {
        assertEquals(0, classify("Champions League & World Cup").eventIndex)
        assertEquals(1, classify("Champions League | Europa League").eventIndex)
    }

    // ---------------------------------------------------------------- Autres

    @Test
    fun `ordinary categories are other`() {
        assertGroup(LiveGroup.OTHER, "Documentaires", "Films", "France", "Sport", "Football", "Cup", "World", "Europa", "Champions", "أفلام")
    }

    @Test
    fun `an other classification carries no event index`() {
        assertEquals(LiveClassification(LiveGroup.OTHER, 0), classify("Documentaires"))
        assertEquals(LiveClassification(LiveGroup.TUNISIAN, 0), classify("Tunisie"))
        assertEquals(LiveClassification(LiveGroup.BEIN, 0), classify("beIN SPORTS"))
    }

    @Test
    fun `empty and separator only names are other`() {
        assertGroup(LiveGroup.OTHER, "", "   ", "!!!", "|")
    }

    // ---------------------------------------------------------------- Pas de déclenchement en sous-chaîne

    @Test
    fun `look alike names do not trigger a rule`() {
        assertGroup(LiveGroup.OTHER, "Sustain", "Tunisiano", "Montana", "Pseudotunisienne", "XTunisie", "Rubein", "beINGOOD")
    }

    @Test
    fun `a lone short token does not trigger a rule`() {
        assertGroup(LiveGroup.OTHER, "TN", "tn", "TN 1")
    }

    @Test
    fun `a lone arabic bein token does not trigger a rule`() {
        assertGroup(LiveGroup.OTHER, "بين", "أفلام بين الحرب", "بين الحرب والسلام")
    }

    @Test
    fun `an expression only matches as consecutive tokens in order`() {
        assertEquals(0, classify("La Coupe du monde 2026 en direct").eventIndex)
        assertGroup(LiveGroup.OTHER, "Coupe du grand monde", "monde du coupe", "Coupe monde", "Coupe du")
    }

    @Test
    fun `an expression match is not a substring match`() {
        assertGroup(LiveGroup.OTHER, "Ligue des championnats", "Ligue des champions2")
    }

    // ---------------------------------------------------------------- Premier groupe gagnant

    @Test
    fun `tunisian wins over bein`() {
        assertGroup(LiveGroup.TUNISIAN, "TUNISIE BEIN", "beIN SPORTS Tunisie", "تونس بي ان سبورت")
    }

    @Test
    fun `tunisian wins over an event`() {
        assertEquals(LiveClassification(LiveGroup.TUNISIAN, 0), classify("World Cup Tunisia"))
    }

    @Test
    fun `bein wins over an event`() {
        assertEquals(LiveClassification(LiveGroup.BEIN, 0), classify("Coupe du monde beIN"))
        assertEquals(LiveClassification(LiveGroup.BEIN, 0), classify("beIN Champions League"))
    }

    // ---------------------------------------------------------------- Normalisation des motifs et des noms

    @Test
    fun `matching ignores case, accents and punctuation`() {
        assertGroup(LiveGroup.TUNISIAN, "CHAÎNES TUNISIENNES", "chaines--tunisiennes", "(tunisie)")
        assertEquals(3, classify("COUPE D'AFRIQUE DES NATIONS").eventIndex)
        assertEquals(3, classify("coupe d afrique des nations").eventIndex)
    }

    @Test
    fun `arabic matching ignores hamza and ta marbuta variants`() {
        assertEquals(LiveGroup.BEIN, classify("بي إن سبورت").group)
        assertEquals(LiveGroup.BEIN, classify("بي ان سبورت").group)
        assertEquals(0, classify("كاس العالم").eventIndex) // sans hamza
        assertEquals(LiveGroup.TUNISIAN, classify("تونسيه").group) // ta marbuta écrite avec ha
    }

    // ---------------------------------------------------------------- Validation des motifs

    @Test
    fun `a single token shorter than 4 characters is refused in every list`() {
        expectFailure<IllegalArgumentException> { LiveCategoryRules(tunisian = listOf("TN"), bein = emptyList(), sportEvents = emptyList()) }
        expectFailure<IllegalArgumentException> { LiveCategoryRules(tunisian = emptyList(), bein = listOf("TN"), sportEvents = emptyList()) }
        expectFailure<IllegalArgumentException> { LiveCategoryRules(tunisian = emptyList(), bein = emptyList(), sportEvents = listOf(listOf("TN"))) }
    }

    @Test
    fun `the arabic ambiguous token is refused`() {
        expectFailure<IllegalArgumentException> { LiveCategoryRules(emptyList(), listOf("بين"), emptyList()) }
        expectFailure<IllegalArgumentException> { LiveCategoryRules(listOf("بين"), emptyList(), emptyList()) }
    }

    @Test
    fun `a three character single token is refused and a four character one is accepted`() {
        expectFailure<IllegalArgumentException> { LiveCategoryRules(listOf("abc"), emptyList(), emptyList()) }
        val accepted = LiveCategoryRules(listOf("abcd"), emptyList(), emptyList())
        assertEquals(LiveGroup.TUNISIAN, accepted.classify("ABCD News").group)
        assertEquals(4, LiveCategoryRules.MIN_SINGLE_TOKEN_LENGTH)
    }

    @Test
    fun `a pattern of several short tokens is accepted`() {
        val accepted = LiveCategoryRules(listOf("TN TV"), emptyList(), emptyList())
        assertEquals(LiveGroup.TUNISIAN, accepted.classify("TN TV HD").group)
        assertEquals("TN seul ne déclenche pas", LiveGroup.OTHER, accepted.classify("TN").group)
        assertEquals("l'ordre compte", LiveGroup.OTHER, accepted.classify("TV TN").group)
    }

    @Test
    fun `an empty pattern is refused`() {
        expectFailure<IllegalArgumentException> { LiveCategoryRules(listOf(""), emptyList(), emptyList()) }
        expectFailure<IllegalArgumentException> { LiveCategoryRules(emptyList(), listOf("   "), emptyList()) }
        expectFailure<IllegalArgumentException> { LiveCategoryRules(emptyList(), emptyList(), listOf(listOf(""))) }
    }

    @Test
    fun `a pattern with no letter or digit is refused`() {
        expectFailure<IllegalArgumentException> { LiveCategoryRules(listOf("---"), emptyList(), emptyList()) }
        expectFailure<IllegalArgumentException> { LiveCategoryRules(listOf("| !"), emptyList(), emptyList()) }
    }

    @Test
    fun `the error message names the offending pattern`() {
        val error = expectFailure<IllegalArgumentException> { LiveCategoryRules(listOf("Tunisie", "TN"), emptyList(), emptyList()) }
        assertTrue("message: ${error.message}", error.message.orEmpty().contains("TN"))
    }

    @Test
    fun `a valid pattern after an invalid one cannot sneak through`() {
        expectFailure<IllegalArgumentException> { LiveCategoryRules(listOf("TN", "Tunisie"), emptyList(), emptyList()) }
        expectFailure<IllegalArgumentException> { LiveCategoryRules(listOf("Tunisie"), listOf("beIN", "TN"), emptyList()) }
        expectFailure<IllegalArgumentException> {
            LiveCategoryRules(listOf("Tunisie"), listOf("beIN"), listOf(listOf("World Cup"), listOf("Euro 2024", "EU")))
        }
    }

    // ---------------------------------------------------------------- Règles personnalisées

    @Test
    fun `custom rules classify with their own data`() {
        val custom = LiveCategoryRules(
            tunisian = listOf("Maghreb"),
            bein = listOf("Canal Plus"),
            sportEvents = listOf(listOf("Euro 2024"), listOf("Copa America")),
        )
        assertEquals(LiveGroup.TUNISIAN, custom.classify("Maghreb News").group)
        assertEquals(LiveGroup.BEIN, custom.classify("Canal Plus Sport").group)
        assertEquals(LiveClassification(LiveGroup.SPORT_EVENT, 0), custom.classify("Euro 2024"))
        assertEquals(LiveClassification(LiveGroup.SPORT_EVENT, 1), custom.classify("Copa América"))
        assertEquals("les règles par défaut ne s'appliquent plus", LiveGroup.OTHER, custom.classify("Tunisie").group)
    }

    @Test
    fun `the position in the event list fixes the event index`() {
        val custom = LiveCategoryRules(emptyList(), emptyList(), listOf(listOf("alpha one"), listOf("beta two"), listOf("gamma three")))
        assertEquals(0, custom.classify("alpha one").eventIndex)
        assertEquals(1, custom.classify("beta two").eventIndex)
        assertEquals(2, custom.classify("gamma three").eventIndex)
    }

    @Test
    fun `rules with no pattern classify everything as other`() {
        val empty = LiveCategoryRules(emptyList(), emptyList(), emptyList())
        assertEquals(LiveGroup.OTHER, empty.classify("Tunisie").group)
        assertEquals(LiveGroup.OTHER, empty.classify("beIN SPORTS").group)
    }
}
