package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.ContentType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Garde-fou : toutes les tables de règles se construisent sans erreur. Un motif trop court levait une exception au
 * chargement de [CatalogGroupRules] et faisait planter l'application au démarrage (« مصر », 3 lettres).
 */
class RulesLoadTest {

    @Test
    fun `every rule table loads`() {
        listOf(
            CatalogGroupRules.ARABIC_MOVIES, CatalogGroupRules.TUNISIAN_MOVIES, CatalogGroupRules.EGYPTIAN_MOVIES,
            CatalogGroupRules.ANIMATION_MOVIES, CatalogGroupRules.ARABIC_SERIES, CatalogGroupRules.ANIME,
            CatalogGroupRules.ENGLISH, CatalogGroupRules.MAGHREB_GENERAL, CatalogGroupRules.TUNISIA_CODE,
            CatalogGroupRules.SPORT, CatalogGroupRules.NEWS, CatalogGroupRules.ENTERTAINMENT,
            CatalogGroupRules.DOCUMENTARY, CatalogGroupRules.KIDS,
        ).forEach { it.matches("x") }
        CatalogGroupRules.LANGUAGES.forEach { it.second.matches("x") }
        CatalogGroupRules.PLATFORMS.forEach { it.second.matches("x") }
        CatalogGroupRules.MAGHREB_COUNTRIES.forEach { it.second.matches("x") }
        LiveCategoryRules.DEFAULT.classify("x")
    }

    @Test
    fun `every section layout builds, live included`() {
        val cats = listOf(Category("1", "أفلام مصرية"), Category("2", "TN | Nationales"), Category("3", "Divers"))
        val counts = mapOf<String?, Int>("1" to 2, "2" to 3, "3" to 4)
        ContentType.entries.forEach { type -> assertFalse(CatalogLayoutBuilder.build(type, cats, counts).groups.isEmpty()) }
    }

    @Test
    fun `the short arabic name of egypt is recognised`() {
        assertTrue(CatalogGroupRules.EGYPTIAN_MOVIES.matches("أفلام مصر"))
        assertTrue(CatalogGroupRules.EGYPTIAN_MOVIES.matches("مصر"))
    }
}
