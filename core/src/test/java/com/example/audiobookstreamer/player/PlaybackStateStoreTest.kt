package com.example.audiobookstreamer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStateStoreTest {

    @Test
    fun updatesAndExposesCurrentPlaybackUiState() {
        val store = PlaybackStateStore()
        assertEquals(PlaybackStatus.IDLE, store.current.status)

        store.update {
            it.copy(
                status = PlaybackStatus.READY,
                isPlaying = true,
                activeBookTitle = "Sample Book",
                playbackSpeed = 1.5f
            )
        }

        assertEquals(PlaybackStatus.READY, store.uiState.value.status)
        assertTrue(store.uiState.value.isPlaying)
        assertEquals("Sample Book", store.current.activeBookTitle)
        assertEquals(1.5f, store.current.playbackSpeed, 0.001f)
    }
}
