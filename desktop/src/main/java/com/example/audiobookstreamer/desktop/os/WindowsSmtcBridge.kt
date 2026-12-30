package com.example.audiobookstreamer.desktop.os

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.player.PlaybackStatus
import com.example.audiobookstreamer.player.PlayerUiState
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import com.sun.jna.WString
import java.io.Closeable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Platform abstraction over native Windows SMTC calls so [WindowsSmtcBridge] can be
 * thoroughly unit-tested on any JVM without requiring native DLLs.
 */
interface WindowsSmtcBackend {
    fun init(onButton: (Int) -> Unit, onSeek: (Long) -> Unit): Boolean
    fun setEnabled(enabled: Boolean)
    fun setPlaybackStatus(status: Int)
    fun setControls(
        canPlay: Boolean,
        canPause: Boolean,
        canStop: Boolean,
        canPrevious: Boolean,
        canNext: Boolean,
        canRewind: Boolean,
        canFastForward: Boolean
    )
    fun updateMetadata(title: String, artist: String, albumTitle: String, thumbnailPath: String)
    fun updateTimeline(startMs: Long, endMs: Long, positionMs: Long)
    fun clear()
    fun shutdown()
}

/**
 * Native JNA implementation backed by `audiobook_smtc.dll`.
 * Keeps strong references to JNA callbacks for the full bridge lifetime and dispatches
 * WinRT events off the COM RPC thread onto a dedicated daemon executor.
 */
class JnaWindowsSmtcBackend(
    private val loader: () -> Result<WindowsSmtcLibrary> = { WindowsSmtcLibrary.load() }
) : WindowsSmtcBackend {

    private var lib: WindowsSmtcLibrary? = null
    private var buttonCallbackRef: WindowsSmtcLibrary.ButtonCallback? = null
    private var seekCallbackRef: WindowsSmtcLibrary.SeekCallback? = null
    private var dispatchExecutor: ExecutorService? = null

    override fun init(onButton: (Int) -> Unit, onSeek: (Long) -> Unit): Boolean {
        if (!System.getProperty("os.name").lowercase().contains("win")) return false
        val loaded = loader().getOrElse { err ->
            CoreLogger.w(TAG, "audiobook_smtc.dll unavailable (${err.message}); will fall back to global hotkeys.")
            return false
        }

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "windows-smtc-dispatch").apply { isDaemon = true }
        }
        val btnCb = object : WindowsSmtcLibrary.ButtonCallback {
            override fun invoke(buttonId: Int) {
                executor.execute { runCatching { onButton(buttonId) } }
            }
        }
        val seekCb = object : WindowsSmtcLibrary.SeekCallback {
            override fun invoke(positionMs: Long) {
                executor.execute { runCatching { onSeek(positionMs) } }
            }
        }

        val rc = loaded.smtc_init(btnCb, seekCb)
        if (rc != 0) {
            CoreLogger.w(TAG, "Windows SMTC init failed (HRESULT=0x${rc.toUInt().toString(16)}); falling back to global hotkeys.")
            executor.shutdownNow()
            return false
        }

        lib = loaded
        dispatchExecutor = executor
        buttonCallbackRef = btnCb
        seekCallbackRef = seekCb
        CoreLogger.i(TAG, "Windows SMTC media session initialized.")
        return true
    }

    override fun setEnabled(enabled: Boolean) {
        runCatching { lib?.smtc_set_enabled(if (enabled) 1 else 0) }
    }

    override fun setPlaybackStatus(status: Int) {
        runCatching { lib?.smtc_set_playback_status(status) }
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
        runCatching {
            lib?.smtc_set_controls(
                if (canPlay) 1 else 0,
                if (canPause) 1 else 0,
                if (canStop) 1 else 0,
                if (canPrevious) 1 else 0,
                if (canNext) 1 else 0,
                if (canRewind) 1 else 0,
                if (canFastForward) 1 else 0
            )
        }
    }

    override fun updateMetadata(title: String, artist: String, albumTitle: String, thumbnailPath: String) {
        runCatching {
            lib?.smtc_update_metadata(
                WString(title),
                WString(artist),
                WString(albumTitle),
                WString(thumbnailPath)
            )
        }
    }

    override fun updateTimeline(startMs: Long, endMs: Long, positionMs: Long) {
        runCatching { lib?.smtc_update_timeline(startMs, endMs, positionMs) }
    }

    override fun clear() {
        runCatching { lib?.smtc_clear() }
    }

    override fun shutdown() {
        runCatching { lib?.smtc_shutdown() }
        lib = null
        dispatchExecutor?.shutdownNow()
        dispatchExecutor = null
        buttonCallbackRef = null
        seekCallbackRef = null
    }

    private companion object {
        const val TAG = "WindowsSmtc"
    }
}

