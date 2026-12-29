package com.example.audiobookstreamer.data.upload

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.audiobookstreamer.R
import com.example.audiobookstreamer.data.download.AndroidBookDownloadManager
import com.example.audiobookstreamer.data.library.LibraryCollectionRepository
import com.example.audiobookstreamer.data.model.SupportedAudioFormats
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.webdav.UploadProgress
import com.example.audiobookstreamer.data.webdav.UploadStatus
import com.example.audiobookstreamer.data.webdav.WebDavStorageQuota
import com.example.audiobookstreamer.data.webdav.WebDavUploadClient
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class PickedAndroidAudiobook(
    val uri: Uri,
    val fileName: String,
    val sizeBytes: Long
)

/**
 * Coordinates local audiobook uploads (`PUT`) to any configured WebDAV account, live storage
 * quota & destination folder discovery, automatic local offline registration (zero file copy),
 * and explicit WebDAV file deletion (`DELETE`) on Android.
 */
class AndroidBookUploadManager(
    context: Context,
    private val downloadManager: AndroidBookDownloadManager,
    private val libraryRepository: LibraryCollectionRepository,
    private val uploadClient: WebDavUploadClient = WebDavUploadClient()
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _activeUploads = MutableStateFlow<Map<String, UploadProgress>>(emptyMap())
    val activeUploads: StateFlow<Map<String, UploadProgress>> = _activeUploads.asStateFlow()

    private val _accountQuotas = MutableStateFlow<Map<String, WebDavStorageQuota>>(emptyMap())
    val accountQuotas: StateFlow<Map<String, WebDavStorageQuota>> = _accountQuotas.asStateFlow()

    private val _foldersByAccountId = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val foldersByAccountId: StateFlow<Map<String, List<String>>> = _foldersByAccountId.asStateFlow()

    private val _operationMessage = MutableStateFlow<String?>(null)
    val operationMessage: StateFlow<String?> = _operationMessage.asStateFlow()

    private val uploadJobs = ConcurrentHashMap<String, Job>()

    fun inspectPickedUri(uri: Uri): Result<PickedAndroidAudiobook> {
        // Persist read (and best-effort write) permission so the original file stays playable offline
        // after upload without duplicating hundreds of megabytes on disk.
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }.onFailure {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }

        var displayName: String? = null
        var sizeBytes = 0L
        appContext.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    displayName = cursor.getString(nameIdx)
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    sizeBytes = cursor.getLong(sizeIdx)
                }
            }
        }

        val resolvedName = displayName?.trim()?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.trim()
            ?: return Result.failure(IllegalArgumentException("Couldn't read the selected file name."))

        if (!SupportedAudioFormats.isSupportedAudioFile(resolvedName)) {
            return Result.failure(
                IllegalArgumentException("Unsupported file format. Please select an .m4b, .m4a, .mp4, or .mp3 audiobook.")
            )
        }

        if (sizeBytes <= 0L) {
            sizeBytes = runCatching {
                appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
            }.getOrNull()?.takeIf { it > 0L } ?: 0L
        }

        return Result.success(
            PickedAndroidAudiobook(
                uri = uri,
                fileName = resolvedName,
                sizeBytes = sizeBytes
            )
        )
    }

    fun loadAccountsUploadMetadata(accounts: List<WebDavAccount>) {
        val enabled = accounts.filter { it.enabled && it.hasCredentials }
        for (acc in enabled) {
            _accountQuotas.update { map ->
                map + (acc.id to WebDavStorageQuota(acc.id, null, null, isLoading = true))
            }
            scope.launch {
                val quota = uploadClient.fetchStorageQuota(acc)
                _accountQuotas.update { it + (acc.id to quota) }
            }
            scope.launch {
                val folders = uploadClient.listFolders(acc)
                _foldersByAccountId.update { it + (acc.id to folders) }
            }
        }
    }

    fun startUpload(
        picked: PickedAndroidAudiobook,
        account: WebDavAccount,
        remoteFolder: String,
        onUploadCompleted: () -> Unit = {}
    ) {
        val uploadId = UUID.randomUUID().toString()
        val notificationId = notificationIdFor(uploadId)
        val cleanTitle = BookTitleFormatter.format(picked.fileName)
        val cleanFolder = WebDavUploadClient.normalizeRelativeFolder(remoteFolder)

        val job = scope.launch {
            _activeUploads.update { map ->
                map + (uploadId to UploadProgress(
                    uploadId = uploadId,
                    fileName = picked.fileName,
                    accountId = account.id,
                    accountName = account.name,
                    remoteFolder = cleanFolder,
                    uploadedBytes = 0L,
                    totalBytes = picked.sizeBytes,
                    status = UploadStatus.UPLOADING
                ))
            }

            var lastNotifMs = 0L
            try {
                val result = uploadClient.uploadFile(
                    account = account,
                    remoteFolder = cleanFolder,
                    fileName = picked.fileName,
                    contentLength = picked.sizeBytes,
                    openInputStream = {
                        appContext.contentResolver.openInputStream(picked.uri)
                            ?: throw IOException("Couldn't open the selected local file.")
                    },
                    onProgress = { uploaded, total ->
                        _activeUploads.update { map ->
                            map + (uploadId to UploadProgress(
                                uploadId = uploadId,
                                fileName = picked.fileName,
                                accountId = account.id,
                                accountName = account.name,
                                remoteFolder = cleanFolder,
                                uploadedBytes = uploaded,
                                totalBytes = total,
                                status = UploadStatus.UPLOADING
                            ))
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastNotifMs >= 900L) {
                            lastNotifMs = now
                            postProgressNotification(notificationId, cleanTitle, account.name, uploaded, total)
                        }
                    }
                )

                result.fold(
                    onSuccess = { uploadedItem ->
                        // Register the original local URI immediately so the book gets the Offline badge
                        // and plays directly from disk without duplicating storage.
                        downloadManager.registerExistingLocalFile(
                            bookId = uploadedItem.bookId,
                            fileName = uploadedItem.name,
                            localLocation = picked.uri.toString(),
                            sizeBytes = uploadedItem.sizeBytes ?: picked.sizeBytes
                        )
                        libraryRepository.upsertCachedBook(uploadedItem)
                        _activeUploads.update { it - uploadId }
                        cancelNotification(notificationId)
                        onUploadCompleted()
                    },
                    onFailure = { err ->
                        _activeUploads.update { map ->
                            map + (uploadId to UploadProgress(
                                uploadId = uploadId,
                                fileName = picked.fileName,
                                accountId = account.id,
                                accountName = account.name,
                                remoteFolder = cleanFolder,
                                status = UploadStatus.FAILED,
                                errorMessage = err.message ?: "Upload failed."
                            ))
                        }
                        cancelNotification(notificationId)
                    }
                )
            } catch (_: CancellationException) {
                _activeUploads.update { it - uploadId }
                cancelNotification(notificationId)
            } catch (e: Exception) {
                Log.e(TAG, "Audiobook upload failed", e)
                _activeUploads.update { map ->
                    map + (uploadId to UploadProgress(
                        uploadId = uploadId,
                        fileName = picked.fileName,
                        accountId = account.id,
                        accountName = account.name,
                        remoteFolder = cleanFolder,
                        status = UploadStatus.FAILED,
                        errorMessage = e.message ?: "Upload failed."
                    ))
                }
                cancelNotification(notificationId)
            } finally {
                uploadJobs.remove(uploadId)
            }
        }
        uploadJobs[uploadId] = job
    }

    fun cancelUpload(uploadId: String) {
        uploadJobs.remove(uploadId)?.cancel()
        _activeUploads.update { it - uploadId }
        cancelNotification(notificationIdFor(uploadId))
    }

    fun dismissFailedUpload(uploadId: String) {
        _activeUploads.update { map ->
            if (map[uploadId]?.status == UploadStatus.FAILED) map - uploadId else map
        }
    }

    fun deleteFromWebDav(
        book: WebDavItem,
        account: WebDavAccount,
        alsoDeleteLocal: Boolean,
        onDeleted: () -> Unit = {}
    ) {
        scope.launch {
            val result = uploadClient.deleteRemoteFile(account, book.url)
            result.fold(
                onSuccess = {
                    if (alsoDeleteLocal) {
                        downloadManager.deleteLocalDownload(book.bookId)
                    }
                    libraryRepository.removeCachedBook(book.bookId)
                    _operationMessage.value = "Deleted \"${BookTitleFormatter.format(book.name)}\" from ${account.name}."
                    onDeleted()
                },
                onFailure = { err ->
                    _operationMessage.value = err.message ?: "Couldn't delete audiobook from WebDAV."
                }
            )
        }
    }

    fun clearOperationMessage() {
        _operationMessage.value = null
    }

    private fun postProgressNotification(
        notificationId: Int,
        title: String,
        accountName: String,
        uploaded: Long,
        total: Long
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        ensureUploadChannel(manager)

        val percent = if (total > 0L) ((uploaded * 100L) / total).toInt().coerceIn(0, 100) else 0
        val text = if (total > 0L) {
            "To $accountName · ${FileSizeFormatter.format(uploaded)} / ${FileSizeFormatter.format(total)} ($percent%)"
        } else {
            "To $accountName · ${FileSizeFormatter.format(uploaded)}"
        }
        val notification = NotificationCompat.Builder(appContext, UPLOAD_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_headphones)
            .setContentTitle("Uploading $title")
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

    private fun ensureUploadChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(UPLOAD_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            UPLOAD_CHANNEL_ID,
            "Audiobook uploads",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun notificationIdFor(uploadId: String): Int =
        UPLOAD_NOTIFICATION_BASE_ID + (uploadId.hashCode() and 0x7FFF) % 5000

    private companion object {
        const val TAG = "AndroidBookUpload"
        const val UPLOAD_CHANNEL_ID = "audiobook_uploads"
        const val UPLOAD_NOTIFICATION_BASE_ID = 48000
    }
}
