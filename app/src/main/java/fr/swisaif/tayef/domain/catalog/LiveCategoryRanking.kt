package fr.swisaif.tayef.domain.catalog

/** Groupes de l'ordre LIVE (D18), du premier au dernier. */
enum class LiveGroup { TUNISIAN, BEIN, SPORT_EVENT, OTHER }

/** Groupe d'une catégorie ; [eventIndex] n'a de sens que pour [LiveGroup.SPORT_EVENT] (rang dans la table de règles). */
data class LiveClassification(val group: LiveGroup, val eventIndex: Int = 0)

/**
 * Table de règles de données du classement LIVE (maître 3.18) : extensible sans toucher à l'algorithme.
 *
 * Les motifs sont normalisés comme la recherche (casse, accents, harakat, tatweel, ponctuation, espaces) et comparés
 * **par jeton ou expression complète** : un motif ne se déclenche jamais comme simple sous-chaîne. Un motif d'un seul
 * jeton doit compter au moins [MIN_SINGLE_TOKEN_LENGTH] caractères ; les motifs courts ou ambigus (« TN », « بين »)
 * sont donc refusés.
 *
 * @param sportEvents un élément par événement ; la position dans la liste fixe l'ordre des événements dans le groupe.
 */
class LiveCategoryRules(
    tunisian: List<String>,
    bein: List<String>,
    sportEvents: List<List<String>>,
) {
    private val tunisianPatterns = compile(tunisian)
    private val beinPatterns = compile(bein)
    private val eventPatterns = sportEvents.map { compile(it) }

    /** Premier groupe gagnant dans l'ordre tunisien → beIN → événements sportifs → autres. */
    fun classify(categoryName: String): LiveClassification {
        val tokens = SearchTextNormalizer.tokens(categoryName)
        if (tunisianPatterns.any { tokens.containsSequence(it) }) return LiveClassification(LiveGroup.TUNISIAN)
        if (beinPatterns.any { tokens.containsSequence(it) }) return LiveClassification(LiveGroup.BEIN)
        eventPatterns.forEachIndexed { index, patterns ->
            if (patterns.any { tokens.containsSequence(it) }) return LiveClassification(LiveGroup.SPORT_EVENT, index)
        }
        return LiveClassification(LiveGroup.OTHER)
    }

    private fun compile(patterns: List<String>): List<List<String>> = patterns.map { raw ->
        val tokens = SearchTextNormalizer.tokens(raw)
        require(tokens.isNotEmpty()) { "Motif vide : « $raw »" }
        require(tokens.size > 1 || tokens.single().length >= MIN_SINGLE_TOKEN_LENGTH) {
            "Motif trop court ou ambigu : « $raw »"
        }
        tokens
    }

    private fun List<String>.containsSequence(sequence: List<String>): Boolean {
        if (sequence.size > size) return false
        for (start in 0..size - sequence.size) {
            if (sequence.indices.all { this[start + it] == sequence[it] }) return true
        }
        return false
    }

    companion object {
        const val MIN_SINGLE_TOKEN_LENGTH = 4

        /** Règles françaises, arabes et anglaises. Aucune date : le classement est le même tous les jours. */
        val DEFAULT = LiveCategoryRules(
            tunisian = listOf(
                "Tunisie", "Tunisien", "Tunisienne", "Tunisiens", "Tunisiennes", "Tunisia", "Tunisian",
                "تونس", "تونسية", "تونسي", "التونسية",
            ),
            bein = listOf(
                "beIN", "beINSports", "beIN Sports", "bein sport",
                "بي ان سبورت", "بي إن سبورت", "بي ان سبورتس", "بين سبورت", "بين سبورتس",
            ),
            sportEvents = listOf(
                listOf("Coupe du monde", "World Cup", "Worldcup", "Mondial", "Mundial", "كأس العالم"),
                listOf("Ligue des champions", "Champions League", "دوري أبطال أوروبا", "دوري الأبطال"),
                listOf("Ligue Europa", "Europa League", "الدوري الأوروبي"),
                listOf("Coupe d'Afrique des nations", "Africa Cup of Nations", "كأس أمم أفريقيا", "كأس أفريقيا"),
                listOf("Coupe arabe", "Arab Cup", "كأس العرب"),
                listOf("Jeux olympiques", "Olympic Games", "Olympics", "الألعاب الأولمبية"),
            ),
        )
    }
}

