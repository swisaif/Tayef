package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

/**
 * Ordre fixe des catégories LIVE (D18) : chaînes tunisiennes, beIN Sports, événements sportifs (ordre de la table),
 * puis les autres ; ordre du serveur à l'intérieur des groupes 1, 2 et 4 ; identifiants uniques ; objets d'origine
 * renvoyés tels quels ; hiérarchie `parent_id` ; aucune dépendance à la date.
 */
class LiveCategoryRankingTest {

    private data class Cat(val id: String, val name: String, val parent: String? = null)

    private fun rank(categories: List<Cat>): List<Cat> =
        LiveCategoryRanking.rank(categories, id = { it.id }, name = { it.name }, parentId = { it.parent })

    private fun rank(vararg categories: Cat): List<Cat> = rank(categories.toList())

    private fun ids(categories: List<Cat>): List<String> = categories.map { it.id }

    // ---------------------------------------------------------------- Quatre groupes

    @Test
    fun `four groups are ordered tunisian, bein, sport events, others`() {
        val result = rank(
            Cat("1", "Documentaires"),
            Cat("2", "Ligue des champions"),
            Cat("3", "beIN SPORTS 2"),
            Cat("4", "France"),
            Cat("5", "Tunisie Sport"),
            Cat("6", "Coupe du monde"),
            Cat("7", "beIN SPORTS 1"),
            Cat("8", "قنوات تونسية"),
            Cat("9", "Films"),
        )
        assertEquals(listOf("5", "8", "3", "7", "6", "2", "1", "4", "9"), ids(result))
    }

    @Test
    fun `french, english and arabic variants rank in the same groups`() {
        val result = rank(
            Cat("other", "Documentaires"),
            Cat("ev-ar", "دوري أبطال أوروبا"),
            Cat("bein-ar", "بي إن سبورت"),
            Cat("tn-en", "Tunisia"),
            Cat("ev-en", "World Cup"),
            Cat("bein-en", "beIN SPORTS"),
            Cat("tn-fr", "Chaînes Tunisiennes"),
            Cat("tn-ar", "قنوات تونسية"),
            Cat("bein-fr", "BEIN SPORT 1"),
            Cat("ev-fr", "Coupe du monde"),
        )
        // Tunisiens dans l'ordre du serveur, puis beIN, puis événements (Coupe du monde x3 avant Ligue des champions).
        assertEquals(
            listOf("tn-en", "tn-fr", "tn-ar", "bein-ar", "bein-en", "bein-fr", "ev-en", "ev-fr", "ev-ar", "other"),
            ids(result),
        )
    }

    @Test
    fun `the first winning group decides when a name matches several`() {
        val result = rank(Cat("1", "Films"), Cat("2", "TUNISIE BEIN"), Cat("3", "beIN SPORTS"))
        assertEquals(listOf("2", "3", "1"), ids(result))
        // « TUNISIE BEIN » est classée dans le groupe tunisien : elle précède beIN même si le serveur la liste après.
        val reversed = rank(Cat("3", "beIN SPORTS"), Cat("2", "TUNISIE BEIN"))
        assertEquals(listOf("2", "3"), ids(reversed))
    }

    @Test
    fun `look alike names stay in the other group`() {
        val result = rank(
            Cat("a", "Sustain"), Cat("b", "Tunisie"), Cat("c", "Tunisiano"), Cat("d", "Montana"),
            Cat("e", "TN"), Cat("f", "أفلام بين الحرب"), Cat("g", "بين"),
        )
        assertEquals(listOf("b", "a", "c", "d", "e", "f", "g"), ids(result))
    }

    // ---------------------------------------------------------------- Ordre à l'intérieur des groupes

    @Test
    fun `tunisian, bein and other groups keep the server order`() {
        val result = rank(
            Cat("o2", "Zoo"), Cat("t2", "Tunisie B"), Cat("b2", "beIN B"), Cat("o1", "Animaux"),
            Cat("t1", "Tunisie A"), Cat("b1", "beIN A"), Cat("o3", "Musique"),
        )
        assertEquals(listOf("t2", "t1", "b2", "b1", "o2", "o1", "o3"), ids(result))
    }

