package com.example.audiobookstreamer.desktop.upload

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.webdav.UploadProgress
import com.example.audiobookstreamer.data.webdav.UploadStatus
import com.example.audiobookstreamer.data.webdav.WebDavStorageQuota
import com.example.audiobookstreamer.data.webdav.WebDavUploadClient
import com.example.audiobookstreamer.desktop.data.SqliteLibraryBookStore
import com.example.audiobookstreamer.desktop.download.DesktopBookDownloadManager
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
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates local audiobook uploads (`PUT`) to any configured WebDAV account, live storage
 * quota & destination folder discovery, automatic local offline registration (zero file copy),
 * and explicit WebDAV file deletion (`DELETE`) on Windows Desktop.
 */
class DesktopBookUploadManager(
    private val downloadManager: DesktopBookDownloadManager,
    private val libraryBookStore: SqliteLibraryBookStore,
    private val uploadClient: WebDavUploadClient = WebDavUploadClient()
) : Closeable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _activeUploads = MutableStateFlow<Map<String, UploadProgress>>(emptyMap())
    val activeUploads: StateFlow<Map<String, UploadProgress>> = _activeUploads.asStateFlow()

    private val _accountQuotas = MutableStateFlow<Map<String, WebDavStorageQuota>>(emptyMap())
    val accountQuotas: StateFlow<Map<String, WebDavStorageQuota>> = _accountQuotas.asStateFlow()

    private val _foldersByAccountId = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val foldersByAccountId: StateFlow<Map<String, List<String>>> = _foldersByAccountId.asStateFlow()

    private val uploadJobs = ConcurrentHashMap<String, Job>()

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
        localFile: File,
        account: WebDavAccount,
        remoteFolder: String
    ) {
        if (!localFile.isFile) return
        val uploadId = UUID.randomUUID().toString()
        val fileName = localFile.name
        val totalBytes = localFile.length()
        val cleanFolder = WebDavUploadClient.normalizeRelativeFolder(remoteFolder)

        val job = scope.launch {
            _activeUploads.update { map ->
                map + (uploadId to UploadProgress(
                    uploadId = uploadId,
                    fileName = fileName,
                    accountId = account.id,
                    accountName = account.name,
                    remoteFolder = cleanFolder,
                    uploadedBytes = 0L,
                    totalBytes = totalBytes,
                    status = UploadStatus.UPLOADING
                ))
            }

            try {
                val result = uploadClient.uploadFile(
                    account = account,
                    remoteFolder = cleanFolder,
                    fileName = fileName,
                    contentLength = totalBytes,
                    openInputStream = { FileInputStream(localFile) },
                    onProgress = { uploaded, total ->
                        _activeUploads.update { map ->
                            map + (uploadId to UploadProgress(
                                uploadId = uploadId,
                                fileName = fileName,
                                accountId = account.id,
                                accountName = account.name,
                                remoteFolder = cleanFolder,
                                uploadedBytes = uploaded,
                                totalBytes = total,
                                status = UploadStatus.UPLOADING
                            ))
                        }
                    }
                )

                result.fold(
                    onSuccess = { uploadedItem ->
                        downloadManager.registerExistingLocalFile(
                            bookId = uploadedItem.bookId,
                            fileName = uploadedItem.name,
                            localFile = localFile
                        )
                        libraryBookStore.upsertCachedBook(uploadedItem)
                        _activeUploads.update { it - uploadId }
                    },
                    onFailure = { err ->
                        _activeUploads.update { map ->
                            map + (uploadId to UploadProgress(
                                uploadId = uploadId,
                                fileName = fileName,
                                accountId = account.id,
                                accountName = account.name,
                                remoteFolder = cleanFolder,
                                status = UploadStatus.FAILED,
                                errorMessage = err.message ?: "Upload failed."
                            ))
                        }
                    }
                )
            } catch (_: CancellationException) {
                _activeUploads.update { it - uploadId }
            } catch (e: Exception) {
                CoreLogger.e(TAG, "Desktop audiobook upload failed", e)
                _activeUploads.update { map ->
                    map + (uploadId to UploadProgress(
                        uploadId = uploadId,
                        fileName = fileName,
                        accountId = account.id,
                        accountName = account.name,
                        remoteFolder = cleanFolder,
                        status = UploadStatus.FAILED,
                        errorMessage = e.message ?: "Upload failed."
                    ))
                }
            } finally {
                uploadJobs.remove(uploadId)
            }
        }
        uploadJobs[uploadId] = job
    }

    fun cancelUpload(uploadId: String) {
        uploadJobs.remove(uploadId)?.cancel()
        _activeUploads.update { it - uploadId }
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
        onError: (String) -> Unit = {}
    ) {
        scope.launch {
            val result = uploadClient.deleteRemoteFile(account, book.url)
            result.fold(
                onSuccess = {
                    if (alsoDeleteLocal) {
                        downloadManager.deleteLocalDownload(book.bookId)
                    }
                    libraryBookStore.removeCachedBook(book.bookId)
                },
                onFailure = { err ->
                    onError(err.message ?: "Couldn't delete audiobook from WebDAV.")
                }
            )
        }
    }

    override fun close() {
        scope.cancel()
    }

    private companion object {
        const val TAG = "DesktopBookUpload"
    }
}
