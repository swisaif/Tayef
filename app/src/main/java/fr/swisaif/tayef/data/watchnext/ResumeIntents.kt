package fr.swisaif.tayef.data.watchnext

import android.content.Intent
import fr.swisaif.tayef.domain.watchnext.ResumeLink

/** Lecture du lien de reprise dans une intention reçue : seule la forme exacte `tayef://resume/<jeton>` est acceptée. */
object ResumeIntents {

    /** Le jeton opaque de l'intention, ou `null` si ce n'est pas un lien de reprise valide (autre action, autre lien, paramètres en trop). */
    fun tokenOf(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        val uri = intent.data ?: return null
        return ResumeLink.parse(
            scheme = uri.scheme,
            host = uri.host,
            pathSegments = uri.pathSegments,
            hasQuery = uri.encodedQuery != null,
            hasFragment = uri.encodedFragment != null,
        )
    }
}

