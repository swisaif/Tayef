package fr.swisaif.tayef.ui.search

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import fr.swisaif.tayef.domain.search.VoiceQuery
import java.util.Locale

/**
 * Recherche vocale (ticket #95) par le service de reconnaissance du système (`RecognizerIntent`) : Tayef n'enregistre
 * aucun son et ne demande aucune permission (le service vocal gère le micro lui-même). Sans service sur l'appareil, le
 * bouton micro n'est pas proposé.
 */
object VoiceSearch {

    fun isAvailable(context: Context): Boolean =
        runCatching { context.packageManager.queryIntentActivities(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0).isNotEmpty() }
            .getOrDefault(false)

    fun intent(interfaceLocale: Locale, prompt: String): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, VoiceQuery.languageTag(interfaceLocale))
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
}
