package fr.swisaif.tayef.domain.catalog

import fr.swisaif.tayef.data.Category

/**
 * Nœud de la hiérarchie des catégories : une catégorie du serveur, ou un regroupement construit localement
 * ([isGroup], repère « Local »). Un nœud avec des [children] ouvre un niveau de sous-catégories ; sans enfant, il ouvre
 * directement ses résultats.
 */
data class CategoryNode(
    val id: String,
    val name: String,
    val children: List<CategoryNode> = emptyList(),
    val isGroup: Boolean = false,
) {
    val hasChildren: Boolean get() = children.isNotEmpty()
}

/**
 * Hiérarchie des catégories **dérivée sans invention** (maître 3.3) :
 * 1. `parent_id` si la source le renseigne et qu'il désigne une catégorie existante ;
 * 2. sinon regroupement par préfixe du nom (`AR | Action`, `FR - Comédie`, `ARABIC: Drame` ; séparateurs `|`, `-`, `:`,
 *    `/`, `>`), seulement quand au moins deux catégories partagent le préfixe ;
 * 3. sinon liste plate.
 *
 * Aucune sous-catégorie n'est jamais créée si la source ne la fournit pas : un regroupement par préfixe est repéré comme
 * local et ne porte que des catégories existantes, avec leur nom exact. L'ordre du serveur est conservé.
 */
object CategoryTree {

    const val GROUP_PREFIX = "local:group:"

    private val SEPARATOR = Regex("""\s*[|:/>]\s*|\s+-\s+""")
    private const val MAX_PREFIX = 14

    fun build(categories: List<Category>): List<CategoryNode> {
        if (categories.isEmpty()) return emptyList()
        val ids = categories.mapTo(HashSet()) { it.id }
        val byParent = categories.filter { validParent(it, ids) != null }
        return if (byParent.isNotEmpty()) fromParents(categories, ids) else fromPrefixes(categories)
    }

    /** Identifiant d'un regroupement local à partir de son préfixe. */
    fun groupId(prefix: String): String = GROUP_PREFIX + prefix

    fun isGroupId(id: String): Boolean = id.startsWith(GROUP_PREFIX)

    /** Retrouve un nœud (à n'importe quel niveau) par identifiant. */
    fun find(nodes: List<CategoryNode>, id: String): CategoryNode? {
        for (node in nodes) {
            if (node.id == id) return node
            find(node.children, id)?.let { return it }
        }
        return null
    }

    /** Identifiants de toutes les catégories du serveur sous ce nœud (lui compris s'il n'est pas un regroupement). */
    fun serverIds(node: CategoryNode): List<String> =
        (if (node.isGroup) emptyList() else listOf(node.id)) + node.children.flatMap { serverIds(it) }

    private fun validParent(category: Category, ids: Set<String>): String? {
        val parent = category.parentId?.trim().orEmpty()
        return parent.takeIf { it.isNotEmpty() && it != "0" && it != category.id && it in ids }
    }

    private fun fromParents(categories: List<Category>, ids: Set<String>): List<CategoryNode> {
        val children = categories.groupBy { validParent(it, ids) }
        fun node(category: Category, seen: Set<String>): CategoryNode {
            val kids = children[category.id].orEmpty().filter { it.id !in seen }
            return CategoryNode(category.id, category.name, kids.map { node(it, seen + category.id) })
        }
        val roots = categories.filter { validParent(it, ids) == null }.map { node(it, emptySet()) }
        // Une boucle de `parent_id` rendrait des catégories inatteignables : elles restent visibles, à plat, jamais perdues.
        val reached = HashSet<String>()
        fun collect(node: CategoryNode) {
            reached += node.id
            node.children.forEach(::collect)
        }
        roots.forEach(::collect)
        val orphans = categories.filter { it.id !in reached }.map { CategoryNode(it.id, it.name) }
        return roots + orphans
    }

    private fun fromPrefixes(categories: List<Category>): List<CategoryNode> {
        val split = categories.map { it to prefixOf(it.name) }
        val shared = split.mapNotNull { it.second }.groupingBy { it }.eachCount().filterValues { it >= 2 }.keys
        if (shared.isEmpty()) return categories.map { CategoryNode(it.id, it.name) }

        // Chaque regroupement prend la place de son premier membre : l'ordre du serveur reste lisible.
        val members = LinkedHashMap<String, MutableList<CategoryNode>>()
        val order = ArrayList<Any>()
        for ((category, prefix) in split) {
            val node = CategoryNode(category.id, category.name)
            if (prefix != null && prefix in shared) {
                if (prefix !in members) {
                    members[prefix] = mutableListOf()
                    order += prefix
                }
                members.getValue(prefix) += node
            } else {
                order += node
            }
        }
        return order.map { entry ->
            if (entry is String) {
                CategoryNode(groupId(entry), entry, members.getValue(entry), isGroup = true)
            } else {
                entry as CategoryNode
            }
        }
    }

    private fun prefixOf(name: String): String? {
        val match = SEPARATOR.find(name) ?: return null
        if (match.range.first == 0) return null
        val prefix = name.substring(0, match.range.first).trim()
        val rest = name.substring(match.range.last + 1).trim()
        if (prefix.isEmpty() || prefix.length > MAX_PREFIX || rest.isEmpty()) return null
        return prefix.uppercase()
    }
}