/**
 * Ordre fixe des catégories LIVE : chaînes tunisiennes, beIN Sports, événements sportifs, puis les autres (D18).
 *
 * - groupes 1, 2 et 4 dans l'ordre du serveur (tri stable) ; groupe 3 dans l'ordre de la table, puis du serveur ;
 * - noms et identifiants du serveur conservés : on ne renomme, ne fusionne ni ne crée rien ;
 * - une catégorie n'apparaît qu'une fois (unicité par identifiant) ;
 * - hiérarchie fournie par la source (`parent_id`) : le parent prend le meilleur rang de ses descendants, les enfants
 *   sont classés entre eux ;
 * - aucun libellé « en cours » : le classement ne dépend jamais de la date du jour.
 */
object LiveCategoryRanking {

    private data class Rank(val group: Int, val event: Int) : Comparable<Rank> {
        override fun compareTo(other: Rank): Int =
            if (group != other.group) group.compareTo(other.group) else event.compareTo(other.event)
    }

    private class Entry<T>(val item: T, val serverIndex: Int, val rank: Rank)

    fun <T> rank(
        categories: List<T>,
        id: (T) -> String,
        name: (T) -> String,
        parentId: (T) -> String? = { null },
        rules: LiveCategoryRules = LiveCategoryRules.DEFAULT,
    ): List<T> {
        val seen = HashSet<String>()
        val entries = categories.filter { seen.add(id(it)) }.mapIndexed { index, item ->
            val c = rules.classify(name(item))
            Entry(item, index, Rank(c.group.ordinal, if (c.group == LiveGroup.SPORT_EVENT) c.eventIndex else 0))
        }
        val byId = entries.associateBy { id(it.item) }

        fun parentOf(entry: Entry<T>): Entry<T>? {
            val raw = parentId(entry.item)?.trim()
            if (raw.isNullOrEmpty() || raw == "0" || raw == id(entry.item)) return null
            return byId[raw]
        }

        val children = entries.mapNotNull { e -> parentOf(e)?.let { id(it.item) to e } }
            .groupBy({ it.first }, { it.second })
        val roots = entries.filter { parentOf(it) == null }

        val best = HashMap<String, Rank>()
        val visiting = HashSet<String>()
        fun bestRank(entry: Entry<T>): Rank {
            val key = id(entry.item)
            best[key]?.let { return it }
            // Cycle de parenté : on s'arrête sur le rang propre du membre déjà en cours de calcul.
            if (!visiting.add(key)) return entry.rank
            val rank = children[key].orEmpty().fold(entry.rank) { acc, child -> minOf(acc, bestRank(child)) }
            visiting.remove(key)
            best[key] = rank
            return rank
        }

        val order = Comparator<Entry<T>> { a, b ->
            val byRank = bestRank(a).compareTo(bestRank(b))
            if (byRank != 0) byRank else a.serverIndex.compareTo(b.serverIndex)
        }

        val result = ArrayList<T>(entries.size)
        val emitted = HashSet<String>()
        fun emit(entry: Entry<T>) {
            if (!emitted.add(id(entry.item))) return
            result += entry.item
            children[id(entry.item)].orEmpty().sortedWith(order).forEach(::emit)
        }
        roots.sortedWith(order).forEach(::emit)
        // Cycles de parenté (source incohérente) : jamais de catégorie perdue, ordre du serveur.
        entries.forEach(::emit)
        return result
    }
}
