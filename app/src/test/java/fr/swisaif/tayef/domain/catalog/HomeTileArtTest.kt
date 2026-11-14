package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.Category
import fr.swisaif.tayef.data.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Choix des visuels des tuiles de l'Accueil (ticket #2) : images fictives, aucune source réelle. */
class HomeTileArtTest {

    private fun item(id: String, image: String?, type: ContentType = ContentType.MOVIE) =
        CatalogItem(id = id, title = "Titre $id", image = image, type = type)

    private fun img(n: Int) = "https://example.invalid/img/$n.jpg"

    @Test
    fun `posters keep the recent order and stop at three images`() {
        val recent = (1..6).map { item("$it", img(it)) }

        assertEquals(listOf(img(1), img(2), img(3)), HomeTileArt.posters(recent))
    }

    @Test
    fun `items without a usable image are skipped, never invented`() {
        val recent = listOf(
            item("1", null),
            item("2", ""),
            item("3", "   "),
            item("4", "ftp://example.invalid/a.jpg"),
            item("5", "file:///sdcard/a.jpg"),
            item("6", img(6)),
        )

        assertEquals(listOf(img(6)), HomeTileArt.posters(recent))
    }

    @Test
    fun `images carrying credentials are refused`() {
        val recent = listOf(
            item("1", "https://fixture_user:fixture_password_not_real@example.invalid/a.jpg"),
            item("2", "https://example.invalid/a.jpg?username=fixture_user&password=fixture_password_not_real"),
            item("3", img(3)),
        )

        assertEquals(listOf(img(3)), HomeTileArt.posters(recent))
    }

    @Test
    fun `the same image is shown once`() {
        val recent = listOf(item("1", img(1)), item("2", img(1)), item("3", img(2)))

        assertEquals(listOf(img(1), img(2)), HomeTileArt.posters(recent))
    }

    @Test
    fun `no usable image gives an empty list, the tile keeps its local illustration`() {
        assertTrue(HomeTileArt.posters(emptyList()).isEmpty())
        assertTrue(HomeTileArt.posters(listOf(item("1", null))).isEmpty())
    }

    @Test
    fun `only tunisian live categories are used, in source order and bounded`() {
        val categories = listOf(
            Category("1", "FR | Généralistes"),
            Category("2", "TN | Tunisie"),
            Category("3", "beIN Sports"),
            Category("4", "Tunisia HD"),
            Category("5", "قنوات تونسية"),
            Category("6", "Tunisie Sport"),
        )

        val chosen = HomeTileArt.tunisianCategories(categories).map { it.id }

        assertEquals(listOf("2", "4", "5"), chosen)
    }

    @Test
    fun `without a tunisian category the live tile falls back, no other channel is shown`() {
        val categories = listOf(Category("1", "FR | Généralistes"), Category("3", "beIN Sports"))

        assertTrue(HomeTileArt.tunisianCategories(categories).isEmpty())
    }

    @Test
    fun `channel logos keep the source order and stop at three`() {
        val channels = (1..5).map { item("c$it", img(10 + it), ContentType.LIVE) }

        assertEquals(listOf(img(11), img(12), img(13)), HomeTileArt.channelLogos(channels))
    }

    @Test
    fun `the session memory keeps the first visual chosen for a section`() {
        val memory = HomeTileArtMemory()

        assertEquals(listOf(img(1)), memory.remember("src", ContentType.MOVIE, listOf(img(1))))
        assertEquals(listOf(img(1)), memory.remember("src", ContentType.MOVIE, listOf(img(2))))
        assertEquals(listOf(img(1)), memory.get("src", ContentType.MOVIE))
    }

    @Test
    fun `an empty choice is not remembered, the section is tried again later`() {
        val memory = HomeTileArtMemory()

        assertTrue(memory.remember("src", ContentType.SERIES, emptyList()).isEmpty())
        assertEquals(null, memory.get("src", ContentType.SERIES))
        assertEquals(listOf(img(2)), memory.remember("src", ContentType.SERIES, listOf(img(2))))
    }

    @Test
    fun `visuals are kept per source and per section`() {
        val memory = HomeTileArtMemory()
        memory.remember("a", ContentType.MOVIE, listOf(img(1)))

        assertEquals(null, memory.get("b", ContentType.MOVIE))
        assertEquals(null, memory.get("a", ContentType.SERIES))
    }
}
