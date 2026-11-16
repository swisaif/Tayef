package fr.swisaif.tayef.data.db

import fr.swisaif.tayef.data.CatalogItem
import fr.swisaif.tayef.data.ContentType
import fr.swisaif.tayef.domain.catalog.CategoryCover
import fr.swisaif.tayef.domain.catalog.ChannelVariants
import fr.swisaif.tayef.domain.catalog.ContentLanguage
import fr.swisaif.tayef.domain.catalog.SearchTextNormalizer
import fr.swisaif.tayef.domain.catalog.TitleVersions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest
import java.util.Random

/**
 * Garde-fou du ticket #132 : une ligne inchangée garde ses colonnes calculées tant que [DerivedColumns.RULES_VERSION] ne
 * change pas. Ce test calcule ces colonnes sur des titres fictifs variés et compare leur empreinte à celle attendue pour la
 * version actuelle : s'il échoue, une règle a changé ; augmenter `RULES_VERSION` et ajouter ici l'empreinte de la nouvelle
 * version (la synchronisation suivante recalculera alors tout le catalogue une fois).
 *
 * Ticket #134 : le calcul groupé ([DerivedColumns.compute]) et réparti ([DerivedColumns.computeAll]) rend exactement les
 * valeurs des règles prises une à une.
 */
class DerivedColumnsTest {

    private val expected = mapOf(
        1 to "0de9ddd760ffe557",
        // Mêmes règles, calcul réécrit (#134) : même empreinte.
        2 to "0de9ddd760ffe557",
    )

    private val titles = listOf(
        "FR - Le Grand Voyage", "EN | The Last Road", "AR: الرحلة الكبيرة", "DE - Élégie", "[IT] La Notte", "4K | ES | El Rey",
        "IT: Chapter Two", "KH - مسلسل الخليج", "TN | Nationale 1", "Netflix | VF | Dune 2", "VOSTFR - Ombre", "De - Titre",
        "beIN SPORTS 1 HD", "BEIN SPORTS 1 FHD", "TF1 HD", "TF1 (backup)", "France 24 Arabic", "MBC 1 ᴴᴰ", "Canal+ Cinéma 4K",
        "Ça m'intéresse", "L'Âge de glace", "Œuvre ﻻ", "الجزيرة الوثائقية", "   ", "",
    )
    private val ratings = listOf(null, "", "0", "7", "7.5", "8,2", "10", "abc", "-1", "4.25")

    private fun fingerprint(): String {
        val lines = buildList {
            for (type in ContentType.entries) for (title in titles) {
                val v = DerivedColumns.compute(type, title, null)
                add(listOf(type, title, v.normTitle, v.language, v.variantKey, DerivedColumns.rank(type, v.language)).joinToString("\u0001"))
            }
            for (rating in ratings) add("rating\u0001$rating\u0001${DerivedColumns.compute(ContentType.MOVIE, "", rating).ratingScore}")
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(lines.joinToString("\n").toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    @Test
    fun `the computed columns rules match their recorded version`() {
        assertEquals(
            "Une règle des colonnes calculées a changé : augmenter DerivedColumns.RULES_VERSION et ajouter son empreinte ici.",
            expected[DerivedColumns.RULES_VERSION],
            fingerprint(),
        )
    }

    /** Titres fictifs : étiquettes, qualités, accents, arabe, chiffres, ponctuation, au hasard (graine fixe). */
    private fun corpus(size: Int): List<CatalogItem> {
        val rnd = Random(7)
        val heads = listOf("FR - ", "EN | ", "AR: ", "DE - ", "[IT] ", "4K | ES | ", "IT: ", "KH - ", "TN | ", "VF | ", "De - ", "", "", "")
        val words = listOf("Le", "grand", "VOYAGE", "élégie", "ça", "œuvre", "HD", "FHD", "4K", "1080p", "الرحلة", "الكبيرة", "مسلسل", "٢٠٢٤", "2024", "(VF)", "-", "|", "Σ", "İstanbul")
        return (1..size).map { i ->
            val title = heads[rnd.nextInt(heads.size)] + (1..(1 + rnd.nextInt(4))).joinToString(" ") { words[rnd.nextInt(words.size)] }
            val rating = listOf(null, "", "7.5", "8,2", "abc", "${rnd.nextInt(10)}")[rnd.nextInt(6)]
            CatalogItem(id = "$i", title = title, image = null, type = ContentType.MOVIE, rating = rating)
        }
    }

    @Test
    fun `the grouped computation gives the values of each rule taken alone`() {
        for (item in corpus(5_000)) for (type in ContentType.entries) {
            val v = DerivedColumns.compute(type, item.title, item.rating)
            val language = if (type == ContentType.LIVE) null else ContentLanguage.of(item.title)
            val key = if (type == ContentType.LIVE) ChannelVariants.keyOf(item.title) else TitleVersions.keyOf(item.title)
            assertEquals(item.title, DerivedColumns.Values(SearchTextNormalizer.normalize(item.title), language, key, CategoryCover.ratingScore(item.rating)), v)
        }
    }

    @Test
    fun `the parallel computation keeps the order and the values of the sequential one`() = runBlocking<Unit> {
        val items = corpus(3_001)
        for (type in ContentType.entries) {
            val sequential = DerivedColumns.computeAll(type, items, workers = 1)
            assertEquals(sequential, DerivedColumns.computeAll(type, items, workers = 4, dispatcher = Dispatchers.Default))
            assertEquals(items.map { DerivedColumns.compute(type, it.title, it.rating) }, sequential)
        }
    }
}
