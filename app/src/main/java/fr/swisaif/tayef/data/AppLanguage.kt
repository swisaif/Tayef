package fr.swisaif.tayef.data

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import java.util.Locale

/**
 * Langue de l'**interface** choisie dans l'en-tête « FR | العربية » (ticket #3, décision D11). Distincte des langues
 * audio et sous-titres du lecteur, qui gardent leurs propres réglages.
 *
 * - Le choix est mémorisé dans des préférences **synchrones** : il doit être connu dès `attachBaseContext`, avant que
 *   l'écran ne soit dessiné (aucune attente, aucun clignotement de langue).
 * - Sans choix enregistré, la langue du système est conservée.
 * - Changer de langue recrée l'activité : la navigation, l'écran courant, la sélection et le focus sont restaurés par
 *   l'état sauvegardé ; l'introduction n'est jamais rejouée (recréation, D20) et aucun catalogue n'est retéléchargé.
 * - L'arabe passe l'interface en RTL (`setLocale` règle aussi le sens de mise en page ; `supportsRtl` dans le manifeste).
 */
enum class AppLanguage(val tag: String) {
    FRENCH("fr"),
    ARABIC("ar"),
    ;

    val isRtl: Boolean get() = this == ARABIC

    companion object {
        private const val PREFS = "tayef_ui"
        private const val KEY = "ui_language"

        fun fromTag(tag: String?): AppLanguage? = entries.firstOrNull { it.tag == tag?.lowercase(Locale.ROOT)?.substringBefore('-') }

        /** Langue enregistrée, `null` si l'utilisateur n'a jamais choisi (langue du système). */
        fun saved(context: Context): AppLanguage? =
            fromTag(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

        fun save(context: Context, language: AppLanguage) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language.tag).apply()
        }

        /** Langue affichée par ce contexte : arabe si sa configuration est arabe, sinon français. */
        fun displayed(context: Context): AppLanguage =
            if (context.resources.configuration.locales[0].language == ARABIC.tag) ARABIC else FRENCH

        /** Contexte de base de l'activité dans la langue enregistrée (inchangé sans choix). */
        fun wrap(base: Context): Context {
            val language = saved(base) ?: return base
            val locale = Locale(language.tag)
            val config = Configuration(base.resources.configuration)
            config.setLocale(locale)
            config.setLayoutDirection(locale)
            return base.createConfigurationContext(config)
        }

        /** Applique [language] : mémorisé puis activité recréée ; rien ne se passe si c'est déjà la langue affichée. */
        fun apply(context: Context, language: AppLanguage) {
            if (displayed(context) == language && saved(context) == language) return
            save(context, language)
            // Textes produits hors des écrans (erreurs réseau) : dans la nouvelle langue sans redémarrer l'application.
            UserText.attach(wrap(context.applicationContext))
            context.findActivity()?.recreate()
        }

        private fun Context.findActivity(): Activity? {
            var current: Context? = this
            while (current is ContextWrapper) {
                if (current is Activity) return current
                current = current.baseContext
            }
            return null
        }
    }
}
