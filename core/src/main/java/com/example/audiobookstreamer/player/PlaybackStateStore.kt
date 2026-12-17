package com.example.audiobookstreamer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-scoped state store synchronizing [PlayerUiState] between [AudiobookPlaybackService] and UI.
 */
class PlaybackStateStore {
    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    val current: PlayerUiState
        get() = _uiState.value

    fun set(state: PlayerUiState) {
        _uiState.value = state
    }

    fun update(transform: (PlayerUiState) -> PlayerUiState) {
        _uiState.update(transform)
    }
}
