package com.example.audiobookstreamer.data.webdav

import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.data.model.BookChapters
import org.json.JSONException
import org.json.JSONObject

/**
 * Parses `<basename>.chapters.json` sidecar files produced by tools/prepare_book.py.
 */
object ChapterSidecarParser {

    fun parse(jsonText: String): Result<BookChapters> {
        if (jsonText.isBlank()) {
            return Result.failure(IllegalArgumentException("File sidecar chapter kosong."))
        }

        return try {
            val root = JSONObject(jsonText)
            val title = root.optString("title", "").trim()
            val durationMs = root.optLong("duration_ms", 0L).coerceAtLeast(0L)
            val rawChapters = root.optJSONArray("chapters")

            val chapters = buildList {
                if (rawChapters != null) {
                    for (i in 0 until rawChapters.length()) {
                        val obj = rawChapters.optJSONObject(i) ?: continue
                        val startMs = obj.optLong("start_ms", -1L)
                        if (startMs < 0L) continue
                        val rawEndMs = obj.optLong("end_ms", startMs)
                        val endMs = rawEndMs.coerceAtLeast(startMs)
                        val index = obj.optInt("index", i)
                        val chapterTitle = obj.optString("title", "").trim()
                            .ifEmpty { "Chapter ${i + 1}" }

                        add(
                            BookChapter(
                                index = index,
                                title = chapterTitle,
                                startMs = startMs,
                                endMs = endMs
                            )
                        )
                    }
                }
            }.sortedBy { it.startMs }

            Result.success(
                BookChapters(
                    title = title,
                    durationMs = durationMs,
                    chapters = chapters
                )
            )
        } catch (e: JSONException) {
            Result.failure(IllegalArgumentException("Format JSON sidecar chapter tidak valid.", e))
        }
    }
}
