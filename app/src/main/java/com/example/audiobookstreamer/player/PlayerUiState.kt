package com.example.audiobookstreamer.player

/**
 * Playback lifecycle state exposed to the player UI.
 */
enum class PlaybackStatus {
    IDLE,
    LOADING,
    BUFFERING,
    READY,
    ENDED,
    ERROR
}

/**
 * Immutable UI snapshot for single-file streaming playback.
 */
data class PlayerUiState(
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val activeBookTitle: String = "",
    val rangeDiagnostics: RangeDiagnostics = RangeDiagnostics(),
    val errorMessage: String? = null
)
