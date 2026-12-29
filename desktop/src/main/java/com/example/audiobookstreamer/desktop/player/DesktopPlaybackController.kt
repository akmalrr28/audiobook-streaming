package com.example.audiobookstreamer.desktop.player

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.model.SupportedAudioFormats
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.progress.ResumePositionCalculator
import com.example.audiobookstreamer.data.storage.BookChapterStore
import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.data.storage.BookProgressStore
import com.example.audiobookstreamer.desktop.streaming.AdtsFrameWriter
import com.example.audiobookstreamer.desktop.streaming.DesktopBookCoverRepository
import com.example.audiobookstreamer.desktop.streaming.DesktopDiskRangeCache
import com.example.audiobookstreamer.desktop.streaming.FileByteRangeReader
import com.example.audiobookstreamer.desktop.streaming.LocalWebDavRangeProxy
import com.example.audiobookstreamer.desktop.streaming.OkHttpCachedByteRangeReader
import com.example.audiobookstreamer.player.ChapterLoadState
import com.example.audiobookstreamer.player.ChapterNavigator
import com.example.audiobookstreamer.player.PlaybackPositionHelper
import com.example.audiobookstreamer.player.PlaybackSpeedConfig
import com.example.audiobookstreamer.player.PlaybackStateStore
import com.example.audiobookstreamer.player.PlaybackStatus
import com.example.audiobookstreamer.player.PlayerUiState
import com.example.audiobookstreamer.player.RangeDiagnostics
import com.example.audiobookstreamer.player.RetryBackoffPolicy
import com.example.audiobookstreamer.player.TransferStats
import com.example.audiobookstreamer.player.lazymp4.LazyMp4ChapterLoader
import com.example.audiobookstreamer.player.lazymp4.LazyMp4CoverLoader
import com.example.audiobookstreamer.player.lazymp4.LazyMp4Header
import com.example.audiobookstreamer.player.lazymp4.LazyMp4HeaderCache
import com.example.audiobookstreamer.player.lazymp4.LazyMp4HeaderParser
import com.example.audiobookstreamer.player.lazymp4.PagedByteRangeReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Coordinates Windows Desktop playback lifecycle over [DesktopAudioEngine] (`libmpv`),
 * [LocalWebDavRangeProxy], [DesktopDiskRangeCache], SQLite progress/chapter stores,
 * and `:core`'s Lazy MP4 engine.
 *
 * For `.m4b`/`.m4a`/`.mp4` AAC audiobooks, uses the cloud-only **Lazy MP4 ADTS stream**
 * (`/lazy-aac/...`) so large non-faststart books (e.g. 1+ GB with a 12+ MB trailing `moov`/`stsz`)
 * start playing in seconds without downloading the full `moov` box.
 */
