package fr.swisaif.tayef.ui.splash

import android.content.Context
import android.provider.Settings

/**
 * Animations désactivées ou réduites par l'utilisateur : l'échelle des animations ou des transitions du système vaut 0
 * (« Supprimer les animations »). L'introduction affiche alors une image fixe, sans reflet, lueur ni fondu.
 */
fun isReducedMotion(context: Context): Boolean {
    val resolver = context.contentResolver
    return listOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE)
        .any { Settings.Global.getFloat(resolver, it, 1f) == 0f }
}
