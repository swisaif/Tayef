package fr.swisaif.tayef.domain.catalog

/**
 * Recherche approximative (fautes de frappe) sur un ensemble **borné** de candidats : le plein texte (FTS) ne corrige pas
 * les fautes, et la distance d'édition n'est jamais calculée sur tout le catalogue ni à chaque caractère. L'appelant fournit
 * au plus quelques centaines de candidats (début de mot commun, voir `CatalogStore.candidates`) ; ici on ne fait que
 * décider si un titre normalisé correspond à la requête normalisée.
 *
 * Tolérance proportionnelle à la longueur du mot saisi : aucune faute jusqu'à 3 lettres (trop de faux positifs), une de 4
 * à 6, deux au-delà. Un mot saisi correspond à un mot du titre s'il en est le début, ou s'il est à distance bornée du mot
 * entier ou de son début de même longueur (mot encore en cours de frappe).
 */
object FuzzyMatcher {

    fun maxEdits(tokenLength: Int): Int = when {
        tokenLength <= 3 -> 0
        tokenLength <= 6 -> 1
        else -> 2
    }

    /** Tous les mots de [queryTokens] correspondent à un mot de [normalizedTitle]. */
    fun matches(queryTokens: List<String>, normalizedTitle: String): Boolean {
        if (queryTokens.isEmpty()) return false
        val titleTokens = normalizedTitle.split(' ').filter { it.isNotEmpty() }
        return queryTokens.all { q -> titleTokens.any { t -> tokenMatches(q, t) } }
    }

    fun tokenMatches(query: String, token: String): Boolean {
        if (token.startsWith(query)) return true
        val edits = maxEdits(query.length)
        if (edits == 0) return false
        val head = token.take(query.length)
        return distance(query, head, edits) <= edits || distance(query, token, edits) <= edits
    }

    /**
     * Distance de Levenshtein bornée : rend [limit] + 1 dès que la distance dépasse [limit] (sortie anticipée, coût en
     * `O(longueur × limit)`).
     */
    fun distance(a: String, b: String, limit: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
        if (a == b) return 0
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            var rowMin = current[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
                if (current[j] < rowMin) rowMin = current[j]
            }
            if (rowMin > limit) return limit + 1
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length].coerceAtMost(limit + 1)
    }
}