    @Test
    fun `sport events follow the rules table order whatever their server position`() {
        val result = rank(
            Cat("olympics", "Jeux olympiques"),
            Cat("arab", "Coupe arabe"),
            Cat("can", "Coupe d'Afrique des nations"),
            Cat("europa", "Europa League"),
            Cat("ucl", "Ligue des champions"),
            Cat("wc", "Coupe du monde"),
        )
        assertEquals(listOf("wc", "ucl", "europa", "can", "arab", "olympics"), ids(result))
    }

    @Test
    fun `world cup comes before champions league wherever the server lists them`() {
        assertEquals(
            listOf("wc", "ucl"),
            ids(rank(Cat("wc", "Coupe du monde"), Cat("ucl", "Ligue des champions"))),
        )
        assertEquals(
            listOf("wc", "ucl"),
            ids(rank(Cat("ucl", "Ligue des champions"), Cat("wc", "Coupe du monde"))),
        )
    }

    @Test
    fun `events of the same kind keep the server order among themselves`() {
        val result = rank(
            Cat("ucl", "Champions League"),
            Cat("wc-b", "World Cup 2026"),
            Cat("wc-a", "كأس العالم"),
            Cat("wc-c", "Mondial"),
        )
        assertEquals(listOf("wc-b", "wc-a", "wc-c", "ucl"), ids(result))
    }

    // ---------------------------------------------------------------- Unicité, intégrité, vide

    @Test
    fun `duplicate identifiers keep a single occurrence, the first one`() {
        val first = Cat("1", "Films")
        val duplicate = Cat("1", "Tunisie")
        val result = rank(listOf(first, Cat("2", "beIN SPORTS"), duplicate))

        assertEquals(listOf("2", "1"), ids(result))
        assertSame("la première occurrence est conservée telle quelle", first, result.single { it.id == "1" })
    }

    @Test
    fun `a duplicate never ranks higher than the first occurrence`() {
        val result = rank(Cat("x", "Documentaires"), Cat("y", "Films"), Cat("x", "Tunisie"))
        assertEquals(listOf("x", "y"), ids(result))
        assertEquals("Documentaires", result.first().name)
    }

    @Test
    fun `original objects are returned as is, nothing added nor removed`() {
        val input = listOf(
            Cat("1", "Documentaires"), Cat("2", "Tunisie"), Cat("3", "beIN SPORTS"),
            Cat("4", "Coupe du monde"), Cat("5", "Films", parent = "1"),
        )
        val result = rank(input)

        assertEquals(input.size, result.size)
        assertEquals("même ensemble d'identifiants", input.map { it.id }.toSet(), result.map { it.id }.toSet())
        for (element in result) {
            assertTrue("objet d'origine renvoyé tel quel : ${element.id}", input.any { it === element })
        }
        // Noms conservés.
        assertEquals(input.associate { it.id to it.name }, result.associate { it.id to it.name })
    }

    @Test
    fun `an empty list gives an empty list`() {
        assertEquals(emptyList<Cat>(), rank(emptyList()))
    }

    @Test
    fun `a single category is returned alone`() {
        val only = Cat("1", "Films")
        assertSame(only, rank(listOf(only)).single())
    }

    @Test
    fun `ranking twice gives the same result`() {
        val input = listOf(Cat("1", "Films"), Cat("2", "Tunisie"), Cat("3", "beIN SPORTS"), Cat("4", "World Cup"))
        val once = rank(input)
        assertEquals(once, rank(once))
        assertEquals(once, rank(input))
    }

    // ---------------------------------------------------------------- Aucune dépendance à la date

    @Test
    fun `names carrying a year are ranked by event, never by recency`() {
        val result = rank(
            Cat("wc2022", "Coupe du monde 2022"),
            Cat("euro", "Euro 2024"),
            Cat("wc2026", "Coupe du monde 2026"),
            Cat("ucl", "Ligue des champions 2025-2026"),
        )
        // Les deux Coupes du monde (événement 0) gardent l'ordre du serveur, quel que soit l'écart avec aujourd'hui.
        assertEquals(listOf("wc2022", "wc2026", "ucl", "euro"), ids(result))
    }

