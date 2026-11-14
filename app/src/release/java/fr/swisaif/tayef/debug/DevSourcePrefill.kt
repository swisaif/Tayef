package fr.swisaif.tayef.debug

import android.content.Context
import fr.swisaif.tayef.data.DevSource

/** Variante release : aucun pré-remplissage, aucune lecture de fichier, aucun code de lecture dans l'APK. */
object DevSourcePrefill {

    @Suppress("UNUSED_PARAMETER")
    suspend fun load(context: Context): DevSource? = null
}

