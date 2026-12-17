package com.example.audiobookstreamer.desktop.player

import com.example.audiobookstreamer.core.CoreLogger
import com.sun.jna.Pointer
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

interface DesktopAudioEngineListener {
    fun onFileLoaded(durationMs: Long) {}
    fun onPositionChanged(positionMs: Long) {}
    fun onBufferedPositionChanged(bufferedPositionMs: Long) {}
    fun onPlayingChanged(isPlaying: Boolean) {}
    fun onBufferingChanged(isBuffering: Boolean) {}
    fun onEnded() {}
    fun onError(message: String) {}
}

/**
 * Platform audio backend contract for Desktop playback, allowing full JVM unit testing
 * of [DesktopPlaybackController] without requiring native DLLs in unit tests.
 */
interface DesktopAudioEngine : Closeable {
    val isAvailable: Boolean
    val unavailableReason: String?

    fun setListener(listener: DesktopAudioEngineListener?)
    fun load(url: String, startPositionMs: Long, speed: Float, playWhenReady: Boolean)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setSpeed(speed: Float)
    fun setVolume(volumePercent: Int)
    fun setMuted(muted: Boolean)
    fun stop()
}

/**
 * `libmpv`-backed audio-only engine tuned for DRM-free audiobook streaming:
 * - `vid=no` (near-zero CPU/GPU overhead)
 * - `af=scaletempo2` + `audio-pitch-correction=yes` (natural voice clarity from 0.75x to 3.0x)
 * - `cache=yes` + `demuxer-readahead-secs=180` (smooth 3-minute forward buffer)
 */
