package fr.swisaif.tayef.data.db

import fr.swisaif.tayef.data.ContentType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest

/**
 * Garde-fou du ticket #132 : une ligne inchangée garde ses colonnes calculées tant que [DerivedColumns.RULES_VERSION] ne
 * change pas. Ce test calcule ces colonnes sur des titres fictifs variés et compare leur empreinte à celle attendue pour la
 * version actuelle : s'il échoue, une règle a changé ; augmenter `RULES_VERSION` et ajouter ici l'empreinte de la nouvelle
 * version (la synchronisation suivante recalculera alors tout le catalogue une fois).
 */
class DerivedColumnsTest {

    private val expected = mapOf(
        1 to "0de9ddd760ffe557",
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
                val language = DerivedColumns.language(type, title)
                add(listOf(type, title, DerivedColumns.normTitle(title), language, DerivedColumns.variantKey(type, title), DerivedColumns.rank(type, language)).joinToString("\u0001"))
            }
            for (rating in ratings) add("rating\u0001$rating\u0001${DerivedColumns.ratingScore(rating)}")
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
}
