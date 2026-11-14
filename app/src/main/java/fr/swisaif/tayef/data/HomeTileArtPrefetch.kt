package fr.swisaif.tayef.data

import android.content.Context
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Met en **cache disque** les images des tuiles de l'Accueil (ticket #10), avec le chargeur d'images partagé de
 * l'application : à l'affichage, Coil les décode depuis le disque à la taille de la tuile, sans attendre le réseau.
 * Au plus [HomeTileArt.MAX_IMAGES] images par tuile (9 au total) ; pas de cache mémoire (taille d'affichage inconnue ici).
 * Les erreurs sont ignorées : la tuile garde son illustration locale de repli.
 */
object HomeTileArtPrefetch {

    suspend fun prefetch(context: Context, art: Map<ContentType, List<String>>) = coroutineScope {
        val loader = context.imageLoader
        art.values.flatten().distinct().map { url ->
            async {
                runCatching {
                    loader.execute(
                        ImageRequest.Builder(context)
                            .data(url)
                            .memoryCachePolicy(CachePolicy.DISABLED)
                            .build(),
                    )
                }
            }
        }.awaitAll()
    }
}
