package com.example.audiobookstreamer.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Metadata
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.Chapter
import com.example.audiobookstreamer.data.model.BookChapter

/**
 * Extracts embedded MP4/M4B chapters (Nero `chpl` and QuickTime chapter tracks)
 * exposed by Media3's [Mp4Extractor] in track format metadata.
 */
@OptIn(UnstableApi::class)
object EmbeddedChapterExtractor {

    internal data class RawChapter(
        val startTimeMs: Long,
        val endTimeMs: Long = C.TIME_UNSET,
        val title: String? = null,
        val isHidden: Boolean = false
    )

    fun extractFromTracks(tracks: Tracks, durationMs: Long = 0L): List<BookChapter> {
        val rawChapters = mutableListOf<RawChapter>()
        for (group in tracks.groups) {
            for (trackIndex in 0 until group.length) {
                val metadata = group.getTrackFormat(trackIndex).metadata ?: continue
                collectChapters(metadata, rawChapters)
            }
        }
        return normalizeChapters(rawChapters, durationMs)
    }

    fun extractFromMetadata(metadata: Metadata, durationMs: Long = 0L): List<BookChapter> {
        val rawChapters = mutableListOf<RawChapter>()
        collectChapters(metadata, rawChapters)
        return normalizeChapters(rawChapters, durationMs)
    }

    private fun collectChapters(metadata: Metadata, out: MutableList<RawChapter>) {
        for (i in 0 until metadata.length()) {
            val entry = metadata.get(i)
            if (entry is Chapter && !entry.isHidden && entry.startTimeMs >= 0L) {
                out.add(
                    RawChapter(
                        startTimeMs = entry.startTimeMs,
                        endTimeMs = entry.endTimeMs,
                        title = entry.title?.value,
                        isHidden = entry.isHidden
                    )
                )
            }
        }
    }

    internal fun normalizeChapters(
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
                rawEndMs != C.TIME_UNSET && rawEndMs >= startMs -> rawEndMs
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
