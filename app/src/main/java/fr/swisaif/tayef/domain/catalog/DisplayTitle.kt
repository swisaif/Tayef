package fr.swisaif.tayef.domain.catalog

/**
 * Titre **affiché** d'un contenu (ticket #9) : les préfixes techniques de la source (« AR | », « [FR] », « 4K - »…) sont
 * retirés **seulement s'ils sont reconnus de façon fiable**, et rendus sous forme de badges (langue, puis qualité). Le
 * titre d'origine n'est jamais modifié en base ni pour la recherche : seul l'affichage change.
 *
 * Règle de fiabilité : une étiquette n'est retirée que si elle est **connue** ([LANGUAGES], [QUALITIES]) **et** suivie d'un
 * séparateur (`|`, `:`, `-`, `–`, `]`, `)`) et écrite en majuscules ; au plus [MAX_TAGS] étiquettes en tête ; un titre qui deviendrait vide est
 * rendu tel quel. Les codes de pays (TN, MA…) ne sont jamais retirés (ce ne sont ni une langue ni une qualité).
 */
data class DisplayTitle(val text: String, val badges: List<String>) {

    companion object {
        const val MAX_TAGS = 3

        val LANGUAGES = setOf("AR", "FR", "EN", "TR", "ES", "DE", "IT", "VF", "VFF", "VOSTFR", "VO", "MULTI")
        val QUALITIES = setOf("4K", "UHD", "FHD", "HD", "SD", "HEVC")

        private val LEADING_TAG = Regex("""^\s*[\[(|]?\s*([A-Za-z0-9]{2,6})\s*[\])|:\-–]+\s*""")

        fun of(raw: String): DisplayTitle {
            var rest = raw
            val languages = mutableListOf<String>()
            val qualities = mutableListOf<String>()
            repeat(MAX_TAGS) {
                val match = LEADING_TAG.find(rest) ?: return@repeat
                val written = match.groupValues[1]
                val tag = written.uppercase()
                // Étiquette technique écrite en majuscules seulement : « It: Chapter Two » garde son titre.
                if (written != tag) return finish(raw, rest, languages, qualities)
                when (tag) {
                    in LANGUAGES -> languages += tag
                    in QUALITIES -> qualities += tag
                    else -> return finish(raw, rest, languages, qualities)
                }
                rest = rest.substring(match.range.last + 1)
            }
            return finish(raw, rest, languages, qualities)
        }

        private fun finish(raw: String, rest: String, languages: List<String>, qualities: List<String>): DisplayTitle {
            val text = rest.trim()
            if (text.isEmpty()) return DisplayTitle(raw.trim(), emptyList())
            return DisplayTitle(text, (languages + qualities).distinct())
        }
    }
}
