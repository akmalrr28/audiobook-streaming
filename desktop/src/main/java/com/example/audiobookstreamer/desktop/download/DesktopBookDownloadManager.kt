package com.example.audiobookstreamer.desktop.download

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.download.DownloadFileNameSanitizer
import com.example.audiobookstreamer.data.download.DownloadProgress
import com.example.audiobookstreamer.data.download.DownloadStatus
import com.example.audiobookstreamer.data.download.DownloadedBookRecord
import com.example.audiobookstreamer.data.download.LocalAudioFileCandidate
import com.example.audiobookstreamer.data.download.LocalBookMatcher
import com.example.audiobookstreamer.data.download.WebDavBookDownloader
import com.example.audiobookstreamer.data.model.SupportedAudioFormats
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.desktop.data.DesktopAppPaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.awt.Desktop
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages full offline audiobook downloads on Windows Desktop:
 * - Default directory: `%USERPROFILE%\Music\Audiobook Streamer` (directly visible in File Explorer).
 * - Custom directory: user-configurable in Settings, persisted in `download_config.json`.
 * - Never modifies or deletes remote files on WebDAV/Koofr.
 */
class DesktopBookDownloadManager(
    private val paths: DesktopAppPaths,
    private val settingsProvider: () -> WebDavSettings,
    private val downloader: WebDavBookDownloader = WebDavBookDownloader()
) : Closeable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val indexLock = Any()

    private val _customDirPath = MutableStateFlow(loadCustomDirPath())
    private val _downloadDirectory = MutableStateFlow(resolveEffectiveDir(_customDirPath.value))
    val downloadDirectory: StateFlow<File> = _downloadDirectory.asStateFlow()

    private val _hasCustomDirectory = MutableStateFlow(_customDirPath.value.isNotBlank())
    val hasCustomDirectory: StateFlow<Boolean> = _hasCustomDirectory.asStateFlow()

    private val _downloadedBooks = MutableStateFlow<Map<String, DownloadedBookRecord>>(emptyMap())
    val downloadedBooks: StateFlow<Map<String, DownloadedBookRecord>> = _downloadedBooks.asStateFlow()

    private val _activeDownloads = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val activeDownloads: StateFlow<Map<String, DownloadProgress>> = _activeDownloads.asStateFlow()

    private val downloadJobs = ConcurrentHashMap<String, Job>()
    @Volatile
    private var lastCatalogSnapshot: List<WebDavItem> = emptyList()
    private var rescanJob: Job? = null

    init {
        scope.launch {
            val loaded = loadIndexFromDisk()
            val validated = loaded.filterValues { rec ->
                val file = File(rec.localLocation)
                file.isFile && file.length() > 0L
            }
            if (validated.size != loaded.size) {
                saveIndexToDisk(validated)
            }
            _downloadedBooks.value = validated
        }
    }

    fun resolveLocalFile(bookId: String): File? {
        val record = _downloadedBooks.value[bookId] ?: return null
        val file = File(record.localLocation)
        if (file.isFile && file.length() > 0L) {
            return file
        }
        removeIndexEntry(bookId)
        return null
    }

    fun setDownloadDirectory(directory: File?) {
        val normalizedPath = directory?.absolutePath?.trim().orEmpty()
        saveCustomDirPath(normalizedPath)
        _customDirPath.value = normalizedPath
        _hasCustomDirectory.value = normalizedPath.isNotBlank()
        _downloadDirectory.value = resolveEffectiveDir(normalizedPath)
        rescanLastCatalog()
    }

    /**
     * Scans both the active download directory (custom or default) and the default downloads
     * folder to automatically detect audiobooks copied onto this PC outside the app.
     */
    fun rescanLocalDownloads(catalogBooks: List<WebDavItem>) {
        if (catalogBooks.isNotEmpty()) {
            lastCatalogSnapshot = catalogBooks
        }
        val snapshot = lastCatalogSnapshot
        if (snapshot.isEmpty()) return

        rescanJob?.cancel()
        rescanJob = scope.launch {
            rescanLocalDownloadsSync(snapshot)
        }
    }

    internal fun rescanLocalDownloadsSync(catalogBooks: List<WebDavItem>) {
        if (catalogBooks.isNotEmpty()) {
            lastCatalogSnapshot = catalogBooks
        }
        val snapshot = lastCatalogSnapshot
        if (snapshot.isEmpty()) return

        val validExisting = _downloadedBooks.value.filterValues { rec ->
            val file = File(rec.localLocation)
            file.isFile && file.length() > 0L
        }
        val dirsToScan = LinkedHashSet<File>().apply {
            add(_downloadDirectory.value)
            add(paths.defaultDownloadsDir)
        }
        val candidates = ArrayList<LocalAudioFileCandidate>()
        for (dir in dirsToScan) {
            scanDirRecursive(dir, depth = 0, out = candidates)
        }

        val merged = LocalBookMatcher.matchCatalogBooks(
            catalogBooks = snapshot,
            localFiles = candidates,
            existingValidRecords = validExisting
        )
        synchronized(indexLock) {
            if (merged != _downloadedBooks.value) {
                saveIndexToDisk(merged)
                _downloadedBooks.value = merged
            }
        }
    }

    fun rescanLastCatalog() {
        val snapshot = lastCatalogSnapshot
        if (snapshot.isNotEmpty()) {
            rescanLocalDownloads(snapshot)
        }
    }

    private fun scanDirRecursive(
        dir: File,
        depth: Int,
        out: MutableList<LocalAudioFileCandidate>
    ) {
        if (depth > MAX_SCAN_DEPTH || !dir.isDirectory) return
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory) {
                scanDirRecursive(child, depth + 1, out)
            } else if (child.isFile &&
                child.length() > 0L &&
                !child.name.endsWith(".part", ignoreCase = true) &&
                SupportedAudioFormats.isSupportedAudioFile(child.name)
            ) {
                out.add(
                    LocalAudioFileCandidate(
                        fileName = child.name,
                        localLocation = child.absolutePath,
                        sizeBytes = child.length(),
                        lastModifiedMs = child.lastModified()
                    )
                )
            }
        }
    }

    fun downloadBook(book: WebDavItem) {
        if (book.bookId.isBlank() || book.isDirectory) return
        if (downloadJobs[book.bookId]?.isActive == true) return

        val job = scope.launch {
            val settings = settingsProvider()
            val account = settings.findAccount(book.accountId) ?: settings.primaryAccount
            if (account == null || !account.hasCredentials) {
                _activeDownloads.update { map ->
                    map + (book.bookId to DownloadProgress(
                        bookId = book.bookId,
                        fileName = book.name,
                        status = DownloadStatus.FAILED,
                        errorMessage = "WebDAV credentials not configured for this book."
                    ))
                }
                return@launch
            }

            val targetDir = _downloadDirectory.value
            if (!targetDir.exists()) targetDir.mkdirs()

            val existingRecords = _downloadedBooks.value
            val sanitizedName = DownloadFileNameSanitizer.sanitizeFileName(book.name, book.bookId)
            val fileName = if (existingRecords.values.any { it.bookId != book.bookId && it.fileName.equals(sanitizedName, ignoreCase = true) }) {
                DownloadFileNameSanitizer.disambiguateFileName(sanitizedName, book.bookId)
            } else {
                sanitizedName
            }

            val finalFile = File(targetDir, fileName)
            val partFile = File(targetDir, "$fileName.part")
            if (partFile.exists()) partFile.delete()

            _activeDownloads.update { map ->
                map + (book.bookId to DownloadProgress(
                    bookId = book.bookId,
                    fileName = book.name,
                    downloadedBytes = 0L,
                    totalBytes = book.sizeBytes ?: 0L,
                    status = DownloadStatus.DOWNLOADING
                ))
            }

            try {
                val result = downloader.downloadToStream(
                    remoteUrl = book.url,
                    username = account.username,
                    password = account.password,
                    expectedSizeBytes = book.sizeBytes,
                    openOutputStream = { FileOutputStream(partFile) },
                    onProgress = { downloaded, total ->
                        _activeDownloads.update { map ->
                            map + (book.bookId to DownloadProgress(
                                bookId = book.bookId,
                                fileName = book.name,
                                downloadedBytes = downloaded,
                                totalBytes = total,
                                status = DownloadStatus.DOWNLOADING
                            ))
                        }
                    }
                )

                result.fold(
                    onSuccess = { finalBytes ->
                        if (finalFile.exists()) finalFile.delete()
                        if (!partFile.renameTo(finalFile)) {
                            partFile.copyTo(finalFile, overwrite = true)
                            partFile.delete()
                        }
                        val previous = _downloadedBooks.value[book.bookId]
                        if (previous != null && previous.localLocation != finalFile.absolutePath) {
                            runCatching { File(previous.localLocation).delete() }
                        }
                        val record = DownloadedBookRecord(
                            bookId = book.bookId,
                            fileName = fileName,
                            localLocation = finalFile.absolutePath,
                            sizeBytes = finalBytes,
                            downloadedAtMs = System.currentTimeMillis()
                        )
                        putIndexEntry(record)
                        _activeDownloads.update { it - book.bookId }
                    },
                    onFailure = { err ->
                        runCatching { partFile.delete() }
                        _activeDownloads.update { map ->
                            map + (book.bookId to DownloadProgress(
                                bookId = book.bookId,
                                fileName = book.name,
                                status = DownloadStatus.FAILED,
                                errorMessage = err.message ?: "Download failed."
                            ))
                        }
                    }
                )
            } catch (_: CancellationException) {
                runCatching { partFile.delete() }
                _activeDownloads.update { it - book.bookId }
            } catch (e: Exception) {
                CoreLogger.e(TAG, "Desktop audiobook download failed", e)
                runCatching { partFile.delete() }
                _activeDownloads.update { map ->
                    map + (book.bookId to DownloadProgress(
                        bookId = book.bookId,
                        fileName = book.name,
                        status = DownloadStatus.FAILED,
                        errorMessage = e.message ?: "Download failed."
                    ))
                }
            } finally {
                downloadJobs.remove(book.bookId)
            }
        }
        downloadJobs[book.bookId] = job
    }

    fun cancelDownload(bookId: String) {
        downloadJobs.remove(bookId)?.cancel()
        _activeDownloads.update { it - bookId }
    }

    /**
     * Deletes ONLY the local copy on this PC. Remote WebDAV / Koofr files are never modified.
     */
    fun deleteLocalDownload(bookId: String) {
        scope.launch {
            val record = _downloadedBooks.value[bookId] ?: return@launch
            runCatching { File(record.localLocation).delete() }
            removeIndexEntry(bookId)
        }
    }

    /**
     * Registers an already-existing local file (e.g. an audiobook uploaded by the user)
     * as the offline playable copy without duplicating the file on disk.
     */
    fun registerExistingLocalFile(bookId: String, fileName: String, localFile: File) {
        if (bookId.isBlank() || !localFile.isFile) return
        putIndexEntry(
            DownloadedBookRecord(
                bookId = bookId,
                fileName = fileName,
                localLocation = localFile.absolutePath,
                sizeBytes = localFile.length(),
                downloadedAtMs = System.currentTimeMillis()
            )
        )
    }

    fun openDownloadDirectoryInExplorer() {
        val dir = _downloadDirectory.value
        if (!dir.exists()) dir.mkdirs()
        runCatching {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(dir)
            }
        }
    }

    fun revealBookInExplorer(bookId: String) {
        val file = resolveLocalFile(bookId) ?: return
        runCatching {
            val os = System.getProperty("os.name").orEmpty().lowercase()
            if (os.contains("win")) {
                ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start()
            } else if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(file.parentFile)
            }
        }
    }

    private fun resolveEffectiveDir(customPath: String): File {
        return if (customPath.isNotBlank()) File(customPath) else paths.defaultDownloadsDir
    }

    private fun loadCustomDirPath(): String {
        if (!paths.downloadConfigFile.isFile) return ""
        return runCatching {
            JSONObject(paths.downloadConfigFile.readText(Charsets.UTF_8))
                .optString("downloadDirectory", "")
                .trim()
        }.getOrDefault("")
    }

    private fun saveCustomDirPath(dirPath: String) {
        runCatching {
            paths.downloadConfigFile.parentFile?.mkdirs()
            val json = JSONObject().apply {
                put("downloadDirectory", dirPath)
            }
            paths.downloadConfigFile.writeText(json.toString(2), Charsets.UTF_8)
        }
    }

    private fun putIndexEntry(record: DownloadedBookRecord) {
        synchronized(indexLock) {
            val next = _downloadedBooks.value + (record.bookId to record)
            saveIndexToDisk(next)
            _downloadedBooks.value = next
        }
    }

    private fun removeIndexEntry(bookId: String) {
        synchronized(indexLock) {
            if (bookId !in _downloadedBooks.value) return
            val next = _downloadedBooks.value - bookId
            saveIndexToDisk(next)
            _downloadedBooks.value = next
        }
    }

    private fun loadIndexFromDisk(): Map<String, DownloadedBookRecord> {
        if (!paths.downloadedBooksIndexFile.isFile) return emptyMap()
        return runCatching {
            val arr = JSONArray(paths.downloadedBooksIndexFile.readText(Charsets.UTF_8))
            val result = LinkedHashMap<String, DownloadedBookRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val bookId = obj.optString("bookId", "").trim()
                val fileName = obj.optString("fileName", "").trim()
                val localLocation = obj.optString("localLocation", "").trim()
                if (bookId.isBlank() || localLocation.isBlank()) continue
                result[bookId] = DownloadedBookRecord(
                    bookId = bookId,
                    fileName = fileName,
                    localLocation = localLocation,
                    sizeBytes = obj.optLong("sizeBytes", 0L),
                    downloadedAtMs = obj.optLong("downloadedAtMs", 0L)
                )
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun saveIndexToDisk(records: Map<String, DownloadedBookRecord>) {
        runCatching {
            val arr = JSONArray()
            records.values.forEach { rec ->
                arr.put(
                    JSONObject().apply {
                        put("bookId", rec.bookId)
                        put("fileName", rec.fileName)
                        put("localLocation", rec.localLocation)
                        put("sizeBytes", rec.sizeBytes)
                        put("downloadedAtMs", rec.downloadedAtMs)
                    }
                )
            }
            val tmp = File(paths.downloadedBooksIndexFile.parentFile, "${paths.downloadedBooksIndexFile.name}.tmp")
            tmp.writeText(arr.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(paths.downloadedBooksIndexFile)) {
                paths.downloadedBooksIndexFile.writeText(arr.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    override fun close() {
        scope.cancel()
    }

    private companion object {
        const val TAG = "DesktopBookDownload"
        const val MAX_SCAN_DEPTH = 4
    }
}
