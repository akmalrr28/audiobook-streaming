package com.example.audiobookstreamer.player

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Manages a singleton Media3 [SimpleCache] inside internal app cache storage (`cacheDir/media_cache`)
 * with configurable LRU eviction limits (100–200 MB, default 150 MB).
 */
@OptIn(UnstableApi::class)
class MediaCacheManager(context: Context) {

    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.cacheDir, CACHE_DIR_NAME)
    private val databaseProvider by lazy { StandaloneDatabaseProvider(appContext) }
    private val lock = Any()

    @Volatile
    private var simpleCache: SimpleCache? = null
    private var configuredLimitMb: Int = CacheConfig.DEFAULT_CACHE_MB

    private val _cacheSizeBytes = MutableStateFlow(computeDirectoryBytes(cacheDir))
    val cacheSizeBytes: StateFlow<Long> = _cacheSizeBytes.asStateFlow()

    fun getOrCreateCache(maxCacheMb: Int): SimpleCache = synchronized(lock) {
        val clampedMb = CacheConfig.clampCacheMb(maxCacheMb)
        val existing = simpleCache
        if (existing != null) {
            refreshCacheSizeLocked()
            return@synchronized existing
        }

        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val evictor = LeastRecentlyUsedCacheEvictor(CacheConfig.toBytes(clampedMb))
        val created = SimpleCache(cacheDir, evictor, databaseProvider)
        simpleCache = created
        configuredLimitMb = clampedMb
        refreshCacheSizeLocked()
        Log.i(TAG, "SimpleCache initialized at internal cacheDir (limit=${clampedMb}MB)")
        return@synchronized created
    }

    fun reconfigureIfIdle(newMaxCacheMb: Int, isPlayerActive: Boolean): Boolean = synchronized(lock) {
        val clampedMb = CacheConfig.clampCacheMb(newMaxCacheMb)
        if (simpleCache == null || configuredLimitMb == clampedMb || isPlayerActive) {
            return@synchronized false
        }
        releaseLocked()
        getOrCreateCache(clampedMb)
        return@synchronized true
    }

    fun clearAllCache(): Long = synchronized(lock) {
        val hadActiveCache = simpleCache != null
        val previousLimit = configuredLimitMb
        if (hadActiveCache) {
            releaseLocked()
        }
        runCatching {
            SimpleCache.delete(cacheDir, databaseProvider)
        }.onFailure { err ->
            Log.w(TAG, "SimpleCache.delete failed, falling back to directory delete: ${err.message}")
        }
        if (cacheDir.exists()) {
            cacheDir.deleteRecursively()
        }
        cacheDir.mkdirs()

        if (hadActiveCache) {
            getOrCreateCache(previousLimit)
        } else {
            _cacheSizeBytes.value = 0L
        }
        Log.i(TAG, "Disk cache cleared")
        return@synchronized _cacheSizeBytes.value
    }

    fun refreshCacheSize(): Long = synchronized(lock) {
        refreshCacheSizeLocked()
    }

    fun release() = synchronized(lock) {
        releaseLocked()
    }

    private fun releaseLocked() {
        simpleCache?.let { cache ->
            runCatching { cache.release() }
        }
        simpleCache = null
    }

    private fun refreshCacheSizeLocked(): Long {
        val bytes = simpleCache?.cacheSpace ?: computeDirectoryBytes(cacheDir)
        _cacheSizeBytes.value = bytes.coerceAtLeast(0L)
        return _cacheSizeBytes.value
    }

    private fun computeDirectoryBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { file ->
            if (file.isFile) {
                total += file.length()
            }
        }
        return total
    }

    private companion object {
        const val TAG = "MediaCacheManager"
        const val CACHE_DIR_NAME = "media_cache"
    }
}
