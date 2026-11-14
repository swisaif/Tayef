package fr.swisaif.tayef.ui.common

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.Disposable
import coil.request.ImageRequest

/**
 * Préchargement des images en **cache disque** avec le chargeur Coil partagé (ticket #11) : aucun cache ni chargeur par
 * écran, décodage à la taille d'affichage quand la carte apparaît.
 *
 * - Pas de doublon : une image déjà préchargée (ou en cours) n'est jamais redemandée (mémoire bornée à [MAX_REMEMBERED]).
 * - Un nouvel appel **annule** les préchargements précédents encore en cours (devenus inutiles quand on change de sens
 *   ou que l'on défile vite) ; la concurrence reste bornée par la taille de la fenêtre.
 * - Aucune vidéo, aucun téléchargement du catalogue : seulement les adresses d'images fournies.
 */
class ImagePrefetcher(private val context: Context) {

    private val done = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > MAX_REMEMBERED
    }
    private val inFlight = mutableMapOf<String, Disposable>()

    fun prefetch(urls: List<String>) {
        val wanted = urls.filter { it.isNotBlank() }.distinct()
        // Annulation de ce qui n'est plus demandé.
        inFlight.keys.filter { it !in wanted }.forEach { url -> inFlight.remove(url)?.dispose() }
        wanted.filter { it !in done && it !in inFlight }.forEach { url ->
            val request = ImageRequest.Builder(context)
                .data(url)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .listener(
                    onSuccess = { _, _ ->
                        inFlight.remove(url)
                        done[url] = true
                    },
                    onError = { _, _ -> inFlight.remove(url) },
                    onCancel = { inFlight.remove(url) },
                )
                .build()
            inFlight[url] = context.imageLoader.enqueue(request)
        }
    }

    fun cancelAll() {
        inFlight.values.toList().forEach { it.dispose() }
        inFlight.clear()
    }

    companion object {
        const val MAX_REMEMBERED = 256
    }
}

/** Un préchargeur par écran affiché, annulé quand l'écran disparaît. */
@Composable
fun rememberImagePrefetcher(): ImagePrefetcher {
    val context = LocalContext.current
    val prefetcher = remember(context) { ImagePrefetcher(context.applicationContext) }
    DisposableEffect(prefetcher) { onDispose { prefetcher.cancelAll() } }
    return prefetcher
}
