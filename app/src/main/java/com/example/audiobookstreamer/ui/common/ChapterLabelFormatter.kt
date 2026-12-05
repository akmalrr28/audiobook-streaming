package com.example.audiobookstreamer.ui.common

/**
 * Formatted chapter subtitle pieces for the Now Playing header.
 *
 * @property positionLabel Always-present positional label, e.g. `"Chapter 4 of 24"`.
 * @property distinctTitle Non-null only when the embedded chapter title adds real information
 * beyond `"Chapter N"` (redundant prefixes like `"Chapter 4: "` are stripped).
 */
data class FormattedChapterSubtitle(
    val positionLabel: String,
    val distinctTitle: String?
)

/**
 * Formats chapter labels cleanly without repeating generic titles such as
 * `"Chapter 4 of 24 · Chapter 4"`.
 */
object ChapterLabelFormatter {

    private val GENERIC_CHAPTER_REGEX = Regex(
        pattern = """^(?:(?:chapter|chap\.?|ch\.?|part|track)\s*)?0*(\d+)\s*[:.\-–—]?\s*$""",
        option = RegexOption.IGNORE_CASE
    )

    private val CHAPTER_PREFIX_REGEX = Regex(
        pattern = """^(?:chapter|chap\.?|ch\.?)\s*0*(\d+)\s*[:.\-–—·]+\s*(.+)$""",
        option = RegexOption.IGNORE_CASE
    )

    fun format(
        chapterNumber: Int,
        totalChapters: Int,
        rawTitle: String?
    ): FormattedChapterSubtitle {
        val safeNumber = chapterNumber.coerceAtLeast(1)
        val safeTotal = totalChapters.coerceAtLeast(safeNumber)
        val positionLabel = "Chapter $safeNumber of $safeTotal"

        val trimmed = rawTitle?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return FormattedChapterSubtitle(positionLabel = positionLabel, distinctTitle = null)
        }

        val genericMatch = GENERIC_CHAPTER_REGEX.matchEntire(trimmed)
        if (genericMatch != null) {
            val parsedNum = genericMatch.groupValues[1].toIntOrNull()
            if (parsedNum == safeNumber) {
                return FormattedChapterSubtitle(positionLabel = positionLabel, distinctTitle = null)
            }
        }

        val prefixMatch = CHAPTER_PREFIX_REGEX.matchEntire(trimmed)
        if (prefixMatch != null) {
            val parsedNum = prefixMatch.groupValues[1].toIntOrNull()
            val remainder = prefixMatch.groupValues[2].trim()
            if (parsedNum == safeNumber && remainder.isNotEmpty()) {
                return FormattedChapterSubtitle(positionLabel = positionLabel, distinctTitle = remainder)
            }
        }

        return FormattedChapterSubtitle(positionLabel = positionLabel, distinctTitle = trimmed)
    }
}
