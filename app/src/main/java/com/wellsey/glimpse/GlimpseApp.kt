package com.wellsey.glimpse

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.ImageDecoderDecoder
import com.wellsey.glimpse.data.ThumbFetcher
import com.wellsey.glimpse.data.ThumbKeyer
import org.osmdroid.config.Configuration
import java.io.File

class GlimpseApp : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        com.wellsey.glimpse.ui.theme.Look.init(this)
        com.wellsey.glimpse.data.immich.Immich.init(this)
        com.wellsey.glimpse.data.immich.Backup.init(this)
        com.wellsey.glimpse.ai.Models.init(this)
        com.wellsey.glimpse.ai.SmartIndex.init(this)
        com.wellsey.glimpse.ai.People.init(this)
        // OpenStreetMap asks every app to identify itself; tiles are cached in app storage.
        val osm = Configuration.getInstance()
        osm.setUserAgentValue(packageName)
        osm.setOsmdroidBasePath(File(cacheDir, "osmdroid"))
        osm.setOsmdroidTileCache(File(cacheDir, "osmdroid/tiles"))
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                add(com.wellsey.glimpse.data.immich.ImmichThumbMapper())
                add(ThumbFetcher.Factory())
                add(ThumbKeyer())
                add(ImageDecoderDecoder.Factory()) // animated GIF / WebP / HEIF
            }
            // Photos from the Immich server: sign-in added automatically, kept in the disk cache.
            .okHttpClient { com.wellsey.glimpse.data.immich.Immich.http }
            .respectCacheHeaders(false)
            .crossfade(150)
            .build()
}
