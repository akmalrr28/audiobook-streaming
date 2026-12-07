package com.example.audiobookstreamer.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Metadata
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.Chapter
import androidx.media3.extractor.metadata.flac.PictureFrame
import androidx.media3.extractor.metadata.id3.ApicFrame
import com.example.audiobookstreamer.data.model.BookChapter

/**
 * Extracts embedded chapters (MP4 Nero `chpl`, QuickTime chapter tracks, and MP3 ID3 `CHAP`
 * frames—all exposed as Media3 [Chapter] entries) plus embedded artwork bytes (`APIC` /
 * `PictureFrame`) from track metadata.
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

    /**
     * Extracts raw embedded artwork bytes (e.g. MP3 ID3 `APIC` or FLAC `PictureFrame`) from
     * Media3 [Tracks] metadata when playing non-MP4 formats.
     */
    fun extractEmbeddedCoverBytes(tracks: Tracks): ByteArray? {
        for (group in tracks.groups) {
            for (trackIndex in 0 until group.length) {
                val metadata = group.getTrackFormat(trackIndex).metadata ?: continue
                extractCoverBytesFromMetadata(metadata)?.let { return it }
            }
        }
        return null
    }

    internal fun extractCoverBytesFromMetadata(metadata: Metadata): ByteArray? {
        for (i in 0 until metadata.length()) {
            when (val entry = metadata.get(i)) {
                is ApicFrame -> if (entry.pictureData.isNotEmpty()) return entry.pictureData
                is PictureFrame -> if (entry.pictureData.isNotEmpty()) return entry.pictureData
            }
        }
        return null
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
