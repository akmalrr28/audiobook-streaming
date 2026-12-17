package com.example.audiobookstreamer.player

import com.example.audiobookstreamer.data.model.BookChapter

/**
 * Playback lifecycle state exposed to the player UI.
 */
enum class PlaybackStatus {
    IDLE,
    LOADING,
    BUFFERING,
    READY,
    RECONNECTING,
    ENDED,
    ERROR
}

enum class ChapterLoadState {
    NONE,
    LOADING,
    LOADED,
    UNAVAILABLE
}

/**
 * Immutable UI snapshot for streaming playback, network recovery, and optional chapter sidecar data.
 */
data class PlayerUiState(
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val isPlaying: Boolean = false,
    val isReconnecting: Boolean = false,
    val reconnectAttempt: Int = 0,
    val currentPositionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val activeBookId: String = "",
    val activeBookTitle: String = "",
    val activeCoverPath: String? = null,
    val playbackSpeed: Float = PlaybackSpeedConfig.DEFAULT_SPEED,
    val rangeDiagnostics: RangeDiagnostics = RangeDiagnostics(),
    val transferStats: TransferStats = TransferStats(),
    val chapterLoadState: ChapterLoadState = ChapterLoadState.NONE,
    val chapters: List<BookChapter> = emptyList(),
    val activeChapterIndex: Int? = null,
    val errorMessage: String? = null
) {
    val activeChapter: BookChapter?
        get() = activeChapterIndex?.let { chapters.getOrNull(it) }

    val hasPreviousChapter: Boolean
        get() = ChapterNavigator.previousChapterStartMs(chapters, currentPositionMs) != null

    val hasNextChapter: Boolean
        get() = ChapterNavigator.nextChapterStartMs(chapters, currentPositionMs) != null
}
