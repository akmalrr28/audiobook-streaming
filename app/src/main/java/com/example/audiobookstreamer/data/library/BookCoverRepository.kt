package com.example.audiobookstreamer.data.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.model.SupportedAudioFormats
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.webdav.WebDavNetworkPool
import com.example.audiobookstreamer.player.BasicAuthInterceptor
import com.example.audiobookstreamer.player.lazymp4.ByteRangeReader
import com.example.audiobookstreamer.player.lazymp4.LazyMp4CoverLoader
import com.example.audiobookstreamer.player.lazymp4.LazyMp4Header
import com.example.audiobookstreamer.player.lazymp4.LazyMp4HeaderParser
import com.example.audiobookstreamer.player.lazymp4.PagedByteRangeReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min

/**
 * Lazily extracts embedded `.m4b` cover art via bounded HTTP Range reads, downsamples to crisp
 * ~320px JPEG thumbnails (~15–35 KB each), and persists them in `filesDir/book_covers/` so they
 * survive audio cache clears and keep storage footprint tiny.
 *
 * All remote extraction is strictly serialized (1 book at a time over shared HTTP/1.1 pool) and
 * yields whenever playback is actively starting/buffering so Koofr is never throttled.
 */
class BookCoverRepository(
    context: Context,
    private val isPlaybackBusy: () -> Boolean
) {
    private val coversDir = File(context.applicationContext.filesDir, COVERS_DIR_NAME).apply {
        if (!exists()) mkdirs()
    }

    private val networkMutex = Mutex()
    private val missingCoverBooks = HashSet<String>()

    private val _coverPaths = MutableStateFlow<Map<String, String>>(emptyMap())
    val coverPaths: StateFlow<Map<String, String>> = _coverPaths.asStateFlow()

    /**
     * Populates [coverPaths] immediately from existing on-disk thumbnails for [bookIds] without
     * touching the network.
     */
    suspend fun loadCachedPaths(bookIds: Collection<String>) = withContext(Dispatchers.IO) {
        val found = HashMap<String, String>()
        for (bookId in bookIds) {
            if (bookId.isBlank()) continue
            val file = coverFileFor(bookId)
            if (file.isFile && file.length() > 0L) {
                found[bookId] = file.absolutePath
            }
        }
        if (found.isNotEmpty()) {
            _coverPaths.update { it + found }
        }
    }

    fun hasCachedCover(bookId: String): Boolean {
        return getCachedCoverPath(bookId) != null
    }

    fun getCachedCoverPath(bookId: String): String? {
        if (bookId.isBlank()) return null
        val file = coverFileFor(bookId)
        return if (file.isFile && file.length() > 0L) file.absolutePath else null
    }

    fun readCachedCoverBytes(bookId: String): ByteArray? {
        if (bookId.isBlank()) return null
        val file = coverFileFor(bookId)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    fun clearMissingMarkers() {
        synchronized(missingCoverBooks) {
            missingCoverBooks.clear()
        }
    }

    /**
     * Extracts and persists cover art using an already-parsed [LazyMp4Header] and [ByteRangeReader]
     * (zero redundant header probe requests when invoked during playback!).
     */
    fun extractFromParsedHeaderSync(
        bookId: String,
        header: LazyMp4Header,
        reader: ByteRangeReader
    ): String? {
        if (bookId.isBlank()) return null
        val targetFile = coverFileFor(bookId)
        if (targetFile.isFile && targetFile.length() > 0L) {
            _coverPaths.update { it + (bookId to targetFile.absolutePath) }
            return targetFile.absolutePath
        }
        val rawBytes = runCatching {
            LazyMp4CoverLoader.loadCoverBytes(header, reader)
        }.onFailure { err ->
            Log.w(TAG, "Cover extract from parsed header failed: ${err.javaClass.simpleName}")
        }.getOrNull() ?: return null

        val savedPath = decodeDownsampleAndSave(rawBytes, targetFile) ?: return null
        _coverPaths.update { it + (bookId to savedPath) }
        Log.i(TAG, "Cached cover thumbnail (${targetFile.length() / 1024} KB) from active playback")
        return savedPath
    }

    /**
     * Persists cover artwork extracted directly from Media3 track metadata (e.g. MP3 ID3 `APIC`)
     * without issuing any additional network request.
     */
    suspend fun saveEmbeddedCoverIfMissing(
        bookId: String,
        imageBytes: ByteArray
    ): String? = withContext(Dispatchers.IO) {
        if (bookId.isBlank() || imageBytes.isEmpty()) return@withContext null
        val targetFile = coverFileFor(bookId)
        if (targetFile.isFile && targetFile.length() > 0L) {
            _coverPaths.update { it + (bookId to targetFile.absolutePath) }
            return@withContext targetFile.absolutePath
        }
        val savedPath = decodeDownsampleAndSave(imageBytes, targetFile) ?: return@withContext null
        _coverPaths.update { it + (bookId to savedPath) }
        Log.i(TAG, "Cached embedded cover thumbnail (${targetFile.length() / 1024} KB) from playback metadata")
        savedPath
    }

    /**
     * Sequentially fetches missing cover thumbnails for [bookIds] over the shared HTTP/1.1 WebDAV
     * pool, yielding cleanly if playback becomes busy.
     */
    suspend fun prefetchMissingCovers(
        bookIds: List<String>,
        settings: WebDavSettings
    ) = withContext(Dispatchers.IO) {
        if (!settings.hasCredentials || bookIds.isEmpty()) return@withContext
        loadCachedPaths(bookIds)

        val pending = bookIds.distinct().filter { id ->
            val remoteUrl = BookIdentity.extractRemoteUrl(id)
            id.isNotBlank() &&
                SupportedAudioFormats.isMp4Container(remoteUrl) &&
                !hasCachedCover(id) &&
                synchronized(missingCoverBooks) { id !in missingCoverBooks }
        }
        if (pending.isEmpty()) return@withContext

        val okHttpClient = WebDavNetworkPool.baseClient.newBuilder()
            .addInterceptor(BasicAuthInterceptor(settingsProvider = { settings }))
            .build()

        for (bookId in pending) {
            if (isPlaybackBusy()) {
                Log.d(TAG, "Pausing library cover prefetch while playback is busy")
                return@withContext
            }
            networkMutex.withLock {
                if (hasCachedCover(bookId) || isPlaybackBusy()) return@withLock
                fetchSingleCoverLocked(bookId, okHttpClient)
            }
        }
    }

    private fun fetchSingleCoverLocked(bookId: String, okHttpClient: OkHttpClient) {
        val targetFile = coverFileFor(bookId)
        val remoteUrl = BookIdentity.extractRemoteUrl(bookId)
        val accountId = BookIdentity.extractAccountId(bookId)
        try {
            val rawReader = OkHttpByteRangeReader(okHttpClient, remoteUrl, accountId)
            val pagedReader = PagedByteRangeReader(rawReader)
            val header = LazyMp4HeaderParser.parse(pagedReader)
            val imageBytes = LazyMp4CoverLoader.loadCoverBytes(header, pagedReader)
            if (imageBytes == null) {
                synchronized(missingCoverBooks) { missingCoverBooks.add(bookId) }
                Log.d(TAG, "No embedded cover art found for book")
                return
            }
            val savedPath = decodeDownsampleAndSave(imageBytes, targetFile)
            if (savedPath != null) {
                _coverPaths.update { it + (bookId to savedPath) }
                Log.i(TAG, "Fetched cover thumbnail (${targetFile.length() / 1024} KB)")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cover prefetch skipped: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun decodeDownsampleAndSave(rawBytes: ByteArray, targetFile: File): String? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        val maxDim = max(rawW, rawH)
        var sampleSize = 1
        while (maxDim / (sampleSize * 2) >= TARGET_THUMBNAIL_PX) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            ?: return null

        val scaled = scaleDownIfNeeded(decoded, TARGET_THUMBNAIL_PX)
        val tempFile = File(coversDir, "${targetFile.name}.tmp")
        return try {
            FileOutputStream(tempFile).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            if (targetFile.exists()) targetFile.delete()
            if (tempFile.renameTo(targetFile)) {
                targetFile.absolutePath
            } else {
                tempFile.delete()
                null
            }
        } catch (e: IOException) {
            tempFile.delete()
            null
        } finally {
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = max(w, h)
        if (longest <= maxDimension) return bitmap
        val ratio = maxDimension.toFloat() / longest.toFloat()
        val targetW = (w * ratio).toInt().coerceAtLeast(1)
        val targetH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun coverFileFor(bookId: String): File {
        return File(coversDir, "${sha256Hex(bookId)}.jpg")
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val v = b.toInt() and 0xFF
                append(HEX[v ushr 4])
                append(HEX[v and 0x0F])
            }
        }
    }

    /**
     * Lightweight bounded OkHttp [ByteRangeReader] reusing [WebDavNetworkPool] HTTP/1.1 sockets.
     */
    private class OkHttpByteRangeReader(
        private val client: OkHttpClient,
        private val url: String,
        private val accountId: String
    ) : ByteRangeReader {

        @Volatile
        private var knownTotalLength: Long = ByteRangeReader.UNKNOWN_LENGTH

        override val totalLength: Long
            get() = knownTotalLength

        override fun readRange(offset: Long, length: Int): ByteArray {
            if (length <= 0) return ByteArray(0)
            val total = knownTotalLength
            val effectiveLen = if (total >= 0L) {
                min(length.toLong(), (total - offset).coerceAtLeast(0L)).toInt()
            } else {
                length
            }
            if (effectiveLen <= 0) return ByteArray(0)

            val endInclusive = offset + effectiveLen.toLong() - 1L
            val request = Request.Builder()
                .url(url)
                .header(BasicAuthInterceptor.HEADER_ACCOUNT_ID, accountId)
                .header("Range", "bytes=$offset-$endInclusive")
                .header("Accept-Encoding", "identity")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code} while reading cover metadata")
                }
                parseTotalLength(response.header("Content-Range"))
                return response.body.bytes()
            }
        }

        private fun parseTotalLength(contentRange: String?) {
            if (knownTotalLength > 0L || contentRange == null) return
            val slash = contentRange.lastIndexOf('/')
            if (slash >= 0 && slash + 1 < contentRange.length) {
                val parsed = contentRange.substring(slash + 1).trim().toLongOrNull()
                if (parsed != null && parsed > 0L) {
                    knownTotalLength = parsed
                }
            }
        }
    }

    private companion object {
        const val TAG = "BookCoverRepository"
        const val COVERS_DIR_NAME = "book_covers"
        const val TARGET_THUMBNAIL_PX = 320
        const val JPEG_QUALITY = 84
        val HEX = "0123456789abcdef".toCharArray()
    }
}
