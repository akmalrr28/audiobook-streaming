package com.example.audiobookstreamer.player

import com.example.audiobookstreamer.data.model.BookChapter

/**
 * Pure-JVM chapter normalization helper shared by `:core` (`LazyMp4ChapterLoader`)
 * and `:app` (`EmbeddedChapterExtractor`).
 */
object ChapterNormalizer {
    const val TIME_UNSET: Long = Long.MIN_VALUE + 1 // matches Media3 C.TIME_UNSET

    data class RawChapter(
        val startTimeMs: Long,
        val endTimeMs: Long = TIME_UNSET,
        val title: String? = null,
        val isHidden: Boolean = false
    )

    fun normalizeChapters(
        rawChapters: List<RawChapter>,
        durationMs: Long = 0L
    ): List<BookChapter> {
        if (rawChapters.isEmpty()) return emptyList()
        val sorted = rawChapters
            .filter { !it.isHidden && it.startTimeMs >= 0L }
            .sortedBy { it.startTimeMs }
        if (sorted.isEmpty()) return emptyList()

        return sorted.mapIndexed { idx, chapter ->
            val startMs = chapter.startTimeMs
            val nextStartMs = sorted.getOrNull(idx + 1)?.startTimeMs
            val rawEndMs = chapter.endTimeMs
            val inferredEndMs = when {
                rawEndMs != TIME_UNSET && rawEndMs >= startMs -> rawEndMs
                nextStartMs != null && nextStartMs >= startMs -> nextStartMs
                durationMs > startMs -> durationMs
                else -> startMs
            }
            val title = chapter.title?.trim().orEmpty()
                .ifEmpty { "Chapter ${idx + 1}" }

            BookChapter(
                index = idx,
                title = title,
                startMs = startMs,
                endMs = inferredEndMs
            )
        }
    }
}
