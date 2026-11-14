package fr.swisaif.tayef.data

/**
 * Coordonnées de la source de test locale du propriétaire (D9, maître 2.2), lues **seulement** dans le build debug depuis le
 * stockage privé de l'application. Ce type ne porte aucune valeur : il est rempli à l'exécution par l'implémentation debug
 * (`fr.swisaif.tayef.debug.DevSourcePrefill`) et reste vide en release.
 */
data class DevSource(val server: String, val username: String, val password: String) {
    /** Jamais de secret dans un journal : la représentation texte est masquée. */
    override fun toString(): String = "DevSource(***)"
}

