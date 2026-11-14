package fr.swisaif.tayef

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import fr.swisaif.tayef.data.AppContainer

class TayefApp : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient(container.httpClient)
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()
}
