package com.example.audiobookstreamer.desktop.os

import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.player.PlaybackStatus
import com.example.audiobookstreamer.player.PlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WindowsSmtcBridgeTest {

    private class FakeSmtcBackend(private val initSucceeds: Boolean = true) : WindowsSmtcBackend {
        var onButton: ((Int) -> Unit)? = null
        var onSeek: ((Long) -> Unit)? = null
        var enabled: Boolean? = null
        var status: Int? = null
        var controlsCount = 0
        var metadataUpdates = mutableListOf<List<String>>()
        var timelineUpdates = mutableListOf<Triple<Long, Long, Long>>()
        var clearCount = 0
        var shutdownCount = 0

        override fun init(onButton: (Int) -> Unit, onSeek: (Long) -> Unit): Boolean {
            if (!initSucceeds) return false
            this.onButton = onButton
            this.onSeek = onSeek
            return true
        }

        override fun setEnabled(enabled: Boolean) {
            this.enabled = enabled
        }

        override fun setPlaybackStatus(status: Int) {
            this.status = status
        }

        override fun setControls(
            canPlay: Boolean,
            canPause: Boolean,
            canStop: Boolean,
            canPrevious: Boolean,
            canNext: Boolean,
            canRewind: Boolean,
            canFastForward: Boolean
        ) {
            controlsCount++
        }

        override fun updateMetadata(title: String, artist: String, albumTitle: String, thumbnailPath: String) {
            metadataUpdates.add(listOf(title, artist, albumTitle, thumbnailPath))
        }

        override fun updateTimeline(startMs: Long, endMs: Long, positionMs: Long) {
            timelineUpdates.add(Triple(startMs, endMs, positionMs))
        }

        override fun clear() {
            clearCount++
        }

        override fun shutdown() {
            shutdownCount++
        }
    }

    @Test
    fun `publishes book metadata, chapter subtitle, status, and chapter-scoped timeline`() {
        val backend = FakeSmtcBackend()
        var now = 10_000L
        val bridge = WindowsSmtcBridge(
            onPlay = {},
            onPause = {},
            onStop = {},
            onNext = {},
            onPrevious = {},
            onRewind = {},
            onFastForward = {},
            onSeekTo = {},
            backend = backend,
            nowMsProvider = { now }
        )

        assertTrue(bridge.start())
        assertTrue(bridge.isActive)

        val chapters = listOf(
            BookChapter(0, "Chapter 1. Prologue", 0L, 600_000L),
            BookChapter(1, "Chapter 2. Darrow", 600_000L, 1_800_000L)
        )
        val playing = PlayerUiState(
            status = PlaybackStatus.READY,
            isPlaying = true,
            currentPositionMs = 720_000L,
            durationMs = 3_600_000L,
            activeBookId = "book-1",
            activeBookTitle = "Red Rising - 06 Light Bringer.m4b",
            activeCoverPath = "C:\\covers\\book1.jpg",
            chapters = chapters,
            activeChapterIndex = 1
        )

        bridge.updateState(playing)

        assertEquals(true, backend.enabled)
        assertEquals(WindowsSmtcLibrary.STATUS_PLAYING, backend.status)
        assertEquals(1, backend.controlsCount)
        assertEquals(1, backend.metadataUpdates.size)
        assertEquals(
            listOf("Red Rising - 06 Light Bringer", "Chapter 2. Darrow", "Red Rising - 06 Light Bringer", "C:\\covers\\book1.jpg"),
            backend.metadataUpdates.last()
        )
        // Chapter 2 spans 600_000..1_800_000 -> duration 1_200_000, offset 120_000
        assertEquals(listOf(Triple(0L, 1_200_000L, 120_000L)), backend.timelineUpdates)

        // Small 500ms tick within throttle interval does not spam metadata or timeline
        now += 500L
        bridge.updateState(playing.copy(currentPositionMs = 720_500L))
        assertEquals(1, backend.metadataUpdates.size)
        assertEquals(1, backend.timelineUpdates.size)

        // Pausing updates status & timeline immediately without duplicating metadata
        now += 500L
        bridge.updateState(playing.copy(isPlaying = false, currentPositionMs = 720_900L))
        assertEquals(WindowsSmtcLibrary.STATUS_PAUSED, backend.status)
        assertEquals(1, backend.metadataUpdates.size)
        assertEquals(2, backend.timelineUpdates.size)

        // Clearing active book clears SMTC session
        bridge.updateState(PlayerUiState())
        assertEquals(1, backend.clearCount)

        bridge.close()
        assertFalse(bridge.isActive)
        assertEquals(1, backend.shutdownCount)
    }

    @Test
    fun `dispatches SMTC hardware buttons and translates chapter-scoped seek back to book position`() {
        val backend = FakeSmtcBackend()
        val events = mutableListOf<String>()
        var lastSeekTarget = -1L

        val bridge = WindowsSmtcBridge(
            onPlay = { events.add("play") },
            onPause = { events.add("pause") },
            onStop = { events.add("stop") },
            onNext = { events.add("next") },
            onPrevious = { events.add("prev") },
            onRewind = { events.add("rew") },
            onFastForward = { events.add("ff") },
            onSeekTo = { lastSeekTarget = it },
            backend = backend
        )
        assertTrue(bridge.start())

        bridge.updateState(
            PlayerUiState(
                status = PlaybackStatus.READY,
                isPlaying = true,
                currentPositionMs = 650_000L,
                durationMs = 2_000_000L,
                activeBookId = "b1",
                activeBookTitle = "Book.m4b",
                chapters = listOf(
                    BookChapter(0, "Ch 1", 0L, 600_000L),
                    BookChapter(1, "Ch 2", 600_000L, 1_500_000L)
                ),
                activeChapterIndex = 1
            )
        )

        backend.onButton?.invoke(WindowsSmtcLibrary.BUTTON_PAUSE)
        backend.onButton?.invoke(WindowsSmtcLibrary.BUTTON_PLAY)
        backend.onButton?.invoke(WindowsSmtcLibrary.BUTTON_PREVIOUS)
        backend.onButton?.invoke(WindowsSmtcLibrary.BUTTON_NEXT)
        backend.onButton?.invoke(WindowsSmtcLibrary.BUTTON_REWIND)
        backend.onButton?.invoke(WindowsSmtcLibrary.BUTTON_FAST_FORWARD)
        backend.onButton?.invoke(WindowsSmtcLibrary.BUTTON_STOP)

        assertEquals(listOf("pause", "play", "prev", "next", "rew", "ff", "stop"), events)

        // Seeking to 90_000ms inside Ch 2 (starts at 600_000ms) -> 690_000ms absolute
        backend.onSeek?.invoke(90_000L)
        assertEquals(690_000L, lastSeekTarget)
    }

    @Test
    fun `start returns false cleanly when native SMTC backend is unavailable`() {
        val backend = FakeSmtcBackend(initSucceeds = false)
        val bridge = WindowsSmtcBridge(
            onPlay = {},
            onPause = {},
            onStop = {},
            onNext = {},
            onPrevious = {},
            onRewind = {},
            onFastForward = {},
            onSeekTo = {},
            backend = backend
        )
        assertFalse(bridge.start())
        assertFalse(bridge.isActive)
    }

    @Test
    fun `native JNA bridge initializes and updates Windows SMTC cleanly when DLL is present`() {
        val os = System.getProperty("os.name").lowercase()
        val dll = File("native/windows-x64/audiobook_smtc.dll").takeIf { it.isFile }
            ?: File("desktop/native/windows-x64/audiobook_smtc.dll").takeIf { it.isFile }
        if (!os.contains("win") || dll == null) return

        val bridge = WindowsSmtcBridge(
            onPlay = {},
            onPause = {},
            onStop = {},
            onNext = {},
            onPrevious = {},
            onRewind = {},
            onFastForward = {},
            onSeekTo = {}
        )
        assertTrue("Expected native Windows SMTC to initialize with ${dll.absolutePath}", bridge.start())
        try {
            bridge.updateState(
                PlayerUiState(
                    status = PlaybackStatus.READY,
                    isPlaying = true,
                    currentPositionMs = 15_000L,
                    durationMs = 120_000L,
                    activeBookId = "jna-smoke",
                    activeBookTitle = "Smoke Test Audiobook.m4b"
                )
            )
            bridge.updateState(PlayerUiState())
        } finally {
            bridge.close()
        }
        assertFalse(bridge.isActive)
    }
}
