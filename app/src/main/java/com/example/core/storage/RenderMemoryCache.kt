package com.example.core.storage

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.LruCache

class RenderMemoryCache(initialMaxBytes: Int = 32 * 1024 * 1024) : ComponentCallbacks2 {
    private var maxBytes: Int = initialMaxBytes.coerceIn(4 * 1024 * 1024, 128 * 1024 * 1024)

    private var cache: LruCache<String, Bitmap> = createCache(maxBytes)

    private fun createCache(limitBytes: Int): LruCache<String, Bitmap> {
        return object : LruCache<String, Bitmap>(limitBytes) {
            override fun sizeOf(key: String, value: Bitmap): Int {
                return value.allocationByteCount.coerceAtLeast(1)
            }
        }
    }

    @Synchronized
    fun updateLimitMb(limitMb: Int) {
        val newBytes = (limitMb.coerceIn(8, 128)) * 1024 * 1024
        if (newBytes != maxBytes) {
            maxBytes = newBytes
            cache.evictAll()
            cache = createCache(maxBytes)
        }
    }

    @Synchronized
    fun get(key: String): Bitmap? = cache.get(key)?.takeIf { !it.isRecycled }

    @Synchronized
    fun put(key: String, bitmap: Bitmap) {
        if (!bitmap.isRecycled && bitmap.allocationByteCount <= maxBytes / 2) {
            cache.put(key, bitmap)
        }
    }

    @Synchronized
    fun evictAll() {
        cache.evictAll()
    }

    @Synchronized
    fun currentSizeBytes(): Int = cache.size()

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        ) {
            evictAll()
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            synchronized(this) {
                cache.trimToSize(maxBytes / 2)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        evictAll()
    }
}
