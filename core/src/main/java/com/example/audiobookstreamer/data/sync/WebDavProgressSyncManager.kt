package com.example.audiobookstreamer.data.sync

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.data.storage.BookProgressStore
import com.example.audiobookstreamer.data.webdav.WebDavNetworkPool
import com.example.audiobookstreamer.data.webdav.WebDavUrlResolver
import com.example.audiobookstreamer.player.BasicAuthInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class SyncState {
    data object Idle : SyncState()
    data object Syncing : SyncState()
    data class Synced(val atMs: Long) : SyncState()
    data class Failed(val reason: String) : SyncState()
}

/**
 * Zero-server cross-device progress synchronizer over the user's existing WebDAV folder.
 *
 * Stores a lightweight JSON snapshot at `<baseUrl>/.audiobook-streamer/progress-sync.json`,
 * using `ETag` (`If-None-Match`) on pull, automatic retry on transient timeouts / `502`/`503`,
 * and stale-lock recovery (`DELETE` + `PUT` / temp `PUT` + `MOVE Overwrite: T`) when Koofr
 * returns `HTTP 423 Locked` after an interrupted upload.
 */
class WebDavProgressSyncManager(
    private val deviceName: String,
    private val baseOkHttpClient: OkHttpClient = WebDavNetworkPool.baseClient,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val syncMutex = Mutex()
    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state.asStateFlow()

    @Volatile private var lastETag: String? = null
    @Volatile private var lastRemoteSnapshot: ProgressSyncSnapshot = ProgressSyncSnapshot()
    @Volatile private var lastSyncedAtMs: Long = 0L

    suspend fun sync(
        settings: WebDavSettings,
        progressStore: BookProgressStore,
        knownCatalogBooks: List<WebDavItem> = emptyList(),
        pushIfDirty: Boolean = true,
        forcePull: Boolean = false,
        pullCooldownMs: Long = DEFAULT_PULL_COOLDOWN_MS
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!settings.progressSyncEnabled || !settings.hasCredentials) {
            return@withContext Result.success(0)
        }
        val elapsedSinceLastSync = clockMs() - lastSyncedAtMs
        if (!pushIfDirty && !forcePull && lastSyncedAtMs > 0L && elapsedSinceLastSync in 0L until pullCooldownMs) {
            CoreLogger.d(TAG, "Skipping passive sync pull (cooldown ${elapsedSinceLastSync}ms < ${pullCooldownMs}ms)")
            return@withContext Result.success(0)
        }
        syncMutex.withLock {
            // Re-check passive cooldown INSIDE the mutex so any queued calls waiting behind
            // an active sync immediately short-circuit instead of firing redundant GET 304s.
            val insideElapsed = clockMs() - lastSyncedAtMs
            if (!pushIfDirty && !forcePull && lastSyncedAtMs > 0L && insideElapsed in 0L until pullCooldownMs) {
                CoreLogger.d(TAG, "Skipping queued passive sync pull (cooldown ${insideElapsed}ms < ${pullCooldownMs}ms)")
                return@withLock Result.success(0)
            }
            _state.value = SyncState.Syncing
            try {
                val primaryAccount = settings.primaryAccount
                    ?: return@withLock Result.failure(IllegalArgumentException("No active WebDAV account"))
                val baseUrl = WebDavUrlResolver.normalizeDirectoryUrl(primaryAccount.baseUrl)
                    ?: return@withLock Result.failure(IllegalArgumentException("Invalid WebDAV URL"))

                val client = baseOkHttpClient.newBuilder()
                    .connectTimeout(SYNC_CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
                    .readTimeout(SYNC_READ_TIMEOUT_SEC, TimeUnit.SECONDS)
                    .writeTimeout(SYNC_WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
                    .callTimeout(SYNC_CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
                    .addInterceptor(
                        BasicAuthInterceptor(
                            allowedHost = baseUrl.host,
                            username = primaryAccount.username,
                            password = primaryAccount.password
                        )
                    )
                    .build()

                val dirUrl = baseUrl.newBuilder().addPathSegment(SYNC_DIR_NAME).addPathSegment("").build()
                val fileUrl = baseUrl.newBuilder().addPathSegment(SYNC_DIR_NAME).addPathSegment(SYNC_FILE_NAME).build()
                val tempFileUrl = baseUrl.newBuilder().addPathSegment(SYNC_DIR_NAME).addPathSegment(SYNC_TEMP_FILE_NAME).build()

                val remoteSnapshot = fetchRemoteSnapshotWithRetry(client, fileUrl)
                val localList = progressStore.getAll()
                val merged = ProgressSyncMerger.merge(
                    localProgress = localList,
                    remoteSnapshot = remoteSnapshot,
                    deviceName = deviceName
                )

                val bookIdBySyncKey = HashMap<String, String>()
                knownCatalogBooks.forEach { item ->
                    if (!item.isDirectory) {
                        val key = BookIdentity.buildSyncKey(item.accountId, item.relativePath)
                        if (key.isNotEmpty()) bookIdBySyncKey[key] = item.bookId
                    }
                }
                localList.forEach { local ->
                    val accId = BookIdentity.extractAccountId(local.bookId)
                    val key = BookIdentity.buildSyncKey(accId, local.relativePath)
                    if (key.isNotEmpty() && key !in bookIdBySyncKey) {
                        bookIdBySyncKey[key] = local.bookId
                    }
                }

                var appliedToLocal = 0
                for (update in merged.updatesForLocal) {
                    val targetAccount = settings.findAccount(update.accountId) ?: primaryAccount
                    val targetBase = WebDavUrlResolver.normalizeDirectoryUrl(targetAccount.baseUrl) ?: baseUrl
                    val fallbackUrl = resolveBookUrl(targetBase, update.relativePath)
                    val bookId = bookIdBySyncKey[update.syncKey]
                        ?: BookIdentity.buildBookId(update.accountId, fallbackUrl)
                    progressStore.upsert(
                        BookProgress(
                            bookId = bookId,
                            title = update.title,
                            relativePath = update.relativePath,
                            positionMs = update.positionMs,
                            durationMs = update.durationMs,
                            lastPlayedAt = update.updatedAtMs,
                            playbackSpeed = update.playbackSpeed
                        )
                    )
                    appliedToLocal++
                }

                if (pushIfDirty && merged.needsRemotePush) {
                    val nextSnapshot = ProgressSyncSnapshot(
                        version = ProgressSyncSnapshot.CURRENT_VERSION,
                        updatedAtMs = clockMs(),
                        books = merged.mergedRemoteBooks
                    )
                    pushRemoteSnapshotWithRecovery(client, dirUrl, fileUrl, tempFileUrl, nextSnapshot)
                    lastRemoteSnapshot = nextSnapshot
                }

                val now = clockMs()
                lastSyncedAtMs = now
                _state.value = SyncState.Synced(now)
                CoreLogger.i(TAG, "Sync complete (appliedToLocal=$appliedToLocal, pushed=${pushIfDirty && merged.needsRemotePush})")
                Result.success(appliedToLocal)
            } catch (t: Throwable) {
                CoreLogger.w(TAG, "WebDAV progress sync failed: ${t.message}")
                _state.value = SyncState.Failed(t.message ?: "Sync failed")
                Result.failure(t)
            }
        }
    }

    private suspend fun fetchRemoteSnapshotWithRetry(
        client: OkHttpClient,
        fileUrl: HttpUrl
    ): ProgressSyncSnapshot {
        var lastErr: Throwable? = null
        for (attempt in 1..MAX_RETRY_ATTEMPTS) {
            try {
                val reqBuilder = Request.Builder().url(fileUrl).get()
                lastETag?.let { reqBuilder.header("If-None-Match", it) }

                client.newCall(reqBuilder.build()).execute().use { response ->
                    CoreLogger.d(TAG, "Sync GET -> HTTP ${response.code}")
                    return when (response.code) {
                        304 -> lastRemoteSnapshot
                        404 -> {
                            lastETag = null
                            lastRemoteSnapshot = ProgressSyncSnapshot()
                            lastRemoteSnapshot
                        }
                        in 200..299 -> {
                            val body = response.body.string()
                            val parsed = ProgressSyncSnapshot.fromJsonString(body)
                            lastETag = response.header("ETag")
                            lastRemoteSnapshot = parsed
                            parsed
                        }
                        423, 502, 503, 504 -> {
                            throw RetryableHttpException(response.code, "Sync GET returned HTTP ${response.code}")
                        }
                        else -> throw IllegalStateException("Sync GET returned HTTP ${response.code}")
                    }
                }
            } catch (e: RetryableHttpException) {
                lastErr = e
                if (attempt == MAX_RETRY_ATTEMPTS) throw e
                val backoffMs = RETRY_BACKOFF_MS[attempt - 1]
                CoreLogger.w(TAG, "${e.message}; retrying GET #$attempt in ${backoffMs}ms")
                delay(backoffMs)
            } catch (e: IOException) {
                lastErr = e
                if (attempt == MAX_RETRY_ATTEMPTS) throw e
                val backoffMs = RETRY_BACKOFF_MS[attempt - 1]
                CoreLogger.w(TAG, "Sync GET I/O error (${e.message}); retrying #$attempt in ${backoffMs}ms")
                delay(backoffMs)
            }
        }
        throw lastErr ?: IllegalStateException("Sync GET failed")
    }

    private suspend fun pushRemoteSnapshotWithRecovery(
        client: OkHttpClient,
        dirUrl: HttpUrl,
        fileUrl: HttpUrl,
        tempFileUrl: HttpUrl,
        snapshot: ProgressSyncSnapshot
    ) {
        val jsonBody = snapshot.toJsonString()
        var lastErr: Throwable? = null

        for (attempt in 1..MAX_RETRY_ATTEMPTS) {
            try {
                val code = executePut(client, fileUrl, jsonBody)
                when {
                    code in 200..299 -> return
                    code == 404 || code == 409 -> {
                        ensureSyncDirectory(client, dirUrl)
                        val retryCode = executePut(client, fileUrl, jsonBody)
                        if (retryCode in 200..299) return
                        if (retryCode == 423) {
                            if (tryRecoverLockedUpload(client, fileUrl, tempFileUrl, jsonBody)) return
                        }
                        throw RetryableHttpException(retryCode, "Sync retry PUT returned HTTP $retryCode")
                    }
                    code == 423 -> {
                        CoreLogger.w(TAG, "Sync PUT returned HTTP 423 (Locked) on attempt #$attempt; attempting lock recovery")
                        if (tryRecoverLockedUpload(client, fileUrl, tempFileUrl, jsonBody)) return
                        throw RetryableHttpException(423, "Sync PUT returned HTTP 423")
                    }
                    code == 502 || code == 503 || code == 504 -> {
                        throw RetryableHttpException(code, "Sync PUT returned HTTP $code")
                    }
                    else -> throw IllegalStateException("Sync PUT returned HTTP $code")
                }
            } catch (e: RetryableHttpException) {
                lastErr = e
                if (attempt == MAX_RETRY_ATTEMPTS) throw e
                val backoffMs = RETRY_BACKOFF_MS[attempt - 1]
                CoreLogger.w(TAG, "${e.message}; retrying PUT #$attempt in ${backoffMs}ms")
                delay(backoffMs)
            } catch (e: IOException) {
                lastErr = e
                if (attempt == MAX_RETRY_ATTEMPTS) throw e
                val backoffMs = RETRY_BACKOFF_MS[attempt - 1]
                CoreLogger.w(TAG, "Sync PUT I/O error (${e.message}); retrying #$attempt in ${backoffMs}ms")
                delay(backoffMs)
            }
        }
        throw lastErr ?: IllegalStateException("Sync PUT failed")
    }

    /**
     * Breaks stale Koofr WebDAV 423 locks left behind by interrupted uploads:
     * 1. Attempts `PUT` to a temporary sibling file + WebDAV `MOVE` (`Overwrite: T`).
     * 2. Falls back to `DELETE` target file + fresh `PUT`.
     */
    private fun tryRecoverLockedUpload(
        client: OkHttpClient,
        fileUrl: HttpUrl,
        tempFileUrl: HttpUrl,
        jsonBody: String
    ): Boolean {
        // Strategy 1: Atomic PUT to temp file + MOVE Overwrite: T
        runCatching {
            val tmpCode = executePut(client, tempFileUrl, jsonBody)
            if (tmpCode in 200..299) {
                val moveReq = Request.Builder()
                    .url(tempFileUrl)
                    .method("MOVE", ByteArray(0).toRequestBody(null))
                    .header("Destination", fileUrl.toString())
                    .header("Overwrite", "T")
                    .build()
                client.newCall(moveReq).execute().use { moveResp ->
                    CoreLogger.i(TAG, "Sync 423 recovery MOVE -> HTTP ${moveResp.code}")
                    if (moveResp.isSuccessful) {
                        lastETag = moveResp.header("ETag")
                        return true
                    }
                }
                // Clean up leftover temp file on failed MOVE
                runCatching {
                    client.newCall(Request.Builder().url(tempFileUrl).delete().build()).execute().close()
                }
            }
        }

        // Strategy 2: DELETE locked target file + fresh PUT
        runCatching {
            client.newCall(Request.Builder().url(fileUrl).delete().build()).execute().use { delResp ->
                CoreLogger.i(TAG, "Sync 423 recovery DELETE -> HTTP ${delResp.code}")
            }
            val putCode = executePut(client, fileUrl, jsonBody)
            if (putCode in 200..299) {
                CoreLogger.i(TAG, "Sync 423 recovery DELETE+PUT succeeded (HTTP $putCode)")
                return true
            }
        }

        return false
    }

    private fun executePut(client: OkHttpClient, url: HttpUrl, jsonBody: String): Int {
        val req = Request.Builder()
            .url(url)
            .put(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        client.newCall(req).execute().use { resp ->
            CoreLogger.d(TAG, "Sync PUT ${url.encodedPath} -> HTTP ${resp.code}")
            if (resp.isSuccessful) {
                resp.header("ETag")?.let { lastETag = it }
            }
            return resp.code
        }
    }

    private fun ensureSyncDirectory(client: OkHttpClient, dirUrl: HttpUrl) {
        val mkcolReq = Request.Builder()
            .url(dirUrl)
            .method("MKCOL", ByteArray(0).toRequestBody(null))
            .build()
        client.newCall(mkcolReq).execute().use { mkcolResp ->
            CoreLogger.d(TAG, "Sync MKCOL -> HTTP ${mkcolResp.code}")
            if (!mkcolResp.isSuccessful && mkcolResp.code != 405) {
                throw IllegalStateException("Sync MKCOL returned HTTP ${mkcolResp.code}")
            }
        }
    }

    private fun resolveBookUrl(baseUrl: HttpUrl, relativePath: String): String {
        val builder = baseUrl.newBuilder()
        relativePath.split('/').filter { it.isNotEmpty() }.forEach { segment ->
            builder.addPathSegment(segment)
        }
        return builder.build().toString()
    }

    private class RetryableHttpException(val code: Int, message: String) : IOException(message)

    companion object {
        private const val TAG = "WebDavProgressSync"
        const val DEFAULT_PULL_COOLDOWN_MS = 30_000L
        const val SYNC_DIR_NAME = ".audiobook-streamer"
        const val SYNC_FILE_NAME = "progress-sync.json"
        private const val SYNC_TEMP_FILE_NAME = "progress-sync.tmp"
        private const val MAX_RETRY_ATTEMPTS = 3
        private val RETRY_BACKOFF_MS = longArrayOf(1_500L, 3_000L, 5_000L)
        private const val SYNC_CONNECT_TIMEOUT_SEC = 6L
        private const val SYNC_READ_TIMEOUT_SEC = 6L
        private const val SYNC_WRITE_TIMEOUT_SEC = 8L
        private const val SYNC_CALL_TIMEOUT_SEC = 10L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
