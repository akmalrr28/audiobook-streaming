package com.example.audiobookstreamer.desktop.streaming

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.model.SupportedAudioFormats
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.player.lazymp4.LazyMp4CoverLoader
import com.example.audiobookstreamer.player.lazymp4.LazyMp4HeaderCache
import com.example.audiobookstreamer.player.lazymp4.LazyMp4HeaderParser
import com.example.audiobookstreamer.player.lazymp4.PagedByteRangeReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Extracts and caches embedded MP4/M4B cover art on Windows Desktop using `:core`'s
 * [LazyMp4HeaderParser] and [LazyMp4CoverLoader], pausing automatically whenever playback
 * is actively loading or buffering.
 */
class DesktopBookCoverRepository(
    private val coversDir: File,
    private val diskCache: DesktopDiskRangeCache,
    private val headerCache: LazyMp4HeaderCache,
    private val isPlaybackBusy: () -> Boolean
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val attemptedNoCover = ConcurrentHashMap.newKeySet<String>()
    private val _coverPaths = MutableStateFlow<Map<String, String>>(emptyMap())
    val coverPaths: StateFlow<Map<String, String>> = _coverPaths.asStateFlow()

    private var prefetchJob: Job? = null

    init {
        coversDir.mkdirs()
    }

    fun coverFileFor(bookId: String): File {
        val hex = MessageDigest.getInstance("SHA-256")
            .digest(bookId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(coversDir, "$hex.img")
    }

    fun getExistingCoverPath(bookId: String): String? {
        if (bookId.isBlank()) return null
        val file = coverFileFor(bookId)
        return if (file.isFile && file.length() > 0L) file.absolutePath else null
    }

    fun seedFromDisk(books: List<WebDavItem>) {
        val found = HashMap<String, String>()
        for (book in books) {
            getExistingCoverPath(book.bookId)?.let { found[book.bookId] = it }
        }
        if (found.isNotEmpty()) {
            _coverPaths.value = _coverPaths.value + found
        }
    }

    fun prefetchMissingCovers(books: List<WebDavItem>) {
        seedFromDisk(books)
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            for (book in books) {
                if (book.isDirectory || !SupportedAudioFormats.isMp4Container(book.name)) continue
                if (getExistingCoverPath(book.bookId) != null || attemptedNoCover.contains(book.bookId)) continue

                while (isPlaybackBusy()) {
                    delay(800L)
                }

                try {
                    fetchCoverForBook(book)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    CoreLogger.w(TAG, "Cover prefetch skipped for ${book.name}: ${t.message}")
                }
            }
        }
    }

    fun saveCoverBytes(bookId: String, bytes: ByteArray): String? {
        if (bookId.isBlank() || bytes.isEmpty()) return null
        return runCatching {
            coversDir.mkdirs()
            val target = coverFileFor(bookId)
            val tmp = File(coversDir, "${target.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
            _coverPaths.value = _coverPaths.value + (bookId to target.absolutePath)
            target.absolutePath
        }.getOrNull()
    }

    private fun fetchCoverForBook(book: WebDavItem) {
        val rawReader = OkHttpCachedByteRangeReader(diskCache, book.url, book.accountId)
        val pagedReader = PagedByteRangeReader(rawReader)
        val header = headerCache.get(book.bookId) ?: LazyMp4HeaderParser.parse(pagedReader).also { parsed ->
            headerCache.put(book.bookId, parsed)
        }
        val coverBytes = LazyMp4CoverLoader.loadCoverBytes(header, pagedReader)
        if (coverBytes != null && coverBytes.isNotEmpty()) {
            saveCoverBytes(book.bookId, coverBytes)
        } else {
            attemptedNoCover.add(book.bookId)
        }
    }

    private companion object {
        const val TAG = "DesktopBookCoverRepo"
    }
}
