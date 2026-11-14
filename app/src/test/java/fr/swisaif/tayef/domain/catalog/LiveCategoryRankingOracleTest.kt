package fr.swisaif.tayef.domain.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Vérification différentielle de [LiveCategoryRanking] contre un ORACLE écrit indépendamment (tri par clé
 * `(groupe, événement, indice serveur)` après dédoublonnage, puis parcours en profondeur d'une forêt), sur des milliers
 * de listes aléatoires (graine fixe) : identifiants dupliqués, noms français/anglais/arabes, hiérarchies sans cycle
 * avec enfants listés avant leur parent.
 */
class LiveCategoryRankingOracleTest {

    private data class Cat(val id: String, val name: String, val parent: String? = null)

    private val rules = LiveCategoryRules.DEFAULT

    private val names = listOf(
        "Chaînes Tunisiennes", "TUNISIE | Sport", "Tunisia", "قنوات تونسية", "تونس",
        "beIN SPORTS", "BEIN SPORT 1", "بي إن سبورت", "بين سبورت",
        "World Cup", "Coupe du monde 2026", "كأس العالم", "Ligue des champions", "دوري أبطال أوروبا", "Europa League",
        "Coupe d'Afrique des nations", "Arab Cup", "Jeux olympiques",
        "Documentaires", "Films", "France", "Sustain", "Tunisiano", "Montana", "TN", "أفلام بين الحرب", "بين", "Musique",
        "TUNISIE BEIN", "Coupe du monde beIN",
    )

    private fun rank(list: List<Cat>) = LiveCategoryRanking.rank(list, { it.id }, { it.name }, { it.parent })

    private fun key(name: String): Pair<Int, Int> {
        val c = rules.classify(name)
        return c.group.ordinal to (if (c.group == LiveGroup.SPORT_EVENT) c.eventIndex else 0)
    }

    // ---------------------------------------------------------------- Listes plates

    @Test
    fun `flat lists match the sort key oracle, with duplicate identifiers`() {
        val random = Random(41)
        repeat(4_000) {
            val size = random.nextInt(0, 26)
            val list = List(size) { Cat(id = "c${random.nextInt(0, 18)}", name = names[random.nextInt(names.size)]) }

            val seen = HashSet<String>()
            val deduped = list.filter { seen.add(it.id) }
            val expected = deduped.withIndex()
                .sortedWith(compareBy({ key(it.value.name).first }, { key(it.value.name).second }, { it.index }))
                .map { it.value }

            val actual = rank(list)

            assertEquals("liste=$list", expected, actual)
            assertTrue("objets d'origine", actual.all { a -> list.any { it === a } })
        }
    }

    // ---------------------------------------------------------------- Forêts

    private fun randomForest(random: Random): List<Cat> {
        val size = random.nextInt(0, 15)
        val created = List(size) { index ->
            val parent = when (random.nextInt(10)) {
                0 -> "0"
                1 -> ""
                2 -> "inconnu"
                3, 4, 5, 6 -> if (index > 0) "n${random.nextInt(0, index)}" else null // parent créé AVANT : jamais de cycle
                else -> null
            }
            Cat("n$index", names[random.nextInt(names.size)], parent)
        }
        return created.shuffled(random) // l'ordre du serveur n'est pas l'ordre de création : enfants avant parents possibles
    }

    private fun oracle(nodes: List<Cat>): List<String> {
        val serverIndex = nodes.withIndex().associate { it.value.id to it.index }
        val byId = nodes.associateBy { it.id }
        fun parentOf(node: Cat): Cat? = node.parent?.trim()?.let { byId[it] }?.takeIf { it.id != node.id }
        val children = nodes.groupBy { parentOf(it)?.id }
        val bestCache = HashMap<String, Pair<Int, Int>>()
        fun best(node: Cat): Pair<Int, Int> = bestCache.getOrPut(node.id) {
            (listOf(key(node.name)) + children[node.id].orEmpty().map { best(it) })
                .minWithOrNull(compareBy({ it.first }, { it.second }))!!
        }
        fun emit(group: List<Cat>): List<String> =
            group.sortedWith(compareBy({ best(it).first }, { best(it).second }, { serverIndex.getValue(it.id) }))
                .flatMap { listOf(it.id) + emit(children[it.id].orEmpty()) }
        return emit(children[null].orEmpty())
    }

    @Test
    fun `forests match the depth first oracle, children listed before parents included`() {
        val random = Random(42)
        var withChildren = 0
        repeat(4_000) {
            val forest = randomForest(random)
            val expected = oracle(forest)
            val actual = rank(forest).map { it.id }
            if (forest.any { c -> forest.any { it.id == c.parent } }) withChildren++

            assertEquals("forêt=$forest", expected, actual)
            assertEquals("aucune catégorie perdue ni dupliquée", forest.map { it.id }.sorted(), actual.sorted())
        }
        assertTrue("assez de forêts avec de vraies relations parent-enfant : $withChildren", withChildren > 1_500)
    }

    @Test
    fun `every descendant is emitted right after its parent subtree start`() {
        val random = Random(43)
        repeat(2_000) {
            val forest = randomForest(random)
            val result = rank(forest).map { it.id }
            val position = result.withIndex().associate { it.value to it.index }
            val byId = forest.associateBy { it.id }
            for (cat in forest) {
                val parent = cat.parent?.trim()?.let { byId[it] } ?: continue
                assertTrue(
                    "${cat.id} doit suivre son parent ${parent.id} dans $result",
                    position.getValue(cat.id) > position.getValue(parent.id),
                )
            }
        }
    }
}
