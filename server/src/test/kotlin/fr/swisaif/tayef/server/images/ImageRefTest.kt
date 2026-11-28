package fr.swisaif.tayef.server.images

import fr.swisaif.tayef.server.catalog.CatalogSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ticket #168 : la référence d'une image désigne un élément du catalogue, jamais une adresse. */
class ImageRefTest {

    @Test
    fun `a reference round-trips, even with an id that has slashes or accents`() {
        listOf("1", "abc-123", "a/b/c", "é/日本?x=1&y=2", "x".repeat(64)).forEach { id ->
            CatalogSection.entries.forEach { section ->
                val ref = ImageRef.of(section, id)
                assertEquals("$section $id", section to id, ImageRef.parse(ref))
                assertTrue("sûre dans un chemin : $ref", ref.all { it.isLetterOrDigit() || it == '-' || it == '_' })
            }
        }
    }

    @Test
    fun `anything that is not one of our references is refused, an address included`() {
        listOf(
            "", "http://example.invalid/x.png", "aHR0cDovL2V4YW1wbGUuaW52YWxpZC94LnBuZw", "????", "bTo", "eDoxMg",
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("l:".toByteArray()),
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("z:12".toByteArray()),
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("l12".toByteArray()),
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(("l:" + "x".repeat(65)).toByteArray()),
            "A".repeat(201),
        ).forEach { assertNull("« $it » ne doit pas être une référence", ImageRef.parse(it)) }
    }
}