    @Test
    fun `live and now labels have no special meaning`() {
        val result = rank(Cat("1", "EN DIRECT"), Cat("2", "LIVE NOW"), Cat("3", "Aujourd'hui"), Cat("4", "Tunisie"))
        assertEquals(listOf("4", "1", "2", "3"), ids(result))
    }

    @Test
    fun `the result does not depend on the default time zone or locale`() {
        val input = listOf(
            Cat("1", "Films"), Cat("2", "BEIN SPORTS"), Cat("3", "Tunisie"), Cat("4", "World Cup 2026"),
            Cat("5", "TITLE"), Cat("6", "Ligue des champions"),
        )
        val baseline = ids(rank(input))

        val previousZone = TimeZone.getDefault()
        val previousLocale = Locale.getDefault()
        try {
            for (zone in listOf("UTC", "Europe/Paris", "Pacific/Kiritimati", "America/Los_Angeles")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                assertEquals("fuseau $zone", baseline, ids(rank(input)))
            }
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("locale tr-TR", baseline, ids(rank(input)))
            Locale.setDefault(Locale.forLanguageTag("ar-SA"))
            assertEquals("locale ar-SA", baseline, ids(rank(input)))
        } finally {
            TimeZone.setDefault(previousZone)
            Locale.setDefault(previousLocale)
        }
        assertEquals(listOf("3", "2", "4", "6", "1", "5"), baseline)
    }

    // ---------------------------------------------------------------- Hiérarchie parent_id

    @Test
    fun `a parent takes the best rank of its descendants and its children follow it`() {
        val result = rank(
            Cat("P", "Divers"),
            Cat("A", "Tunisie", parent = "P"),
            Cat("B", "Films"),
        )
        // P (autres) porte un enfant tunisien : il passe devant B, et A suit P.
        assertEquals(listOf("P", "A", "B"), ids(result))
    }

    @Test
    fun `children are ranked among themselves`() {
        val result = rank(
            Cat("P", "Divers"),
            Cat("c1", "France", parent = "P"),
            Cat("c2", "beIN SPORTS", parent = "P"),
            Cat("c3", "Tunisie", parent = "P"),
            Cat("c4", "World Cup", parent = "P"),
            Cat("R", "Films"),
        )
        assertEquals(listOf("P", "c3", "c2", "c4", "c1", "R"), ids(result))
    }

    @Test
    fun `roots are ranked by the best rank of their subtree`() {
        val result = rank(
            Cat("X", "Divers"),
            Cat("X1", "beIN SPORTS", parent = "X"),
            Cat("Y", "Tunisie"),
            Cat("Z", "Films"),
        )
        assertEquals(listOf("Y", "X", "X1", "Z"), ids(result))
    }

    @Test
    fun `a child listed before its parent still follows its parent`() {
        val result = rank(Cat("A", "Tunisie", parent = "P"), Cat("P", "Divers"))
        assertEquals(listOf("P", "A"), ids(result))
    }

    @Test
    fun `a deep hierarchy keeps every descendant right after its parent`() {
        val result = rank(
            Cat("R1", "Divers"),
            Cat("C1", "beIN SPORTS", parent = "R1"),
            Cat("G1", "Tunisie", parent = "C1"),
            Cat("R2", "beIN SPORTS 2"),
        )
        // Meilleur rang de R1 : tunisien (via G1) ; R2 est beIN.
        assertEquals(listOf("R1", "C1", "G1", "R2"), ids(result))
    }

    @Test
    fun `sibling subtrees stay contiguous`() {
        val result = rank(
            Cat("A", "Divers A"),
            Cat("B", "Divers B"),
            Cat("A1", "Films", parent = "A"),
            Cat("B1", "Tunisie", parent = "B"),
            Cat("A2", "Musique", parent = "A"),
        )
        // B porte l'enfant tunisien : B et B1 d'abord ; puis A et ses enfants dans l'ordre du serveur.
        assertEquals(listOf("B", "B1", "A", "A1", "A2"), ids(result))
    }