class DesktopPlaybackController(
    private val engine: DesktopAudioEngine,
    private val proxy: LocalWebDavRangeProxy,
    private val diskCache: DesktopDiskRangeCache,
    private val headerCache: LazyMp4HeaderCache,
    private val progressStore: BookProgressStore,
    private val chapterStore: BookChapterStore,
    private val coverRepository: DesktopBookCoverRepository,
    private val settingsProvider: () -> WebDavSettings,
    val stateStore: PlaybackStateStore = PlaybackStateStore(),
    private val localFileProvider: (bookId: String) -> File? = { null },
    private val onSyncPullBeforeLoad: suspend () -> Unit = {},
    private val onSyncPushAfterSave: suspend () -> Unit = {}
) : Closeable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val persistMutex = Mutex()
    private val streamGen = AtomicLong(0L)

    private val _volumePercent = MutableStateFlow(100)
    val volumePercent: StateFlow<Int> = _volumePercent.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    @Volatile private var activeBook: WebDavItem? = null
    @Volatile private var activeLazyHeader: LazyMp4Header? = null
    @Volatile private var lazyStreamBaseMs: Long = 0L
    @Volatile private var activeSpeed: Float = PlaybackSpeedConfig.DEFAULT_SPEED
    @Volatile private var lastKnownPositionMs: Long = 0L
    @Volatile private var lastKnownDurationMs: Long = 0L
    @Volatile private var hasReachedReady: Boolean = false
    @Volatile private var reconnectAttempt: Int = 0
    @Volatile private var openStartedNanos: Long = 0L
    @Volatile private var pendingDeferredChapters: Boolean = false
    @Volatile private var pendingDeferredCover: Boolean = false
    @Volatile private var suppressNextEndFile: Boolean = false
    @Volatile private var pendingSeekTargetMs: Long = -1L
    @Volatile private var pendingSeekDeadlineNanos: Long = 0L

    private var loadJob: Job? = null
    private var chapterJob: Job? = null
    private var autoSaveJob: Job? = null
    private var reconnectJob: Job? = null

    val uiState: StateFlow<PlayerUiState> = stateStore.uiState

    init {
        engine.setListener(object : DesktopAudioEngineListener {
            override fun onFileLoaded(durationMs: Long) {
                val isLazy = activeLazyHeader != null
                val resolvedDuration = if (isLazy) {
                    (activeLazyHeader!!.durationUs / 1_000L).coerceAtLeast(lastKnownDurationMs)
                } else {
                    if (durationMs > 0L) durationMs else lastKnownDurationMs
                }
                if (resolvedDuration > 0L) lastKnownDurationMs = resolvedDuration

                val wasFirstReady = !hasReachedReady
                hasReachedReady = true
                suppressNextEndFile = false
                reconnectAttempt = 0

                if (wasFirstReady && openStartedNanos > 0L) {
                    val coldStartMs = (System.nanoTime() - openStartedNanos) / 1_000_000L
                    CoreLogger.i(
                        TAG,
                        "Playback READY in ${coldStartMs}ms (mode=${if (isLazy) "LAZY_ADTS" else "RANGE_PROXY"}, durationMs=$resolvedDuration)"
                    )
                }

                stateStore.update { current ->
                    val effectiveDuration = if (resolvedDuration > 0L) resolvedDuration else current.durationMs
                    current.copy(
                        status = PlaybackStatus.READY,
                        durationMs = effectiveDuration,
                        isReconnecting = false,
                        reconnectAttempt = 0,
                        errorMessage = null,
                        activeChapterIndex = ChapterNavigator.findActiveChapterIndex(
                            current.chapters,
                            current.currentPositionMs
                        )
                    )
                }

                // Defer missing chapter/cover extraction until AFTER audio has started playing
                // so Koofr never sees concurrent Range requests during cold start.
                val book = activeBook
                val header = activeLazyHeader
                if (wasFirstReady && book != null && header != null && (pendingDeferredChapters || pendingDeferredCover)) {
                    val fetchChapters = pendingDeferredChapters
                    val fetchCover = pendingDeferredCover
                    pendingDeferredChapters = false
                    pendingDeferredCover = false
                    launchDeferredMetadataProbe(book, header, fetchChapters, fetchCover)
                }
            }

            override fun onPositionChanged(positionMs: Long) {
                val absoluteMs = if (activeLazyHeader != null) {
                    (lazyStreamBaseMs + positionMs).coerceIn(0L, lastKnownDurationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
                } else {
                    positionMs
                }
                val expectedSeekTarget = pendingSeekTargetMs
                if (expectedSeekTarget >= 0L) {
                    if (abs(absoluteMs - expectedSeekTarget) <= SEEK_SETTLE_TOLERANCE_MS) {
                        pendingSeekTargetMs = -1L
                    } else if (System.nanoTime() < pendingSeekDeadlineNanos) {
                        // Drop queued pre-seek time-pos events so async pause-rewind/seeks never snap back.
                        return
                    } else {
                        pendingSeekTargetMs = -1L
                    }
                }
                lastKnownPositionMs = absoluteMs
                stateStore.update { current ->
                    current.copy(
                        currentPositionMs = absoluteMs,
                        activeChapterIndex = ChapterNavigator.findActiveChapterIndex(current.chapters, absoluteMs)
                    )
                }
            }

            override fun onBufferedPositionChanged(bufferedPositionMs: Long) {
                val absoluteBufMs = if (activeLazyHeader != null) {
                    (lazyStreamBaseMs + bufferedPositionMs).coerceIn(
                        lastKnownPositionMs,
                        lastKnownDurationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                    )
                } else {
                    bufferedPositionMs
                }
                stateStore.update { current ->
                    current.copy(bufferedPositionMs = absoluteBufMs.coerceAtLeast(current.currentPositionMs))
                }
            }

            override fun onPlayingChanged(isPlaying: Boolean) {
                stateStore.update { current ->
                    val nextStatus = when {
                        isPlaying -> PlaybackStatus.READY
                        current.status == PlaybackStatus.LOADING || current.status == PlaybackStatus.BUFFERING -> current.status
                        else -> current.status
                    }
                    current.copy(isPlaying = isPlaying, status = nextStatus)
                }
                if (isPlaying) {
                    startAutoSaveTicker()
                } else {
                    autoSaveJob?.cancel()
                }
            }

            override fun onBufferingChanged(isBuffering: Boolean) {
                stateStore.update { current ->
                    if (current.activeBookId.isEmpty()) current
                    else current.copy(
                        status = if (isBuffering) PlaybackStatus.BUFFERING else PlaybackStatus.READY
                    )
                }
            }

            override fun onEnded() {
                if (suppressNextEndFile) {
                    suppressNextEndFile = false
                    return
                }
                autoSaveJob?.cancel()
                stateStore.update { it.copy(status = PlaybackStatus.ENDED, isPlaying = false) }
                scope.launch {
                    persistCurrentProgress(applyPauseRewind = false, pushSync = true)
                }
            }

            override fun onError(message: String) {
                if (suppressNextEndFile) {
                    suppressNextEndFile = false
                    return
                }
                CoreLogger.w(TAG, "Audio engine error: $message")
                scheduleReconnect(message)
            }
        })
    }

    fun onRangeDiagnostics(diagnostics: RangeDiagnostics) {
        stateStore.update { it.copy(rangeDiagnostics = diagnostics) }
    }

    fun onTransferStats(stats: TransferStats) {
        stateStore.update { it.copy(transferStats = stats) }
    }

    fun openBook(book: WebDavItem, playWhenReady: Boolean = true) {
        loadJob?.cancel()
        chapterJob?.cancel()
        reconnectJob?.cancel()
        autoSaveJob?.cancel()
        proxy.cancelActiveLazyStream()

        loadJob = scope.launch {
            openStartedNanos = System.nanoTime()
            CoreLogger.i(TAG, "openBook('${book.name}')")

            // Save previous book locally immediately and push WebDAV sync in the background
            // so switching books never blocks on a 1–2s WebDAV PUT round-trip.
            if (activeBook != null && activeBook?.bookId != book.bookId) {
                persistCurrentProgress(applyPauseRewind = stateStore.current.isPlaying, pushSync = false)
                scope.launch {
                    delay(400L)
                    runCatching { onSyncPushAfterSave() }
                }
            }

            if (!engine.isAvailable) {
                stateStore.update {
                    it.copy(
                        activeBookId = book.bookId,
                        activeBookTitle = book.name,
                        status = PlaybackStatus.ERROR,
                        isPlaying = false,
                        errorMessage = engine.unavailableReason ?: "libmpv audio engine is unavailable."
                    )
                }
                return@launch
            }

            // Bounded-timeout pull of latest cross-device progress so slow networks never stall open.
            withTimeoutOrNull(2_500L) {
                runCatching { onSyncPullBeforeLoad() }
            }

            val saved = progressStore.getProgress(book.bookId)
            // Saved progress is already rewound once on pause/stop/book-switch (matching Android);
            // restore the exact saved position here to prevent double-rewinding.
            val resumePositionMs = ResumePositionCalculator.computeResumePositionMs(
                savedPositionMs = saved?.positionMs ?: 0L,
                durationMs = saved?.durationMs?.takeIf { it > 0L },
                rewindMs = 0L
            )
            val speed = PlaybackSpeedConfig.clampAndSnap(saved?.playbackSpeed ?: PlaybackSpeedConfig.DEFAULT_SPEED)
            val cachedChapters = chapterStore.getChapters(book.bookId)
            val coverPath = coverRepository.getExistingCoverPath(book.bookId)

            activeBook = book
            activeLazyHeader = null
            lazyStreamBaseMs = 0L
            activeSpeed = speed
            lastKnownPositionMs = resumePositionMs
            lastKnownDurationMs = saved?.durationMs ?: 0L
            hasReachedReady = false
            reconnectAttempt = 0
            pendingDeferredChapters = false
            pendingDeferredCover = false
            pendingSeekTargetMs = -1L
            diskCache.resetTransferStats()

            stateStore.set(
                PlayerUiState(
                    status = PlaybackStatus.LOADING,
                    isPlaying = false,
                    currentPositionMs = resumePositionMs,
                    bufferedPositionMs = resumePositionMs,
                    durationMs = saved?.durationMs ?: 0L,
                    activeBookId = book.bookId,
                    activeBookTitle = book.name,
                    activeCoverPath = coverPath,
                    playbackSpeed = speed,
                    chapterLoadState = if (cachedChapters.isNotEmpty()) ChapterLoadState.LOADED else ChapterLoadState.LOADING,
                    chapters = cachedChapters,
                    activeChapterIndex = ChapterNavigator.findActiveChapterIndex(cachedChapters, resumePositionMs)
                )
            )

            // Check for an offline local downloaded copy FIRST so downloaded audiobooks play
            // directly from disk with zero network usage and instant seeking.
            val localFile = localFileProvider(book.bookId)?.takeIf { it.isFile && it.length() > 0L }
            if (localFile != null) {
                CoreLogger.i(TAG, "openBook('${book.name}') using LOCAL_DOWNLOAD: ${localFile.absolutePath}")
                engine.setVolume(_volumePercent.value)
                engine.setMuted(_isMuted.value)
                engine.load(
                    url = localFile.absolutePath,
                    startPositionMs = resumePositionMs,
                    speed = speed,
                    playWhenReady = playWhenReady
                )
                if ((cachedChapters.isEmpty() || coverPath == null) && SupportedAudioFormats.isMp4Container(book.name)) {
                    launchLocalFileMetadataProbe(
                        book = book,
                        localFile = localFile,
                        fetchChapters = cachedChapters.isEmpty(),
                        fetchCover = coverPath == null
                    )
                } else if (cachedChapters.isEmpty()) {
                    stateStore.update { it.copy(chapterLoadState = ChapterLoadState.UNAVAILABLE) }
                }
                return@launch
            }

            // Try cloud-only Lazy MP4 ADTS streaming first for .m4b/.m4a/.mp4 (bypasses multi-MB moov/stsz!).
            var lazyHeader: LazyMp4Header? = null
            if (SupportedAudioFormats.isMp4Container(book.name)) {
                val tProbe = System.nanoTime()
                val cached = headerCache.get(book.bookId)
                lazyHeader = if (cached != null) {
                    CoreLogger.i(TAG, "LazyMp4 header cache HIT in ${(System.nanoTime() - tProbe) / 1_000_000L}ms")
                    cached
                } else {
                    runCatching {
                        val reader = PagedByteRangeReader(
                            delegate = OkHttpCachedByteRangeReader(diskCache, book.url, book.accountId),
                            pageSizeBytes = 128 * 1024,
                            maxCachedPages = 8
                        )
                        LazyMp4HeaderParser.parse(reader).also { parsed ->
                            headerCache.put(book.bookId, parsed)
                            CoreLogger.i(TAG, "LazyMp4 header PROBED in ${(System.nanoTime() - tProbe) / 1_000_000L}ms")
                        }
                    }.onFailure { err ->
                        CoreLogger.w(TAG, "LazyMp4 header probe fell back to standard Range proxy: ${err.message}")
                    }.getOrNull()
                }
            }

            val canUseLazyAdts = lazyHeader != null && AdtsFrameWriter.fromAudioTrack(lazyHeader.audioTrack) != null
            engine.setVolume(_volumePercent.value)
            engine.setMuted(_isMuted.value)

            if (canUseLazyAdts) {
                val resolvedLazyHeader = lazyHeader
                activeLazyHeader = resolvedLazyHeader
                lazyStreamBaseMs = resumePositionMs
                val durMs = (resolvedLazyHeader.durationUs / 1_000L).coerceAtLeast(lastKnownDurationMs)
                if (durMs > 0L) {
                    lastKnownDurationMs = durMs
                    stateStore.update { it.copy(durationMs = durMs) }
                }
                pendingDeferredChapters = cachedChapters.isEmpty()
                pendingDeferredCover = coverPath == null

                val gen = streamGen.incrementAndGet()
                val lazyUrl = proxy.lazyAacUrlFor(
                    remoteUrl = book.url,
                    header = resolvedLazyHeader,
                    startMs = resumePositionMs,
                    generation = gen,
                    accountId = book.accountId
                )
                engine.load(
                    url = lazyUrl,
                    startPositionMs = 0L, // stream already starts at resumePositionMs
                    speed = speed,
                    playWhenReady = playWhenReady
                )
            } else {
                // Fallback for .mp3 or non-AAC MP4 containers (uses upgraded 3 MB streaming Range proxy).
                if (cachedChapters.isEmpty()) {
                    stateStore.update { it.copy(chapterLoadState = ChapterLoadState.UNAVAILABLE) }
                }
                val ext = "." + book.name.substringAfterLast('.', "m4b")
                val proxyUrl = proxy.proxyUrlFor(book.url, ext, book.accountId)
                engine.load(
                    url = proxyUrl,
                    startPositionMs = resumePositionMs,
                    speed = speed,
                    playWhenReady = playWhenReady
                )
            }
        }
    }

    private fun launchLocalFileMetadataProbe(
        book: WebDavItem,
        localFile: File,
        fetchChapters: Boolean,
        fetchCover: Boolean
    ) {
        chapterJob?.cancel()
        chapterJob = scope.launch {
            runCatching {
                FileByteRangeReader(localFile).use { rawReader ->
                    val reader = PagedByteRangeReader(rawReader)
                    val header = headerCache.get(book.bookId) ?: LazyMp4HeaderParser.parse(reader).also { parsed ->
                        headerCache.put(book.bookId, parsed)
                    }
                    if (fetchChapters) {
                        val chapters = LazyMp4ChapterLoader.loadChapters(header, reader)
                        if (chapters.isNotEmpty()) {
                            chapterStore.saveChapters(book.bookId, chapters)
                            if (activeBook?.bookId == book.bookId) {
                                stateStore.update { cur ->
                                    cur.copy(
                                        chapters = chapters,
                                        chapterLoadState = ChapterLoadState.LOADED,
                                        activeChapterIndex = ChapterNavigator.findActiveChapterIndex(
                                            chapters,
                                            cur.currentPositionMs
                                        )
                                    )
                                }
                            }
                        } else if (activeBook?.bookId == book.bookId) {
                            stateStore.update { it.copy(chapterLoadState = ChapterLoadState.UNAVAILABLE) }
                        }
                    }
                    if (fetchCover) {
                        val coverBytes = LazyMp4CoverLoader.loadCoverBytes(header, reader)
                        if (coverBytes != null && coverBytes.isNotEmpty()) {
                            val savedPath = coverRepository.saveCoverBytes(book.bookId, coverBytes)
                            if (savedPath != null && activeBook?.bookId == book.bookId) {
                                stateStore.update { it.copy(activeCoverPath = savedPath) }
                            }
                        }
                    }
                }
            }.onFailure { err ->
                CoreLogger.w(TAG, "Local file metadata probe skipped for '${book.name}': ${err.message}")
                if (fetchChapters && activeBook?.bookId == book.bookId) {
                    stateStore.update { it.copy(chapterLoadState = ChapterLoadState.UNAVAILABLE) }
                }
            }
        }
    }

    fun togglePlayPause() {
        val current = stateStore.current
        if (current.activeBookId.isEmpty()) return
        if (current.isPlaying) {
            pause()
        } else {
            play()
        }
    }

    fun play() {
        if (!engine.isAvailable || activeBook == null) return
        val current = stateStore.current
        if (current.status == PlaybackStatus.ERROR) {
            activeBook?.let { openBook(it, playWhenReady = true) }
            return
        }
        engine.play()
    }

    fun pause() {
        if (!engine.isAvailable || activeBook == null) return
        val wasPlaying = stateStore.current.isPlaying
        engine.pause()
        val settings = settingsProvider()
        if (wasPlaying && settings.pauseRewindSeconds > 0 && hasReachedReady) {
            val target = PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = lastKnownPositionMs,
                deltaMs = -(settings.pauseRewindSeconds * 1000L),
                durationMs = lastKnownDurationMs,
                chapters = stateStore.current.chapters
            )
            if (target != lastKnownPositionMs) {
                val previousPosMs = lastKnownPositionMs
                lastKnownPositionMs = target
                markPendingSeek(target)
                val header = activeLazyHeader
                val book = activeBook
                if (header != null && book != null) {
                    val inBuffer = canSeekInLazyBuffer(target, referencePositionMs = previousPosMs)
                    CoreLogger.d(
                        TAG,
                        "pause rewind: ${previousPosMs}ms -> ${target}ms (configured=${settings.pauseRewindSeconds}s, inBuffer=$inBuffer)"
                    )
                    if (inBuffer) {
                        // Target is verified inside libmpv's seekable RAM cache -> 0 ms exact seek!
                        engine.seekTo((target - lazyStreamBaseMs).coerceAtLeast(0L))
                    } else {
                        // Outside actual seekable RAM cache -> reload Lazy ADTS paused at the exact rewound timestamp.
                        reloadLazyStreamAt(book, header, target, playWhenReady = false)
                    }
                } else {
                    engine.seekTo(target)
                }
                stateStore.update {
                    it.copy(
                        currentPositionMs = target,
                        activeChapterIndex = ChapterNavigator.findActiveChapterIndex(it.chapters, target)
                    )
                }
            }
        }
        scope.launch {
            persistCurrentProgress(applyPauseRewind = false, pushSync = true)
        }
    }

    fun seekTo(positionMs: Long) {
        if (!engine.isAvailable || activeBook == null) return
        val clamped = positionMs.coerceIn(0L, lastKnownDurationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
        val previousPosMs = lastKnownPositionMs
        lastKnownPositionMs = clamped
        markPendingSeek(clamped)
        val header = activeLazyHeader
        val book = activeBook
        if (header != null && book != null) {
            if (canSeekInLazyBuffer(clamped, referencePositionMs = previousPosMs)) {
                // Fast path: seek directly inside libmpv's RAM demuxer cache (0 ms, 0 HTTP requests!).
                engine.seekTo((clamped - lazyStreamBaseMs).coerceAtLeast(0L))
                stateStore.update { current ->
                    current.copy(
                        currentPositionMs = clamped,
                        activeChapterIndex = ChapterNavigator.findActiveChapterIndex(current.chapters, clamped)
                    )
                }
            } else {
                val wasPlaying = stateStore.current.isPlaying
                reloadLazyStreamAt(book, header, clamped, playWhenReady = wasPlaying)
                stateStore.update { current ->
                    current.copy(
                        currentPositionMs = clamped,
                        bufferedPositionMs = clamped,
                        status = PlaybackStatus.BUFFERING,
                        activeChapterIndex = ChapterNavigator.findActiveChapterIndex(current.chapters, clamped)
                    )
                }
            }
        } else {
            engine.seekTo(clamped)
            stateStore.update { current ->
                current.copy(
                    currentPositionMs = clamped,
                    bufferedPositionMs = clamped,
                    activeChapterIndex = ChapterNavigator.findActiveChapterIndex(current.chapters, clamped)
                )
            }
        }
        scope.launch { persistCurrentProgress(applyPauseRewind = false, pushSync = false) }
    }

    private fun markPendingSeek(targetMs: Long) {
        pendingSeekTargetMs = targetMs
        pendingSeekDeadlineNanos = System.nanoTime() + SEEK_SETTLE_GRACE_NANOS
    }

    private fun canSeekInLazyBuffer(
        targetMs: Long,
        referencePositionMs: Long = lastKnownPositionMs
    ): Boolean {
        if (!hasReachedReady) return false
        val actualRange = engine.seekableCacheRangeMs()
        if (actualRange != null) {
            val actualMinMs = lazyStreamBaseMs + actualRange.first + BACKWARD_CACHE_SAFETY_MARGIN_MS
            val actualMaxMs = lazyStreamBaseMs + (actualRange.second - FORWARD_CACHE_SAFETY_MARGIN_MS).coerceAtLeast(0L)
            return targetMs in actualMinMs..actualMaxMs
        }
        val minCachedMs = maxOf(lazyStreamBaseMs, referencePositionMs - MAX_BACKWARD_CACHE_SEEK_MS)
        val maxCachedMs = maxOf(referencePositionMs, stateStore.current.bufferedPositionMs - FORWARD_CACHE_SAFETY_MARGIN_MS)
        return targetMs in minCachedMs..maxCachedMs
    }

    private fun reloadLazyStreamAt(
        book: WebDavItem,
        header: LazyMp4Header,
        targetMs: Long,
        playWhenReady: Boolean
    ) {
        suppressNextEndFile = true
        proxy.cancelActiveLazyStream()
        lazyStreamBaseMs = targetMs
        val gen = streamGen.incrementAndGet()
        val lazyUrl = proxy.lazyAacUrlFor(
            remoteUrl = book.url,
            header = header,
            startMs = targetMs,
            generation = gen,
            accountId = book.accountId
        )
        engine.load(
            url = lazyUrl,
            startPositionMs = 0L,
            speed = activeSpeed,
            playWhenReady = playWhenReady
        )
    }

    fun skipBackward() {
        val sec = settingsProvider().skipBackSeconds
        val state = stateStore.current
        val target = PlaybackPositionHelper.computeSkipTargetMs(
            currentPositionMs = state.currentPositionMs,
            deltaMs = -(sec * 1000L),
            durationMs = state.durationMs,
            chapters = state.chapters
        )
        seekTo(target)
    }

    fun skipForward() {
        val sec = settingsProvider().skipForwardSeconds
        val state = stateStore.current
        val target = PlaybackPositionHelper.computeSkipTargetMs(
            currentPositionMs = state.currentPositionMs,
            deltaMs = sec * 1000L,
            durationMs = state.durationMs,
            chapters = state.chapters
        )
        seekTo(target)
    }

    fun previousChapter() {
        val state = stateStore.current
        val target = ChapterNavigator.previousChapterStartMs(state.chapters, state.currentPositionMs) ?: return
        seekTo(target)
    }

    fun nextChapter() {
        val state = stateStore.current
        val target = ChapterNavigator.nextChapterStartMs(state.chapters, state.currentPositionMs) ?: return
        seekTo(target)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = PlaybackSpeedConfig.clampAndSnap(speed)
        activeSpeed = clamped
        engine.setSpeed(clamped)
        stateStore.update { it.copy(playbackSpeed = clamped) }
        val bookId = activeBook?.bookId ?: return
        scope.launch {
            progressStore.updatePlaybackSpeed(bookId, clamped)
            runCatching { onSyncPushAfterSave() }
        }
    }

    fun setVolume(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        _volumePercent.value = clamped
        if (clamped > 0 && _isMuted.value) {
            _isMuted.value = false
            engine.setMuted(false)
        }
        engine.setVolume(clamped)
    }

    fun adjustVolume(delta: Int) = setVolume(_volumePercent.value + delta)

    fun toggleMute() {
        val next = !_isMuted.value
        _isMuted.value = next
        engine.setMuted(next)
    }

    fun stopAndClear() {
        loadJob?.cancel()
        chapterJob?.cancel()
        reconnectJob?.cancel()
        autoSaveJob?.cancel()
        proxy.cancelActiveLazyStream()
        val wasPlaying = stateStore.current.isPlaying
        engine.stop()
        scope.launch {
            persistCurrentProgress(applyPauseRewind = wasPlaying, pushSync = true)
            activeBook = null
            activeLazyHeader = null
            hasReachedReady = false
            stateStore.set(PlayerUiState())
        }
    }

    suspend fun persistOnShutdown() = withContext(Dispatchers.IO) {
        autoSaveJob?.cancel()
        proxy.cancelActiveLazyStream()
        val wasPlaying = stateStore.current.isPlaying
        // Always persist to local SQLite immediately (<5 ms), then bound the remote sync push
        // so slow WebDAV responses never freeze window close.
        persistCurrentProgress(applyPauseRewind = wasPlaying, pushSync = false)
        withTimeoutOrNull(SHUTDOWN_SYNC_TIMEOUT_MS) {
            runCatching { onSyncPushAfterSave() }
        }
    }

    private fun launchDeferredMetadataProbe(
        book: WebDavItem,
        header: LazyMp4Header,
        needChapters: Boolean,
        needCover: Boolean
    ) {
        chapterJob?.cancel()
        chapterJob = scope.launch {
            // Brief yield so initial audio buffer settles first on single-stream WebDAV.
            delay(1_200L)
            if (activeBook?.bookId != book.bookId) return@launch
            runCatching {
                val pagedReader = PagedByteRangeReader(
                    delegate = OkHttpCachedByteRangeReader(diskCache, book.url, book.accountId),
                    pageSizeBytes = 128 * 1024,
                    maxCachedPages = 6
                )
                if (needChapters) {
                    val chapters = LazyMp4ChapterLoader.loadChapters(header, pagedReader)
                    if (chapters.isNotEmpty()) {
                        chapterStore.saveChapters(book.bookId, chapters)
                        stateStore.update { cur ->
                            if (cur.activeBookId != book.bookId) cur
                            else cur.copy(
                                chapters = chapters,
                                chapterLoadState = ChapterLoadState.LOADED,
                                activeChapterIndex = ChapterNavigator.findActiveChapterIndex(
                                    chapters,
                                    cur.currentPositionMs
                                )
                            )
                        }
                    } else {
                        stateStore.update { cur ->
                            if (cur.activeBookId == book.bookId) cur.copy(chapterLoadState = ChapterLoadState.UNAVAILABLE)
                            else cur
                        }
                    }
                }
                if (needCover) {
                    val coverBytes = LazyMp4CoverLoader.loadCoverBytes(header, pagedReader)
                    if (coverBytes != null && coverBytes.isNotEmpty()) {
                        val savedPath = coverRepository.saveCoverBytes(book.bookId, coverBytes)
                        if (savedPath != null) {
                            stateStore.update { cur ->
                                if (cur.activeBookId == book.bookId) cur.copy(activeCoverPath = savedPath)
                                else cur
                            }
                        }
                    }
                }
            }.onFailure { err ->
                CoreLogger.w(TAG, "Deferred MP4 chapter/cover probe failed: ${err.message}")
                if (needChapters) {
                    stateStore.update { cur ->
                        if (cur.activeBookId == book.bookId) cur.copy(chapterLoadState = ChapterLoadState.UNAVAILABLE)
                        else cur
                    }
                }
            }
        }
    }

    private fun startAutoSaveTicker() {
        autoSaveJob?.cancel()
        autoSaveJob = scope.launch {
            while (true) {
                delay(AUTO_SAVE_INTERVAL_MS)
                if (stateStore.current.isPlaying) {
                    persistCurrentProgress(applyPauseRewind = false, pushSync = false)
                }
            }
        }
    }

    private fun scheduleReconnect(errorMessage: String) {
        val book = activeBook ?: return
        reconnectJob?.cancel()
        val nextAttempt = reconnectAttempt + 1
        val delayMs = RetryBackoffPolicy.calculateRetryDelayMs(nextAttempt, isPermanentError = false)
        if (delayMs == RetryBackoffPolicy.NO_RETRY_MS) {
            stateStore.update {
                it.copy(
                    status = PlaybackStatus.ERROR,
                    isPlaying = false,
                    isReconnecting = false,
                    errorMessage = errorMessage
                )
            }
            return
        }
        reconnectAttempt = nextAttempt
        stateStore.update {
            it.copy(
                status = PlaybackStatus.RECONNECTING,
                isPlaying = false,
                isReconnecting = true,
                reconnectAttempt = nextAttempt,
                errorMessage = null
            )
        }
        reconnectJob = scope.launch {
            delay(delayMs)
            if (activeBook?.bookId != book.bookId) return@launch
            val header = activeLazyHeader
            if (header != null) {
                reloadLazyStreamAt(book, header, lastKnownPositionMs, playWhenReady = true)
            } else {
                val ext = "." + book.name.substringAfterLast('.', "m4b")
                val proxyUrl = proxy.proxyUrlFor(book.url, ext, book.accountId)
                engine.load(
                    url = proxyUrl,
                    startPositionMs = lastKnownPositionMs,
                    speed = activeSpeed,
                    playWhenReady = true
                )
            }
        }
    }

    private suspend fun persistCurrentProgress(applyPauseRewind: Boolean, pushSync: Boolean) {
        val shouldPush = persistMutex.withLock {
            val book = activeBook ?: return
            if (!hasReachedReady && lastKnownPositionMs <= 0L) return
            val settings = settingsProvider()
            val positionToSave = if (applyPauseRewind && settings.pauseRewindSeconds > 0) {
                PlaybackPositionHelper.computeSkipTargetMs(
                    currentPositionMs = lastKnownPositionMs,
                    deltaMs = -(settings.pauseRewindSeconds * 1000L),
                    durationMs = lastKnownDurationMs,
                    chapters = stateStore.current.chapters
                )
            } else {
                lastKnownPositionMs
            }
            progressStore.upsert(
                BookProgress(
                    bookId = book.bookId,
                    title = book.name,
                    relativePath = book.relativePath,
                    positionMs = positionToSave.coerceAtLeast(0L),
                    durationMs = lastKnownDurationMs.coerceAtLeast(0L),
                    lastPlayedAt = System.currentTimeMillis(),
                    playbackSpeed = activeSpeed
                )
            )
            pushSync
        }
        if (shouldPush) {
            runCatching { onSyncPushAfterSave() }
        }
    }

    override fun close() {
        loadJob?.cancel()
        chapterJob?.cancel()
        autoSaveJob?.cancel()
        reconnectJob?.cancel()
        proxy.cancelActiveLazyStream()
        engine.close()
        scope.cancel()
    }

    private companion object {
        const val TAG = "DesktopPlaybackCtrl"
        const val AUTO_SAVE_INTERVAL_MS = 5_000L
        const val MAX_BACKWARD_CACHE_SEEK_MS = 180_000L // fallback when demuxer-cache-state is unavailable
        const val BACKWARD_CACHE_SAFETY_MARGIN_MS = 500L
        const val FORWARD_CACHE_SAFETY_MARGIN_MS = 2_000L
        const val SEEK_SETTLE_GRACE_NANOS = 700_000_000L
        const val SEEK_SETTLE_TOLERANCE_MS = 1_500L
        const val SHUTDOWN_SYNC_TIMEOUT_MS = 2_000L
    }
}