/**
 * Integrates Audiobook Streamer Desktop with Windows 10/11 System Media Transport Controls (SMTC):
 * - Publishes book title, active chapter subtitle, cover artwork, playback state, and timeline
 *   to the Windows 10 Volume OSD flyout and Windows 11 Quick Settings / Lock Screen media card.
 * - Routes Bluetooth headset, keyboard, and Volume OSD media controls (`Play`, `Pause`, `Stop`,
 *   `Next`, `Previous`, `Rewind`, `FastForward`, `Seek`) reliably even while minimized to System Tray
 *   or working in another application.
 */
class WindowsSmtcBridge(
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onStop: () -> Unit,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onRewind: () -> Unit,
    private val onFastForward: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val backend: WindowsSmtcBackend = JnaWindowsSmtcBackend(),
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() }
) : Closeable {

    private val active = AtomicBoolean(false)
    private val lock = Any()

    private var sessionPublished = false
    private var lastStatus: Int = -1
    private var lastBookId: String = ""
    private var lastTitle: String = ""
    private var lastArtist: String = ""
    private var lastCoverPath: String = ""
    private var lastTimelineSentAtMs: Long = 0L
    private var lastTimelinePosMs: Long = -1L
    private var lastTimelineEndMs: Long = -1L

    @Volatile private var activeTimelineBaseMs: Long = 0L

    val isActive: Boolean
        get() = active.get()

    /**
     * Attempts to initialize the native Windows SMTC session.
     * @return `true` if Windows SMTC is active (no `RegisterHotKey` fallback needed).
     */
    fun start(): Boolean {
        if (active.get()) return true
        val ok = backend.init(
            onButton = ::handleButton,
            onSeek = ::handleSeek
        )
        if (ok) {
            active.set(true)
        }
        return ok
    }

    fun updateState(state: PlayerUiState) {
        if (!active.get()) return
        synchronized(lock) {
            if (!active.get()) return

            if (state.activeBookId.isEmpty()) {
                if (sessionPublished) {
                    backend.clear()
                    resetSnapshot()
                }
                return
            }

            if (!sessionPublished) {
                backend.setEnabled(true)
                backend.setControls(
                    canPlay = true,
                    canPause = true,
                    canStop = true,
                    canPrevious = true,
                    canNext = true,
                    canRewind = true,
                    canFastForward = true
                )
                sessionPublished = true
            }

            val nextStatus = when {
                state.isPlaying -> WindowsSmtcLibrary.STATUS_PLAYING
                state.status == PlaybackStatus.ENDED -> WindowsSmtcLibrary.STATUS_STOPPED
                else -> WindowsSmtcLibrary.STATUS_PAUSED
            }
            val statusChanged = nextStatus != lastStatus
            if (statusChanged) {
                backend.setPlaybackStatus(nextStatus)
                lastStatus = nextStatus
            }

            val activeChapter = state.activeChapterIndex?.let { state.chapters.getOrNull(it) }
            val title = BookTitleFormatter.format(state.activeBookTitle)
                .ifBlank { DEFAULT_APP_NAME }
            val artist = activeChapter?.title?.trim()?.takeIf { it.isNotBlank() }
                ?: DEFAULT_APP_NAME
            val coverPath = state.activeCoverPath.orEmpty()
            val bookChanged = state.activeBookId != lastBookId

            if (bookChanged || title != lastTitle || artist != lastArtist || coverPath != lastCoverPath) {
                backend.updateMetadata(
                    title = title,
                    artist = artist,
                    albumTitle = title,
                    thumbnailPath = coverPath
                )
                lastBookId = state.activeBookId
                lastTitle = title
                lastArtist = artist
                lastCoverPath = coverPath
            }

            // Chapter-scoped timeline when chapters exist (smoother scrubbing for long audiobooks),
            // otherwise full-book timeline.
            val timelineBaseMs: Long
            val timelineEndMs: Long
            val timelinePosMs: Long
            if (activeChapter != null && activeChapter.endMs > activeChapter.startMs) {
                timelineBaseMs = activeChapter.startMs
                timelineEndMs = activeChapter.endMs - activeChapter.startMs
                timelinePosMs = (state.currentPositionMs - activeChapter.startMs).coerceIn(0L, timelineEndMs)
            } else {
                timelineBaseMs = 0L
                timelineEndMs = state.durationMs.coerceAtLeast(0L)
                timelinePosMs = state.currentPositionMs.coerceIn(0L, timelineEndMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
            }
            activeTimelineBaseMs = timelineBaseMs

            if (timelineEndMs > 0L) {
                val now = nowMsProvider()
                val jumped = lastTimelinePosMs < 0L || abs(timelinePosMs - lastTimelinePosMs) >= TIMELINE_JUMP_THRESHOLD_MS
                val rangeChanged = timelineEndMs != lastTimelineEndMs
                val due = (now - lastTimelineSentAtMs) >= TIMELINE_UPDATE_INTERVAL_MS
                if (bookChanged || statusChanged || rangeChanged || jumped || due) {
                    backend.updateTimeline(0L, timelineEndMs, timelinePosMs)
                    lastTimelineSentAtMs = now
                    lastTimelinePosMs = timelinePosMs
                    lastTimelineEndMs = timelineEndMs
                }
            }
        }
    }

    private fun handleButton(buttonId: Int) {
        when (buttonId) {
            WindowsSmtcLibrary.BUTTON_PLAY -> onPlay()
            WindowsSmtcLibrary.BUTTON_PAUSE -> onPause()
            WindowsSmtcLibrary.BUTTON_STOP -> onStop()
            WindowsSmtcLibrary.BUTTON_NEXT -> onNext()
            WindowsSmtcLibrary.BUTTON_PREVIOUS -> onPrevious()
            WindowsSmtcLibrary.BUTTON_REWIND -> onRewind()
            WindowsSmtcLibrary.BUTTON_FAST_FORWARD -> onFastForward()
        }
    }

    private fun handleSeek(requestedTimelineMs: Long) {
        val absoluteTargetMs = (activeTimelineBaseMs + requestedTimelineMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        onSeekTo(absoluteTargetMs)
    }

    private fun resetSnapshot() {
        sessionPublished = false
        lastStatus = -1
        lastBookId = ""
        lastTitle = ""
        lastArtist = ""
        lastCoverPath = ""
        lastTimelineSentAtMs = 0L
        lastTimelinePosMs = -1L
        lastTimelineEndMs = -1L
        activeTimelineBaseMs = 0L
    }

    override fun close() {
        if (!active.compareAndSet(true, false)) return
        synchronized(lock) {
            resetSnapshot()
            backend.shutdown()
        }
    }

    private companion object {
        const val DEFAULT_APP_NAME = "Audiobook Streamer"
        const val TIMELINE_UPDATE_INTERVAL_MS = 3_000L
        const val TIMELINE_JUMP_THRESHOLD_MS = 2_000L
    }
}