class MpvAudioEngine(
    private val mpvLoader: () -> Result<LibMpv> = { LibMpv.load() }
) : DesktopAudioEngine {

    private var lib: LibMpv? = null
    private var handle: Pointer? = null
    private var eventThread: Thread? = null
    private val running = AtomicBoolean(false)
    private val released = AtomicBoolean(false)
    private val opLock = Any()

    @Volatile
    private var listener: DesktopAudioEngineListener? = null

    @Volatile
    private var currentPositionMs: Long = 0L

    @Volatile
    private var currentDurationMs: Long = 0L

    @Volatile
    private var currentPaused: Boolean = true

    @Volatile
    private var currentPausedForCache: Boolean = false

    @Volatile
    private var loadGeneration: Long = 0L

    private var initError: String? = null

    override val isAvailable: Boolean
        get() = handle != null && !released.get()

    override val unavailableReason: String?
        get() = initError

    init {
        initialize()
    }

    private fun initialize() {
        val loaded = mpvLoader().getOrElse { err ->
            initError = err.message ?: "Unable to load libmpv-2.dll"
            CoreLogger.w(TAG, initError ?: "libmpv unavailable")
            return
        }
        val ctx = loaded.mpv_create()
        if (ctx == null) {
            initError = "mpv_create() returned null"
            return
        }

        // Configure audio-only, fast-start, high-clarity speech playback before mpv_initialize().
        loaded.mpv_set_option_string(ctx, "vid", "no")
        loaded.mpv_set_option_string(ctx, "audio-display", "no")
        loaded.mpv_set_option_string(ctx, "vo", "null")
        loaded.mpv_set_option_string(ctx, "terminal", "no")
        loaded.mpv_set_option_string(ctx, "msg-level", "all=warn")
        loaded.mpv_set_option_string(ctx, "audio-pitch-correction", "yes")
        loaded.mpv_set_option_string(ctx, "af", "scaletempo2")
        loaded.mpv_set_option_string(ctx, "cache", "yes")
        loaded.mpv_set_option_string(ctx, "cache-pause-wait", "0.5")
        loaded.mpv_set_option_string(ctx, "demuxer-max-bytes", "16MiB")
        loaded.mpv_set_option_string(ctx, "demuxer-max-back-bytes", "4MiB")
        loaded.mpv_set_option_string(ctx, "demuxer-readahead-secs", "180")
        loaded.mpv_set_option_string(ctx, "demuxer-lavf-probesize", "32768")
        loaded.mpv_set_option_string(ctx, "demuxer-lavf-analyzeduration", "0.5")
        loaded.mpv_set_option_string(ctx, "force-seekable", "yes")
        loaded.mpv_set_option_string(ctx, "keep-open", "no")
        loaded.mpv_set_option_string(ctx, "network-timeout", "30")
        loaded.mpv_set_option_string(ctx, "ytdl", "no")

        val rc = loaded.mpv_initialize(ctx)
        if (rc < 0) {
            loaded.mpv_terminate_destroy(ctx)
            initError = "mpv_initialize() failed with code $rc"
            return
        }

        loaded.mpv_observe_property(ctx, PROP_TIME_POS, "time-pos", LibMpv.MPV_FORMAT_DOUBLE)
        loaded.mpv_observe_property(ctx, PROP_DURATION, "duration", LibMpv.MPV_FORMAT_DOUBLE)
        loaded.mpv_observe_property(ctx, PROP_CACHE_TIME, "demuxer-cache-time", LibMpv.MPV_FORMAT_DOUBLE)
        loaded.mpv_observe_property(ctx, PROP_PAUSE, "pause", LibMpv.MPV_FORMAT_FLAG)
        loaded.mpv_observe_property(ctx, PROP_PAUSED_FOR_CACHE, "paused-for-cache", LibMpv.MPV_FORMAT_FLAG)

        lib = loaded
        handle = ctx
        running.set(true)
        eventThread = Thread(::runEventLoop, "mpv-event-loop").apply {
            isDaemon = true
            start()
        }
    }

    override fun setListener(listener: DesktopAudioEngineListener?) {
        this.listener = listener
    }

    override fun load(url: String, startPositionMs: Long, speed: Float, playWhenReady: Boolean) {
        synchronized(opLock) {
            val mpv = lib ?: return
            val ctx = handle ?: return
            loadGeneration++
            currentPositionMs = startPositionMs.coerceAtLeast(0L)
            currentDurationMs = 0L

            mpv.mpv_set_property_string(ctx, "speed", formatDouble(speed.toDouble()))
            mpv.mpv_set_property_string(ctx, "pause", if (playWhenReady) "no" else "yes")
            val startSec = formatDouble(startPositionMs.coerceAtLeast(0L) / 1000.0)
            // Use async loadfile for Lazy ADTS (startPositionMs == 0) so rapid seeks never block the UI thread.
            val rc = if (startPositionMs > 0L) {
                val options = "start=$startSec"
                val syncRc = mpv.mpv_command(ctx, arrayOf("loadfile", url, "replace", "-1", options, null))
                if (syncRc < 0) {
                    mpv.mpv_command(ctx, arrayOf("loadfile", url, "replace", options, null))
                } else {
                    syncRc
                }
            } else {
                mpv.mpv_command_async(ctx, 0L, arrayOf("loadfile", url, "replace", null))
            }
            if (rc < 0) {
                listener?.onError("Failed to start playback in libmpv (code $rc)")
            }
        }
    }

    override fun play() {
        synchronized(opLock) {
            val mpv = lib ?: return
            val ctx = handle ?: return
            mpv.mpv_set_property_string(ctx, "pause", "no")
        }
    }

    override fun pause() {
        synchronized(opLock) {
            val mpv = lib ?: return
            val ctx = handle ?: return
            mpv.mpv_set_property_string(ctx, "pause", "yes")
        }
    }

    override fun seekTo(positionMs: Long) {
        synchronized(opLock) {
            val mpv = lib ?: return
            val ctx = handle ?: return
            val targetSec = formatDouble(positionMs.coerceAtLeast(0L) / 1000.0)
            mpv.mpv_command_async(ctx, 0L, arrayOf("seek", targetSec, "absolute", null))
        }
    }

    override fun setSpeed(speed: Float) {
        synchronized(opLock) {
            val mpv = lib ?: return
            val ctx = handle ?: return
            mpv.mpv_set_property_string(ctx, "speed", formatDouble(speed.toDouble()))
        }
    }

    override fun setVolume(volumePercent: Int) {
        synchronized(opLock) {
            val mpv = lib ?: return
            val ctx = handle ?: return
            mpv.mpv_set_property_string(ctx, "volume", volumePercent.coerceIn(0, 100).toString())
        }
    }

    override fun setMuted(muted: Boolean) {
        synchronized(opLock) {
            val mpv = lib ?: return
            val ctx = handle ?: return
            mpv.mpv_set_property_string(ctx, "mute", if (muted) "yes" else "no")
        }
    }

    override fun stop() {
        synchronized(opLock) {
            val mpv = lib ?: return
            val ctx = handle ?: return
            loadGeneration++
            mpv.mpv_command(ctx, arrayOf("stop", null))
        }
    }

    private fun runEventLoop() {
        val mpv = lib ?: return
        val ctx = handle ?: return
        while (running.get() && !released.get()) {
            val event = mpv.mpv_wait_event(ctx, 0.25) ?: continue
            when (event.event_id) {
                LibMpv.MPV_EVENT_SHUTDOWN -> break
                LibMpv.MPV_EVENT_FILE_LOADED -> {
                    val durMs = readDoubleProperty(mpv, ctx, "duration")?.let { (it * 1000.0).toLong() } ?: 0L
                    if (durMs > 0L) currentDurationMs = durMs
                    listener?.onFileLoaded(currentDurationMs)
                }
                LibMpv.MPV_EVENT_PROPERTY_CHANGE -> handlePropertyChange(event)
                LibMpv.MPV_EVENT_END_FILE -> {
                    val dataPtr = event.data
                    if (dataPtr != null) {
                        val endInfo = LibMpv.MpvEventEndFile(dataPtr)
                        when (endInfo.reason) {
                            LibMpv.MPV_END_FILE_REASON_EOF -> listener?.onEnded()
                            LibMpv.MPV_END_FILE_REASON_ERROR -> {
                                listener?.onError("Stream interrupted (libmpv error ${endInfo.error})")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun handlePropertyChange(event: LibMpv.MpvEvent) {
        val dataPtr = event.data ?: return
        val prop = LibMpv.MpvEventProperty(dataPtr)
        val valuePtr = prop.data ?: return

        when (event.reply_userdata) {
            PROP_TIME_POS -> if (prop.format == LibMpv.MPV_FORMAT_DOUBLE) {
                val sec = valuePtr.getDouble(0)
                if (!sec.isNaN() && sec >= 0.0) {
                    val ms = (sec * 1000.0).toLong()
                    currentPositionMs = ms
                    listener?.onPositionChanged(ms)
                }
            }
            PROP_DURATION -> if (prop.format == LibMpv.MPV_FORMAT_DOUBLE) {
                val sec = valuePtr.getDouble(0)
                if (!sec.isNaN() && sec > 0.0) {
                    val ms = (sec * 1000.0).toLong()
                    currentDurationMs = ms
                    listener?.onFileLoaded(ms)
                }
            }
            PROP_CACHE_TIME -> if (prop.format == LibMpv.MPV_FORMAT_DOUBLE) {
                val sec = valuePtr.getDouble(0)
                if (!sec.isNaN() && sec >= 0.0) {
                    val bufMs = (sec * 1000.0).toLong()
                    listener?.onBufferedPositionChanged(bufMs)
                }
            }
            PROP_PAUSE -> if (prop.format == LibMpv.MPV_FORMAT_FLAG) {
                val paused = valuePtr.getInt(0) != 0
                currentPaused = paused
                listener?.onPlayingChanged(!paused && !currentPausedForCache)
            }
            PROP_PAUSED_FOR_CACHE -> if (prop.format == LibMpv.MPV_FORMAT_FLAG) {
                val buffering = valuePtr.getInt(0) != 0
                currentPausedForCache = buffering
                listener?.onBufferingChanged(buffering)
                listener?.onPlayingChanged(!currentPaused && !buffering)
            }
        }
    }

    private fun readDoubleProperty(mpv: LibMpv, ctx: Pointer, name: String): Double? {
        val ptr = mpv.mpv_get_property_string(ctx, name) ?: return null
        return try {
            ptr.getString(0).toDoubleOrNull()
        } finally {
            mpv.mpv_free(ptr)
        }
    }

    private fun formatDouble(value: Double): String = String.format(Locale.US, "%.3f", value)

    override fun close() {
        if (!released.compareAndSet(false, true)) return
        running.set(false)
        val mpv = lib
        val ctx = handle
        handle = null
        if (mpv != null && ctx != null) {
            runCatching { mpv.mpv_command_async(ctx, 0L, arrayOf("stop", null)) }
            runCatching { mpv.mpv_wakeup(ctx) }
            runCatching { eventThread?.join(500L) }
            // Bound native destroy so a stalled network demuxer can never hang app shutdown.
            val destroyer = Thread({
                synchronized(opLock) {
                    runCatching { mpv.mpv_terminate_destroy(ctx) }
                }
            }, "mpv-destroy").apply {
                isDaemon = true
                start()
            }
            runCatching { destroyer.join(1_500L) }
        }
    }

    private companion object {
        const val TAG = "MpvAudioEngine"
        const val PROP_TIME_POS = 1L
        const val PROP_DURATION = 2L
        const val PROP_CACHE_TIME = 3L
        const val PROP_PAUSE = 4L
        const val PROP_PAUSED_FOR_CACHE = 5L
    }
}
