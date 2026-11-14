package fr.swisaif.tayef.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Textes du menu d'appui long et des favoris : dans les ressources FR et AR (jamais codés en dur dans les composants),
 * arabe réellement arabe, libellés demandés présents, ressource du cœur plein présente.
 */
class FavoritesMenuResourcesTest {

    private val module: File = listOf(File("").absoluteFile, File("app").absoluteFile)
        .first { File(it, "src/main/res").isDirectory }
    private val res = File(module, "src/main/res")

    private fun strings(dir: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$dir/strings.xml"))
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).associate { nodes.item(it).attributes.getNamedItem("name").nodeValue to nodes.item(it).textContent }
    }

    private val fr = strings("values")
    private val ar = strings("values-ar")

    private val menuKeys = listOf(
        "menu_history_remove", "action_favorite", "action_favorite_remove", "action_cancel",
        "history_removed_message", "history_empty", "favorite_description", "context_menu_description", "live_list_hint",
    )

    private fun hasArabic(text: String) = text.any { it in '\u0600'..'\u06FF' }

    @Test
    fun `every menu text exists in French and in Arabic`() {
        for (key in menuKeys) {
            assertTrue("FR manquant : $key", !fr[key].isNullOrBlank())
            assertTrue("AR manquant : $key", !ar[key].isNullOrBlank())
        }
    }

    @Test
    fun `the French labels are the requested ones`() {
        assertEquals("Retirer de l’historique", fr["menu_history_remove"])
        assertEquals("Ajouter aux favoris", fr["action_favorite"])
        assertEquals("Retirer des favoris", fr["action_favorite_remove"])
        assertEquals("Annuler", fr["action_cancel"])
    }

    @Test
    fun `the Arabic texts are written in Arabic script`() {
        for (key in menuKeys) {
            assertTrue("$key devrait être en arabe : ${ar[key]}", hasArabic(ar[key]!!))
        }
        assertFalse("le texte français n'est pas recopié en arabe", ar["menu_history_remove"] == fr["menu_history_remove"])
    }

    @Test
    fun `placeholders are the same in both languages`() {
        val placeholders = Regex("%\\d\\$[sd]")
        for (key in menuKeys) {
            assertEquals(
                "paramètres différents pour $key",
                placeholders.findAll(fr[key]!!).map { it.value }.toList(),
                placeholders.findAll(ar[key]!!).map { it.value }.toList(),
            )
        }
    }

    @Test
    fun `the filled heart used for favorites exists next to the outline heart`() {
        assertTrue(File(res, "drawable/ic_tayef_favorite.xml").isFile)
        val filled = File(res, "drawable/ic_tayef_favorite_filled.xml")
        assertTrue(filled.isFile)
        assertTrue("le cœur plein est rempli", filled.readText().contains("android:fillColor=\"@color/tayef_text_primary\""))
    }

    @Test
    fun `the favorite texts of the menu and of the detail button are not hard-coded in the components`() {
        val files = listOf(
            "ui/common/ContentContextMenu.kt", "ui/common/ContextMenu.kt", "ui/common/UndoBanner.kt", "ui/common/FavoriteBadge.kt",
            "ui/detail/Backdrop.kt",
        ).map { File(module, "src/main/java/fr/swisaif/tayef/$it") }
        val hardCoded = Regex("\"(Ajouter aux favoris|Retirer des favoris|Retirer de l’historique|Retirer de l'historique|Annuler|Favori)\"")
        val offending = files.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                if (hardCoded.containsMatchIn(line.substringBefore("//"))) "${file.name}:${index + 1}" else null
            }
        }
        assertTrue("textes codés en dur : $offending", offending.isEmpty())
    }
}

