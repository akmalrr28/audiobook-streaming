package com.example.audiobookstreamer.data.sync

import com.example.audiobookstreamer.player.PlaybackSpeedConfig
import org.json.JSONObject

/**
 * Per-book listening progress entry stored in `<webdavRoot>/.audiobook-streamer/progress-sync.json`.
 * Keyed by normalized [relativePath] so Android and Windows match the same book regardless of
 * URL host/trailing-slash differences.
 */
data class SyncBookEntry(
    val relativePath: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    val playbackSpeed: Float,
    val updatedAtMs: Long,
    val deviceName: String = ""
)

data class ProgressSyncSnapshot(
    val version: Int = CURRENT_VERSION,
    val updatedAtMs: Long = 0L,
    val books: Map<String, SyncBookEntry> = emptyMap()
) {
    fun toJsonString(): String {
        val root = JSONObject()
        root.put("version", version)
        root.put("updatedAtMs", updatedAtMs)
        val booksObj = JSONObject()
        books.toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (key, entry) ->
            val item = JSONObject()
            item.put("relativePath", entry.relativePath)
            item.put("title", entry.title)
            item.put("positionMs", entry.positionMs.coerceAtLeast(0L))
            item.put("durationMs", entry.durationMs.coerceAtLeast(0L))
            item.put("playbackSpeed", PlaybackSpeedConfig.clampAndSnap(entry.playbackSpeed).toDouble())
            item.put("updatedAtMs", entry.updatedAtMs)
            if (entry.deviceName.isNotBlank()) {
                item.put("deviceName", entry.deviceName)
            }
            booksObj.put(key, item)
        }
        root.put("books", booksObj)
        return root.toString(2)
    }

    companion object {
        const val CURRENT_VERSION = 1

        fun normalizeRelativePath(raw: String): String {
            return raw.trim()
                .replace('\\', '/')
                .trimStart('/')
                .replace(Regex("/+"), "/")
        }

        fun fromJsonString(raw: String): ProgressSyncSnapshot {
            if (raw.isBlank()) return ProgressSyncSnapshot()
            val root = JSONObject(raw)
            val version = root.optInt("version", CURRENT_VERSION)
            val updatedAtMs = root.optLong("updatedAtMs", 0L)
            val booksJson = root.optJSONObject("books") ?: JSONObject()
            val map = LinkedHashMap<String, SyncBookEntry>()
            val keys = booksJson.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val obj = booksJson.optJSONObject(rawKey) ?: continue
                val rel = normalizeRelativePath(obj.optString("relativePath", rawKey))
                if (rel.isEmpty()) continue
                map[rel] = SyncBookEntry(
                    relativePath = rel,
                    title = obj.optString("title", rel.substringAfterLast('/')),
                    positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                    durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                    playbackSpeed = PlaybackSpeedConfig.clampAndSnap(
                        obj.optDouble("playbackSpeed", PlaybackSpeedConfig.DEFAULT_SPEED.toDouble()).toFloat()
                    ),
                    updatedAtMs = obj.optLong("updatedAtMs", 0L).coerceAtLeast(0L),
                    deviceName = obj.optString("deviceName", "")
                )
            }
            return ProgressSyncSnapshot(version = version, updatedAtMs = updatedAtMs, books = map)
        }
    }
}
