package com.example.audiobookstreamer.data.download

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.audiobookstreamer.R
import com.example.audiobookstreamer.data.model.SupportedAudioFormats
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import com.example.audiobookstreamer.ui.common.FileSizeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages full offline audiobook downloads on Android:
 * - Default directory: app-scoped external `Audiobooks` folder (works without extra permissions).
 * - Custom directory: any user-selected folder via Android SAF (`OpenDocumentTree`), persisted across reboots.
 * - Never modifies or deletes remote files on WebDAV/Koofr.
 */
class AndroidBookDownloadManager(
    context: Context,
    private val settingsRepository: SettingsRepository,
    private val settingsProvider: () -> WebDavSettings,
    private val downloader: WebDavBookDownloader = WebDavBookDownloader()
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val indexFile = File(appContext.filesDir, INDEX_FILE_NAME)
    private val indexLock = Any()

    private val _downloadedBooks = MutableStateFlow<Map<String, DownloadedBookRecord>>(emptyMap())
    val downloadedBooks: StateFlow<Map<String, DownloadedBookRecord>> = _downloadedBooks.asStateFlow()

    private val _activeDownloads = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val activeDownloads: StateFlow<Map<String, DownloadProgress>> = _activeDownloads.asStateFlow()

    private val downloadJobs = ConcurrentHashMap<String, Job>()
    @Volatile
    private var lastCatalogSnapshot: List<WebDavItem> = emptyList()
    private var rescanJob: Job? = null

    val defaultDownloadDir: File
        get() {
            val external = appContext.getExternalFilesDir(Environment.DIRECTORY_AUDIOBOOKS)
            val dir = external ?: File(appContext.filesDir, "Audiobooks")
            if (!dir.exists()) dir.mkdirs()
            return dir
        }

    val defaultDirectoryLabel: String
        get() = "App storage / Audiobooks (default)"

    init {
        scope.launch {
            val loaded = loadIndexFromDisk()
            val validated = loaded.filterValues { isLocalRecordValid(it) }
            if (validated.size != loaded.size) {
                saveIndexToDisk(validated)
            }
            _downloadedBooks.value = validated
        }
    }

    fun resolvePlayableLocalUri(bookId: String): String? {
        val record = _downloadedBooks.value[bookId] ?: return null
        if (isLocalRecordValid(record)) {
            return record.localLocation
        }
        // User deleted or moved the local file externally; prune stale index and fall back to WebDAV.
        removeIndexEntry(bookId)
        return null
    }

    fun downloadBook(book: WebDavItem) {
        if (book.bookId.isBlank() || book.isDirectory) return
        if (downloadJobs[book.bookId]?.isActive == true) return

        val job = scope.launch {
            val settings = settingsProvider().takeIf { it.hasCredentials }
                ?: settingsRepository.settingsFlow.first()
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

            val totalExpected = book.sizeBytes ?: 0L
            val cleanTitle = BookTitleFormatter.format(book.name)
            val notificationId = notificationIdFor(book.bookId)

            _activeDownloads.update { map ->
                map + (book.bookId to DownloadProgress(
                    bookId = book.bookId,
                    fileName = book.name,
                    downloadedBytes = 0L,
                    totalBytes = totalExpected,
                    status = DownloadStatus.DOWNLOADING
                ))
            }

            val customTreeUriStr = runCatching { settingsRepository.getDownloadTreeUri() }.getOrDefault("")
            val existingRecords = _downloadedBooks.value
            val sanitizedName = DownloadFileNameSanitizer.sanitizeFileName(book.name, book.bookId)
            val fileName = if (existingRecords.values.any { it.bookId != book.bookId && it.fileName.equals(sanitizedName, ignoreCase = true) }) {
                DownloadFileNameSanitizer.disambiguateFileName(sanitizedName, book.bookId)
            } else {
                sanitizedName
            }

            var createdSafDocUri: Uri? = null
            var partFile: File? = null
            var lastNotifMs = 0L

            try {
                val targetUriString: String
                val result = if (customTreeUriStr.isNotBlank()) {
                    val treeUri = Uri.parse(customTreeUriStr)
                    val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
                    val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                    val mimeType = mimeTypeFor(fileName)
                    val docUri = DocumentsContract.createDocument(
                        appContext.contentResolver,
                        parentDocUri,
                        mimeType,
                        fileName
                    ) ?: throw IOException("Couldn't create file in the selected download folder. Check folder access in Settings.")
                    createdSafDocUri = docUri
                    targetUriString = docUri.toString()

                    downloader.downloadToStream(
                        remoteUrl = book.url,
                        username = account.username,
                        password = account.password,
                        expectedSizeBytes = book.sizeBytes,
                        openOutputStream = {
                            appContext.contentResolver.openOutputStream(docUri, "w")
                                ?: throw IOException("Couldn't open output stream for selected folder.")
                        },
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
                            val now = System.currentTimeMillis()
                            if (now - lastNotifMs >= 900L) {
                                lastNotifMs = now
                                postProgressNotification(notificationId, cleanTitle, downloaded, total)
                            }
                        }
                    )
                } else {
                    val destDir = defaultDownloadDir
                    destDir.mkdirs()
                    val finalFile = File(destDir, fileName)
                    val tmpFile = File(destDir, "$fileName.part")
                    partFile = tmpFile
                    if (tmpFile.exists()) tmpFile.delete()
                    targetUriString = Uri.fromFile(finalFile).toString()

                    val dlResult = downloader.downloadToStream(
                        remoteUrl = book.url,
                        username = account.username,
                        password = account.password,
                        expectedSizeBytes = book.sizeBytes,
                        openOutputStream = { FileOutputStream(tmpFile) },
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
                            val now = System.currentTimeMillis()
                            if (now - lastNotifMs >= 900L) {
                                lastNotifMs = now
                                postProgressNotification(notificationId, cleanTitle, downloaded, total)
                            }
                        }
                    )
                    if (dlResult.isSuccess) {
                        if (finalFile.exists()) finalFile.delete()
                        if (!tmpFile.renameTo(finalFile)) {
                            tmpFile.copyTo(finalFile, overwrite = true)
                            tmpFile.delete()
                        }
                    }
                    dlResult
                }

                result.fold(
                    onSuccess = { finalBytes ->
                        val record = DownloadedBookRecord(
                            bookId = book.bookId,
                            fileName = fileName,
                            localLocation = targetUriString,
                            sizeBytes = finalBytes,
                            downloadedAtMs = System.currentTimeMillis()
                        )
                        // Replace any previous local copy if re-downloaded
                        val previous = _downloadedBooks.value[book.bookId]
                        if (previous != null && previous.localLocation != targetUriString) {
                            deleteLocalUriQuietly(previous.localLocation)
                        }
                        putIndexEntry(record)
                        _activeDownloads.update { it - book.bookId }
                        cancelNotification(notificationId)
                    },
                    onFailure = { err ->
                        createdSafDocUri?.let { deleteLocalUriQuietly(it.toString()) }
                        partFile?.let { runCatching { it.delete() } }
                        _activeDownloads.update { map ->
                            map + (book.bookId to DownloadProgress(
                                bookId = book.bookId,
                                fileName = book.name,
                                status = DownloadStatus.FAILED,
                                errorMessage = err.message ?: "Download failed."
                            ))
                        }
                        cancelNotification(notificationId)
                    }
                )
            } catch (_: CancellationException) {
                createdSafDocUri?.let { deleteLocalUriQuietly(it.toString()) }
                partFile?.let { runCatching { it.delete() } }
                _activeDownloads.update { it - book.bookId }
                cancelNotification(notificationId)
            } catch (e: Exception) {
                Log.e(TAG, "Audiobook download failed", e)
                createdSafDocUri?.let { deleteLocalUriQuietly(it.toString()) }
                partFile?.let { runCatching { it.delete() } }
                _activeDownloads.update { map ->
                    map + (book.bookId to DownloadProgress(
                        bookId = book.bookId,
                        fileName = book.name,
                        status = DownloadStatus.FAILED,
                        errorMessage = e.message ?: "Download failed."
                    ))
                }
                cancelNotification(notificationId)
            } finally {
                downloadJobs.remove(book.bookId)
            }
        }
        downloadJobs[book.bookId] = job
    }

    fun cancelDownload(bookId: String) {
        downloadJobs.remove(bookId)?.cancel()
        _activeDownloads.update { it - bookId }
        cancelNotification(notificationIdFor(bookId))
    }

    fun dismissFailedDownload(bookId: String) {
        _activeDownloads.update { map ->
            if (map[bookId]?.status == DownloadStatus.FAILED) map - bookId else map
        }
    }

    /**
     * Deletes ONLY the locally downloaded file on this device.
     * Remote files on WebDAV / Koofr are never modified or deleted.
     */
    fun deleteLocalDownload(bookId: String) {
        scope.launch {
            val record = _downloadedBooks.value[bookId] ?: return@launch
            deleteLocalUriQuietly(record.localLocation)
            removeIndexEntry(bookId)
        }
    }

    /**
     * Registers an already-existing local file (e.g. an audiobook just uploaded by the user)
     * as the offline playable copy without duplicating the file on disk.
     */
    fun registerExistingLocalFile(
        bookId: String,
        fileName: String,
        localLocation: String,
        sizeBytes: Long
    ) {
        if (bookId.isBlank() || localLocation.isBlank()) return
        putIndexEntry(
            DownloadedBookRecord(
                bookId = bookId,
                fileName = fileName,
                localLocation = localLocation,
                sizeBytes = sizeBytes,
                downloadedAtMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun setCustomDownloadTree(treeUri: Uri): String {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        val label = formatSafTreeUriLabel(treeUri)
        settingsRepository.saveDownloadDirectory(treeUri.toString(), label)
        rescanLastCatalog()
        return label
    }

    suspend fun resetDownloadDirectoryToDefault() {
        settingsRepository.saveDownloadDirectory("", "")
        rescanLastCatalog()
    }

    /**
     * Scans both the app's default Audiobooks directory and the user-selected SAF directory
     * (if configured) to automatically detect audiobooks copied onto the device outside the app.
     */
    fun rescanLocalDownloads(catalogBooks: List<WebDavItem>) {
        if (catalogBooks.isNotEmpty()) {
            lastCatalogSnapshot = catalogBooks
        }
        val snapshot = lastCatalogSnapshot
        if (snapshot.isEmpty()) return

        rescanJob?.cancel()
        rescanJob = scope.launch {
            val validExisting = _downloadedBooks.value.filterValues { isLocalRecordValid(it) }
            val candidates = ArrayList<LocalAudioFileCandidate>()
            scanLocalFileDirRecursive(defaultDownloadDir, depth = 0, out = candidates)

            val customTreeStr = runCatching { settingsRepository.getDownloadTreeUri() }.getOrDefault("")
            if (customTreeStr.isNotBlank()) {
                runCatching {
                    val treeUri = Uri.parse(customTreeStr)
                    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                    scanSafTreeRecursive(treeUri, rootDocId, depth = 0, out = candidates)
                }.onFailure { err ->
                    Log.w(TAG, "SAF download folder scan skipped: ${err.message}")
                }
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
    }

    fun rescanLastCatalog() {
        val snapshot = lastCatalogSnapshot
        if (snapshot.isNotEmpty()) {
            rescanLocalDownloads(snapshot)
        }
    }

    private fun scanLocalFileDirRecursive(
        dir: File,
        depth: Int,
        out: MutableList<LocalAudioFileCandidate>
    ) {
        if (depth > MAX_SCAN_DEPTH || !dir.isDirectory) return
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory) {
                scanLocalFileDirRecursive(child, depth + 1, out)
            } else if (child.isFile &&
                child.length() > 0L &&
                !child.name.endsWith(".part", ignoreCase = true) &&
                SupportedAudioFormats.isSupportedAudioFile(child.name)
            ) {
                out.add(
                    LocalAudioFileCandidate(
                        fileName = child.name,
                        localLocation = Uri.fromFile(child).toString(),
                        sizeBytes = child.length(),
                        lastModifiedMs = child.lastModified()
                    )
                )
            }
        }
    }

    private fun scanSafTreeRecursive(
        treeUri: Uri,
        parentDocId: String,
        depth: Int,
        out: MutableList<LocalAudioFileCandidate>
    ) {
        if (depth > MAX_SCAN_DEPTH) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                if (docId.isNullOrBlank() || name.isBlank()) continue

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    scanSafTreeRecursive(treeUri, docId, depth + 1, out)
                } else if (!name.endsWith(".part", ignoreCase = true) &&
                    SupportedAudioFormats.isSupportedAudioFile(name)
                ) {
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                    val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                    if (size > 0L) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        out.add(
                            LocalAudioFileCandidate(
                                fileName = name,
                                localLocation = docUri.toString(),
                                sizeBytes = size,
                                lastModifiedMs = lastMod
                            )
                        )
                    }
                }
            }
        }
    }

    private fun isLocalRecordValid(record: DownloadedBookRecord): Boolean {
        val uri = runCatching { Uri.parse(record.localLocation) }.getOrNull() ?: return false
        return when (uri.scheme?.lowercase()) {
            "file" -> {
                val path = uri.path ?: return false
                val file = File(path)
                file.isFile && file.length() > 0L
            }
            "content" -> {
                runCatching {
                    appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        afd.length != 0L
                    } ?: false
                }.getOrDefault(false)
            }
            else -> false
        }
    }

    private fun deleteLocalUriQuietly(uriString: String) {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return
        runCatching {
            when (uri.scheme?.lowercase()) {
                "file" -> uri.path?.let { File(it).delete() }
                "content" -> DocumentsContract.deleteDocument(appContext.contentResolver, uri)
            }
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
        if (!indexFile.isFile) return emptyMap()
        return runCatching {
            val arr = JSONArray(indexFile.readText(Charsets.UTF_8))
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
            val tmp = File(indexFile.parentFile, "${indexFile.name}.tmp")
            tmp.writeText(arr.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(indexFile)) {
                indexFile.writeText(arr.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun postProgressNotification(notificationId: Int, title: String, downloaded: Long, total: Long) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        ensureDownloadChannel(manager)

        val percent = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
        val text = if (total > 0L) {
            "${FileSizeFormatter.format(downloaded)} / ${FileSizeFormatter.format(total)} ($percent%)"
        } else {
            "Downloaded ${FileSizeFormatter.format(downloaded)}"
        }
        val notification = NotificationCompat.Builder(appContext, DOWNLOAD_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_headphones)
            .setContentTitle("Downloading $title")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, percent, total <= 0L)
            .build()
        manager.notify(notificationId, notification)
    }

    private fun cancelNotification(notificationId: Int) {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(notificationId)
    }

    private fun ensureDownloadChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(DOWNLOAD_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            DOWNLOAD_CHANNEL_ID,
            "Audiobook downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun notificationIdFor(bookId: String): Int =
        DOWNLOAD_NOTIFICATION_BASE_ID + (bookId.hashCode() and 0x7FFF) % 5000

    private fun mimeTypeFor(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "m4b", "m4a", "mp4" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        else -> "application/octet-stream"
    }

    companion object {
        private const val TAG = "AndroidBookDownload"
        private const val INDEX_FILE_NAME = "downloaded_books.json"
        private const val DOWNLOAD_CHANNEL_ID = "audiobook_downloads"
        private const val DOWNLOAD_NOTIFICATION_BASE_ID = 42000
        private const val MAX_SCAN_DEPTH = 4

        fun formatSafTreeUriLabel(treeUri: Uri): String {
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return treeUri.lastPathSegment ?: treeUri.toString()
            val colon = docId.indexOf(':')
            if (colon < 0) return docId
            val volume = docId.substring(0, colon)
            val relative = docId.substring(colon + 1).trim('/').replace("/", " / ")
            val volumeLabel = if (volume.equals("primary", ignoreCase = true)) {
                "Internal storage"
            } else {
                "External storage ($volume)"
            }
            return if (relative.isBlank()) volumeLabel else "$volumeLabel / $relative"
        }
    }
}
