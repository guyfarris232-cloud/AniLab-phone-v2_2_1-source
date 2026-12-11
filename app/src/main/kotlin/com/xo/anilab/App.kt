package com.xo.anilab

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.xo.anilab.data.Api
import com.xo.anilab.data.DownloadStore

class App : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        Api.init(this)
        DownloadStore.init(this)
        DownloadStore.normalizeInterrupted()   // anything still "running" was cut off by a kill/crash
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .crossfade(180)
        .allowRgb565(true)
        .respectCacheHeaders(false)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("img"))
                .maxSizeBytes(200L * 1024 * 1024)
                .build()
        }
        .build()
}
