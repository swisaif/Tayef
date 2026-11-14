package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hiérarchie des catégories dérivée sans invention : `parent_id` d'abord, puis préfixes partagés, sinon liste plate ; l'ordre
 * et les noms du serveur sont conservés, aucune sous-catégorie n'est créée.
 */
class CategoryTreeTest {

    private fun cat(id: String, name: String, parent: String? = null) = Category(id, name, parent)

    @Test
    fun `an empty list gives an empty tree`() {
        assertTrue(CategoryTree.build(emptyList()).isEmpty())
    }

    @Test
    fun `a flat list stays flat and keeps the server order`() {
        val tree = CategoryTree.build(listOf(cat("3", "Drame"), cat("1", "Action"), cat("2", "Comédie")))

        assertEquals(listOf("3", "1", "2"), tree.map { it.id })
        assertTrue(tree.none { it.hasChildren || it.isGroup })
    }

    @Test
    fun `parent_id builds the tree and a parent of zero means no parent`() {
        val tree = CategoryTree.build(
            listOf(cat("1", "Films", "0"), cat("2", "Action", "1"), cat("3", "Drame", "1"), cat("4", "Séries", "0"), cat("5", "Comédie", "4")),
        )

        assertEquals(listOf("1", "4"), tree.map { it.id })
        assertEquals(listOf("2", "3"), tree[0].children.map { it.id })
        assertEquals(listOf("5"), tree[1].children.map { it.id })
        assertTrue(tree.none { it.isGroup })
    }

    @Test
    fun `a parent id that does not exist is ignored`() {
        val tree = CategoryTree.build(listOf(cat("1", "A", "999"), cat("2", "B", "1")))

        assertEquals(listOf("1"), tree.map { it.id })
        assertEquals(listOf("2"), tree[0].children.map { it.id })
    }

    @Test
    fun `a parent loop never recurses forever and never loses a category`() {
        val tree = CategoryTree.build(listOf(cat("1", "A", "2"), cat("2", "B", "1"), cat("3", "C")))

        assertEquals(listOf("3", "1", "2"), tree.map { it.id })
        assertTrue(tree.none { it.hasChildren })
    }

    @Test
    fun `shared name prefixes build local groups at the place of their first member`() {
        val tree = CategoryTree.build(
            listOf(cat("1", "AR | Action"), cat("2", "Documentaires"), cat("3", "FR - Comédie"), cat("4", "AR | Drame"), cat("5", "FR - Policier"), cat("6", "AR | Famille")),
        )

        assertEquals(listOf("local:group:AR", "2", "local:group:FR"), tree.map { it.id })
        assertTrue(tree[0].isGroup)
        assertEquals(listOf("1", "4", "6"), tree[0].children.map { it.id })
        assertEquals("les noms du serveur sont conservés", listOf("AR | Action", "AR | Drame", "AR | Famille"), tree[0].children.map { it.name })
        assertEquals(listOf("3", "5"), tree[2].children.map { it.id })
        assertFalse(tree[1].isGroup)
    }

    @Test
    fun `a prefix used by a single category does not make a group`() {
        val tree = CategoryTree.build(listOf(cat("1", "AR | Action"), cat("2", "FR | Drame"), cat("3", "Cinéma")))

        assertEquals(listOf("1", "2", "3"), tree.map { it.id })
        assertTrue(tree.none { it.isGroup })
    }

    @Test
    fun `various separators and long prefixes are handled without inventing groups`() {
        val tree = CategoryTree.build(
            listOf(
                cat("1", "ARABIC: Drame"), cat("2", "ARABIC: Action"),
                cat("3", "Sport / Foot"), cat("4", "Sport > Tennis"),
                cat("5", "Un très long préfixe qui dépasse | Reste"), cat("6", "Un très long préfixe qui dépasse | Autre"),
                cat("7", "Films-Famille"), cat("8", "| Sans préfixe"),
            ),
        )

        assertEquals(listOf("local:group:ARABIC", "local:group:SPORT", "5", "6", "7", "8"), tree.map { it.id })
        assertEquals(listOf("3", "4"), tree[1].children.map { it.id })
    }

    @Test
    fun `parent_id wins over prefixes when the source provides it`() {
        val tree = CategoryTree.build(listOf(cat("1", "AR | Action"), cat("2", "AR | Drame", "1"), cat("3", "AR | Famille")))

        assertEquals(listOf("1", "3"), tree.map { it.id })
        assertEquals(listOf("2"), tree[0].children.map { it.id })
        assertTrue(tree.none { it.isGroup })
    }

    @Test
    fun `find and serverIds walk every level`() {
        val tree = CategoryTree.build(listOf(cat("1", "A | x"), cat("2", "A | y"), cat("3", "B")))

        val group = CategoryTree.find(tree, "local:group:A")
        assertNotNull(group)
        assertEquals(listOf("1", "2"), CategoryTree.serverIds(group!!))
        assertEquals(listOf("3"), CategoryTree.serverIds(CategoryTree.find(tree, "3")!!))
        assertNull(CategoryTree.find(tree, "absent"))
        assertTrue(CategoryTree.isGroupId("local:group:A"))
        assertFalse(CategoryTree.isGroupId("1"))
    }
}


