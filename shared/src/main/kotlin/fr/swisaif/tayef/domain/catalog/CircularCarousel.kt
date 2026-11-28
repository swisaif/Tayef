package fr.swisaif.tayef.domain.catalog

/**
 * Navigation circulaire du carrousel des grands groupes (ticket #4), sans liste infinie : un indice courant dans
 * `0 until size`, Droite / Gauche passent au suivant / précédent, la dernière carte mène à la première et inversement.
 * Avec une seule carte, rien ne bouge (pas de fausse boucle) ; sans carte, l'indice est 0.
 */
object CircularCarousel {

    /** Cartes voisines affichées de chaque côté de la carte centrale, au plus. */
    const val RADIUS = 2

    fun next(index: Int, size: Int): Int = if (size <= 1) 0 else (index.coerceIn(0, size - 1) + 1) % size

    fun previous(index: Int, size: Int): Int = if (size <= 1) 0 else (index.coerceIn(0, size - 1) - 1 + size) % size

    /**
     * Cartes à dessiner autour de [center] : paires (décalage par rapport au centre, indice), du plus à gauche au plus à
     * droite. Chaque carte n'apparaît **qu'une fois** : avec 2 cartes, la seconde n'est montrée qu'à droite (aucune boucle
     * visible) ; avec 3 ou plus, au plus [radius] voisines de chaque côté, sans répéter une carte.
     */
    fun visible(center: Int, size: Int, radius: Int = RADIUS): List<Pair<Int, Int>> {
        if (size <= 0) return emptyList()
        val c = center.coerceIn(0, size - 1)
        val others = size - 1
        val left = minOf(radius, others / 2)
        val right = minOf(radius, others - left)
        return (-left..right).map { offset -> offset to Math.floorMod(c + offset, size) }
    }
}
