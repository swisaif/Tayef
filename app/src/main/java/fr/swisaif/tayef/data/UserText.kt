package fr.swisaif.tayef.data

import android.content.Context
import androidx.annotation.StringRes

/**
 * Textes destinés à l'utilisateur mais produits hors d'un écran (messages d'erreur réseau des ViewModels) : lus dans les
 * ressources du contexte de l'application **dans la langue d'interface choisie** ([AppLanguage]). Avant l'initialisation
 * (tests JVM purs), le texte français de repli est rendu.
 */
object UserText {
    @Volatile
    private var context: Context? = null

    fun attach(context: Context) {
        this.context = context
    }

    fun get(@StringRes id: Int, fallback: String): String = context?.getString(id) ?: fallback
}
