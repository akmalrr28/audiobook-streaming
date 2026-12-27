package com.example.audiobookstreamer.data.sync

import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.player.PlaybackSpeedConfig

/**
 * Deterministic Last-Write-Wins (LWW) merger between local SQLite/Room progress and the remote
 * WebDAV sync snapshot.
 */
object ProgressSyncMerger {

    /**
     * Small timestamp tolerance (2s) so identical writes with tiny clock skew do not thrash.
     */
    private const val TIMESTAMP_TIE_TOLERANCE_MS = 2_000L

    data class MergeResult(
        val mergedRemoteBooks: Map<String, SyncBookEntry>,
        val updatesForLocal: List<SyncBookEntry>,
        val needsRemotePush: Boolean
    )

    fun merge(
        localProgress: List<BookProgress>,
        remoteSnapshot: ProgressSyncSnapshot,
        deviceName: String
    ): MergeResult {
        val localBySyncKey = LinkedHashMap<String, BookProgress>()
        for (item in localProgress) {
            val accountId = BookIdentity.extractAccountId(item.bookId)
            val key = BookIdentity.buildSyncKey(accountId, item.relativePath)
            if (key.isEmpty()) continue
            val existing = localBySyncKey[key]
            if (existing == null || item.lastPlayedAt >= existing.lastPlayedAt) {
                localBySyncKey[key] = item
            }
        }

        val allKeys = LinkedHashSet<String>().apply {
            addAll(remoteSnapshot.books.keys)
            addAll(localBySyncKey.keys)
        }

        val mergedRemote = LinkedHashMap<String, SyncBookEntry>()
        val updatesForLocal = mutableListOf<SyncBookEntry>()
        var needsPush = false

        for (key in allKeys) {
            val local = localBySyncKey[key]
            val remote = remoteSnapshot.books[key]

            when {
                local != null && remote == null -> {
                    val entry = local.toSyncEntry(deviceName)
                    mergedRemote[key] = entry
                    needsPush = true
                }
                local == null && remote != null -> {
                    mergedRemote[key] = remote
                    updatesForLocal.add(remote)
                }
                local != null && remote != null -> {
                    val bestDuration = maxOf(local.durationMs, remote.durationMs)
                    val deltaMs = remote.updatedAtMs - local.lastPlayedAt
                    when {
                        deltaMs > TIMESTAMP_TIE_TOLERANCE_MS -> {
                            // Remote is strictly newer -> pull to local seamlessly.
                            val winner = remote.copy(durationMs = bestDuration)
                            mergedRemote[key] = winner
                            updatesForLocal.add(winner)
                            if (bestDuration != remote.durationMs) needsPush = true
                        }
                        deltaMs < -TIMESTAMP_TIE_TOLERANCE_MS -> {
                            // Local is strictly newer -> push to remote.
                            val winner = local.toSyncEntry(deviceName).copy(durationMs = bestDuration)
                            mergedRemote[key] = winner
                            needsPush = true
                        }
                        else -> {
                            // Within tie tolerance: prefer non-zero / further position, avoid needless push.
                            if (remote.positionMs > local.positionMs) {
                                val winner = remote.copy(durationMs = bestDuration)
                                mergedRemote[key] = winner
                                updatesForLocal.add(winner)
                            } else {
                                val winner = local.toSyncEntry(deviceName).copy(durationMs = bestDuration)
                                mergedRemote[key] = winner
                                if (winner.positionMs != remote.positionMs ||
                                    winner.playbackSpeed != remote.playbackSpeed ||
                                    winner.durationMs != remote.durationMs
                                ) {
                                    needsPush = true
                                }
                            }
                        }
                    }
                }
            }
        }

        return MergeResult(
            mergedRemoteBooks = mergedRemote,
            updatesForLocal = updatesForLocal,
            needsRemotePush = needsPush
        )
    }

    private fun BookProgress.toSyncEntry(deviceName: String): SyncBookEntry {
        val accountId = BookIdentity.extractAccountId(bookId)
        val normalizedRelPath = ProgressSyncSnapshot.normalizeRelativePath(relativePath)
        return SyncBookEntry(
            relativePath = normalizedRelPath,
            title = title,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            playbackSpeed = PlaybackSpeedConfig.clampAndSnap(playbackSpeed),
            updatedAtMs = lastPlayedAt.coerceAtLeast(0L),
            deviceName = deviceName,
            accountId = accountId
        )
    }
}
