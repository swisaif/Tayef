package fr.swisaif.tayef.domain.catalog

/**
 * Éléments dont l'image est préchargée (ticket #11) : une **petite portion dans le sens du défilement**, jamais le
 * catalogue. Vers le bas (ou au premier affichage) : les [AHEAD] éléments qui suivent le dernier visible ; vers le haut : les
 * [AHEAD] qui précèdent le premier visible. Bornée par le nombre d'éléments déjà chargés ([loaded]) : la pagination n'est
 * jamais déclenchée pour précharger une image.
 */
object ImagePrefetchWindow {

    /** Deux rangées d'affiches (4 colonnes). */
    const val AHEAD = 8

    fun indices(firstVisible: Int, lastVisible: Int, previousFirst: Int?, loaded: Int, ahead: Int = AHEAD): IntRange {
        if (loaded <= 0 || lastVisible < firstVisible || ahead <= 0) return IntRange.EMPTY
        val upward = previousFirst != null && firstVisible < previousFirst
        return if (upward) {
            (firstVisible - ahead).coerceAtLeast(0) until firstVisible.coerceAtMost(loaded)
        } else {
            (lastVisible + 1) until (lastVisible + 1 + ahead).coerceAtMost(loaded)
        }
    }
}
