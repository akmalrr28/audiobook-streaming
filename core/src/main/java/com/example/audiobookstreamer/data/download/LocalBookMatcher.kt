package com.example.audiobookstreamer.data.download

import com.example.audiobookstreamer.data.model.SupportedAudioFormats
import com.example.audiobookstreamer.data.model.WebDavItem
import kotlin.math.abs

data class LocalAudioFileCandidate(
    val fileName: String,
    val localLocation: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long = 0L
)

/**
 * Matches manually copied or previously downloaded local audiobook files against the WebDAV
 * catalog so offline badges and direct local playback work automatically even when files were
 * transferred outside the app (USB, Quick Share, file manager, etc.).
 */
object LocalBookMatcher {

    /**
     * Maximum relative byte-size tolerance when WebDAV reports a known file size (0.5%) so
     * exact copies match reliably while incomplete/half-copied files are rejected.
     */
    private const val SIZE_TOLERANCE_RATIO = 0.005

    fun matchCatalogBooks(
        catalogBooks: List<WebDavItem>,
        localFiles: List<LocalAudioFileCandidate>,
        existingValidRecords: Map<String, DownloadedBookRecord>
    ): Map<String, DownloadedBookRecord> {
        val result = LinkedHashMap(existingValidRecords)
        if (catalogBooks.isEmpty() || localFiles.isEmpty()) return result

        val eligibleLocal = localFiles.filter { candidate ->
            candidate.sizeBytes > 0L &&
                !candidate.fileName.endsWith(".part", ignoreCase = true) &&
                SupportedAudioFormats.isSupportedAudioFile(candidate.fileName)
        }
        if (eligibleLocal.isEmpty()) return result

        val byExactLowerName = HashMap<String, MutableList<LocalAudioFileCandidate>>()
        val bySanitizedLowerName = HashMap<String, MutableList<LocalAudioFileCandidate>>()
        for (candidate in eligibleLocal) {
            val lower = candidate.fileName.trim().lowercase()
            byExactLowerName.getOrPut(lower) { mutableListOf() }.add(candidate)

            val sanitized = DownloadFileNameSanitizer.sanitizeFileName(candidate.fileName).lowercase()
            bySanitizedLowerName.getOrPut(sanitized) { mutableListOf() }.add(candidate)
        }

        val claimedLocations = result.values.mapTo(HashSet()) { it.localLocation }

        for (book in catalogBooks) {
            if (book.isDirectory || book.bookId.isBlank()) continue
            if (book.bookId in result) continue

            val rawLower = book.name.trim().lowercase()
            val sanitizedName = DownloadFileNameSanitizer.sanitizeFileName(book.name, book.bookId)
            val sanitizedLower = sanitizedName.lowercase()
            val disambiguatedLower = DownloadFileNameSanitizer
                .disambiguateFileName(sanitizedName, book.bookId)
                .lowercase()

            val pool = LinkedHashSet<LocalAudioFileCandidate>().apply {
                byExactLowerName[rawLower]?.let(::addAll)
                byExactLowerName[sanitizedLower]?.let(::addAll)
                byExactLowerName[disambiguatedLower]?.let(::addAll)
                bySanitizedLowerName[sanitizedLower]?.let(::addAll)
            }.filter { it.localLocation !in claimedLocations }

            if (pool.isEmpty()) continue

            val bestMatch = selectBestCandidate(pool, expectedSizeBytes = book.sizeBytes) ?: continue
            claimedLocations.add(bestMatch.localLocation)
            result[book.bookId] = DownloadedBookRecord(
                bookId = book.bookId,
                fileName = bestMatch.fileName,
                localLocation = bestMatch.localLocation,
                sizeBytes = bestMatch.sizeBytes,
                downloadedAtMs = bestMatch.lastModifiedMs.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
        }

        return result
    }

    private fun selectBestCandidate(
        candidates: List<LocalAudioFileCandidate>,
        expectedSizeBytes: Long?
    ): LocalAudioFileCandidate? {
        if (expectedSizeBytes == null || expectedSizeBytes <= 0L) {
            return candidates.maxByOrNull { it.lastModifiedMs }
        }
        // Prefer an exact byte-size match first.
        candidates.firstOrNull { it.sizeBytes == expectedSizeBytes }?.let { return it }

        // Otherwise allow only tiny tolerance (e.g. minor metadata variance) and reject partial copies.
        val maxDelta = (expectedSizeBytes * SIZE_TOLERANCE_RATIO).toLong().coerceAtLeast(1024L)
        return candidates
            .filter { abs(it.sizeBytes - expectedSizeBytes) <= maxDelta }
            .minByOrNull { abs(it.sizeBytes - expectedSizeBytes) }
    }
}
