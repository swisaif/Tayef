package fr.swisaif.tayef.ui.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import fr.swisaif.tayef.data.ExternalSubtitle
import fr.swisaif.tayef.data.ExternalSubtitles
import fr.swisaif.tayef.domain.progress.ProgressTarget

/**
 * Choix d'un fichier de sous-titres (ticket #94) par le sélecteur de fichiers de l'appareil (`ACTION_GET_CONTENT` :
 * stockage de la box, clé USB, selon ce que l'appareil propose). Sans sélecteur, la ligne « Ajouter un fichier » n'est
 * pas proposée. Aucune recherche en ligne, aucun service tiers.
 */
object SubtitlePicker {

    /** Type demandé au sélecteur : tout fichier (les SRT n'ont pas de type commun) ; le format est vérifié ensuite. */
    const val MIME_ANY = "*/*"

    /**
     * Vrai seulement si une **vraie** application sait choisir un fichier. Android TV installe une application factice
     * (`…frameworkpackagestubs`) qui répond à ces demandes pour n'afficher que « aucune application ne permet d'effectuer
     * cette action » (ticket #144) : elle est ignorée, la ligne n'est alors pas proposée.
     */
    fun isAvailable(context: Context): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_GET_CONTENT).setType(MIME_ANY).addCategory(Intent.CATEGORY_OPENABLE)
        context.packageManager.queryIntentActivities(intent, 0).any { !isStub(it.activityInfo?.packageName) }
    }.getOrDefault(false)

    /** Application factice d'Android TV (`com.android.tv.frameworkpackagestubs`, `com.google.android.tv.frameworkpackagestubs`). */
    internal fun isStub(packageName: String?): Boolean = packageName == null || packageName.endsWith(STUB_SUFFIX)

    private const val STUB_SUFFIX = ".frameworkpackagestubs"

    /** Lit le fichier choisi et l'enregistre pour [target] ; `null` s'il est illisible, trop gros, ni SRT ni VTT. Hors fil principal. */
    fun import(context: Context, uri: Uri, target: ProgressTarget, store: ExternalSubtitles): ExternalSubtitle? =
        runCatching {
            val name = displayName(context, uri)
            context.contentResolver.openInputStream(uri)?.use { store.import(target, name, it) }
        }.getOrNull()

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment
}
