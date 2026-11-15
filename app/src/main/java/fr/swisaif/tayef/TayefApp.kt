package fr.swisaif.tayef

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import fr.swisaif.tayef.data.AppContainer
import fr.swisaif.tayef.data.AppLanguage
import fr.swisaif.tayef.data.ImageStorage
import fr.swisaif.tayef.data.UserText

class TayefApp : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    /** Langue d'interface choisie (ticket #3) : aussi pour les textes produits hors des écrans ([UserText]). */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguage.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        UserText.attach(this)
        container = AppContainer(this)
    }

    /**
     * Images : chargées à la taille affichée (Coil dimensionne la requête sur la zone de la carte, au pixel du canevas de
     * conception) ; mémoire bornée sur un boîtier de 2 Go : cache d'images à 12 % de la mémoire de l'application (le défaut
     * de Coil est de 25 %), bitmaps en RGB565 quand l'image n'a pas de transparence (deux fois moins d'octets : des affiches
     * et des logos de chaînes, sans dégradé fin). Cache disque borné à 64 Mo (ticket #61, voir [ImageStorage]) : le défaut
     * de Coil (2 % du disque, jusqu'à 250 Mo) ferait grossir Tayef sans limite.
     */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient(container.httpClient)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(IMAGE_CACHE_PERCENT).build() }
            .diskCache { ImageStorage.diskCache(cacheDir) }
            .allowRgb565(true)
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()

    private companion object {
        const val IMAGE_CACHE_PERCENT = 0.12
    }
}

