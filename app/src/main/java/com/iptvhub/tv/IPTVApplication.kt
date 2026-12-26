package com.iptvhub.tv

import android.app.Application
import com.bumptech.glide.Glide
import com.bumptech.glide.GlideBuilder
import com.bumptech.glide.load.DecodeFormat
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.iptvhub.tv.data.repository.PreferencesManager

class IPTVApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        PreferencesManager.init(this)
        com.iptvhub.tv.data.repository.WatchHistoryManager.init(this)
        com.iptvhub.tv.data.repository.PlaybackProgressManager.init(this)
        com.iptvhub.tv.data.repository.DownloadManager.init(this)
        com.iptvhub.tv.data.repository.RecordingManager.init(this)
        com.iptvhub.tv.util.LocaleHelper.wrap(this)

        try {
            if (!Glide.isInitialized()) {
                val calculator = com.bumptech.glide.load.engine.cache.MemorySizeCalculator.Builder(this)
                    .setMemoryCacheScreens(1.5f)
                    .setBitmapPoolScreens(1.5f)
                    .build()

                val builder = GlideBuilder()
                    .setMemoryCache(com.bumptech.glide.load.engine.cache.LruResourceCache(calculator.memoryCacheSize.toLong()))
                    .setBitmapPool(com.bumptech.glide.load.engine.bitmap_recycle.LruBitmapPool(calculator.bitmapPoolSize.toLong()))
                    .setDefaultRequestOptions(
                        RequestOptions()
                            .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                            .format(DecodeFormat.PREFER_RGB_565)
                    )
                Glide.init(this, builder)
            }
        } catch (_: Exception) {}
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        try {
            Glide.get(this).trimMemory(level)
        } catch (_: Exception) {}
    }

    override fun onLowMemory() {
        super.onLowMemory()
        try {
            Glide.get(this).clearMemory()
        } catch (_: Exception) {}
    }
}