    @Test
    fun `zero, empty, blank and unknown parents make a root`() {
        val result = rank(
            Cat("A", "Films", parent = "0"),
            Cat("B", "Tunisie", parent = ""),
            Cat("C", "beIN SPORTS", parent = "   "),
            Cat("D", "World Cup", parent = "999"),
            Cat("E", "Tunisie 2", parent = "E"),
            Cat("F", "Musique", parent = null),
        )
        assertEquals(listOf("B", "E", "C", "D", "A", "F"), ids(result))
    }

    @Test
    fun `a parent id with surrounding spaces still links to its parent`() {
        val result = rank(Cat("P", "Divers"), Cat("A", "Tunisie", parent = " P "), Cat("B", "Films"))
        assertEquals(listOf("P", "A", "B"), ids(result))
    }

    @Test
    fun `a simple parent cycle loses no category`() {
        val result = rank(Cat("A", "Films", parent = "B"), Cat("B", "Tunisie", parent = "A"))
        assertEquals(setOf("A", "B"), ids(result).toSet())
        assertEquals(2, result.size)
    }

    @Test
    fun `a three category cycle loses no category`() {
        val result = rank(
            Cat("A", "Films", parent = "C"),
            Cat("B", "Tunisie", parent = "A"),
            Cat("C", "beIN SPORTS", parent = "B"),
        )
        assertEquals(setOf("A", "B", "C"), ids(result).toSet())
        assertEquals(3, result.size)
    }

    @Test
    fun `a cycle next to a normal tree loses no category`() {
        val result = rank(
            Cat("R", "Documentaires"),
            Cat("R1", "Tunisie", parent = "R"),
            Cat("A", "Films", parent = "B"),
            Cat("B", "Musique", parent = "A"),
        )
        assertEquals(listOf("R", "R1"), ids(result).take(2))
        assertEquals(setOf("R", "R1", "A", "B"), ids(result).toSet())
        assertEquals(4, result.size)
    }

    @Test
    fun `a parent cycle with an extra child hanging from it loses no category`() {
        // Source incohérente : A et B se désignent mutuellement comme parent, C est l'enfant de A.
        val result = rank(
            Cat("A", "Films", parent = "B"),
            Cat("B", "Divers", parent = "A"),
            Cat("C", "Tunisie", parent = "A"),
        )
        assertEquals(setOf("A", "B", "C"), ids(result).toSet())
        assertEquals(3, result.size)
    }

    @Test
    fun `a parent cycle where one member has several children loses no category`() {
        val result = rank(
            Cat("A", "Films", parent = "B"),
            Cat("B", "Divers", parent = "A"),
            Cat("C", "Tunisie", parent = "B"),
            Cat("D", "beIN SPORTS", parent = "B"),
        )
        assertEquals(setOf("A", "B", "C", "D"), ids(result).toSet())
        assertEquals(4, result.size)
    }

    @Test
    fun `hierarchy ranking keeps original objects and unique identifiers`() {
        val input = listOf(
            Cat("P", "Divers"), Cat("A", "Tunisie", parent = "P"), Cat("A", "Doublon", parent = "P"), Cat("B", "Films"),
        )
        val result = rank(input)
        assertEquals(listOf("P", "A", "B"), ids(result))
        assertSame(input[1], result[1])
    }

    // ---------------------------------------------------------------- Règles personnalisées

    @Test
    fun `custom rules can be injected`() {
        val rules = LiveCategoryRules(
            tunisian = listOf("Maghreb"),
            bein = listOf("Canal Plus"),
            sportEvents = listOf(listOf("Euro 2024")),
        )
        val result = LiveCategoryRanking.rank(
            categories = listOf(Cat("1", "Tunisie"), Cat("2", "Euro 2024"), Cat("3", "Canal Plus"), Cat("4", "Maghreb")),
            id = { it.id },
            name = { it.name },
            rules = rules,
        )
        assertEquals(listOf("4", "3", "2", "1"), ids(result))
    }

    @Test
    fun `ranking works without a parent accessor`() {
        val result = LiveCategoryRanking.rank(
            categories = listOf(Cat("1", "Films"), Cat("2", "Tunisie", parent = "1")),
            id = { it.id },
            name = { it.name },
        )
        // Sans accesseur de parent, la hiérarchie est ignorée : le groupe seul décide.
        assertEquals(listOf("2", "1"), ids(result))
    }
}
