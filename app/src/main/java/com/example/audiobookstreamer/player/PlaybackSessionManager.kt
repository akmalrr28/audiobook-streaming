package com.example.audiobookstreamer.player

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.example.audiobookstreamer.data.library.BookCoverRepository
import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.data.model.BookIdentity
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.progress.ChapterCacheRepository
import com.example.audiobookstreamer.data.progress.ProgressRepository
import com.example.audiobookstreamer.data.progress.ResumePositionCalculator
import com.example.audiobookstreamer.data.webdav.WebDavUrlResolver
import com.example.audiobookstreamer.player.lazymp4.LazyMp4HeaderCache
import com.example.audiobookstreamer.ui.common.BookTitleFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Owns the long-lived ExoPlayer inside [AudiobookPlaybackService], coordinates embedded .m4b
 * chapters persisted in Room, bounded disk caching, network auto-recovery, and progress saving.
 */
@OptIn(UnstableApi::class)
class PlaybackSessionManager(
    context: Context,
    private val settingsRepository: SettingsRepository,
    private val settingsProvider: () -> WebDavSettings,
    private val progressRepository: ProgressRepository,
    private val chapterCacheRepository: ChapterCacheRepository,
    private val mediaCacheManager: MediaCacheManager,
    private val stateStore: PlaybackStateStore,
    private val bookCoverRepository: BookCoverRepository? = null,
    private val headerCache: LazyMp4HeaderCache? = null,
    private val onLiveNotificationTick: (force: Boolean) -> Unit = {},
    private val onMediaControlsChanged: () -> Unit = {},
    private val localDownloadUriProvider: (bookId: String) -> String? = { null },
    private val onSyncPullBeforeLoad: suspend () -> Unit = {},
    private val onSyncPushAfterSave: suspend () -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var positionTickerJob: Job? = null
    private var autoSaveJob: Job? = null
    private var loadJob: Job? = null
    private var reconnectJob: Job? = null

    private var activeBookId: String? = null
    @Volatile
    private var activeAccountId: String = WebDavAccount.PRIMARY_ID
    private var activeRelativePath: String = ""
    private var activePlaybackSpeed: Float = PlaybackSpeedConfig.DEFAULT_SPEED
    private var hasReachedReadyForCurrentBook: Boolean = false
    private var lastPlayWhenReady: Boolean = false
    private var lastNotifiedChapterIndex: Int? = null
    private var lastKnownPositionMs: Long = 0L
    private var serviceReconnectAttempt: Int = 0
    private var persistedChaptersSignature: List<BookChapter> = emptyList()
    @Volatile
    private var awaitingLazyChaptersForBookId: String? = null
    private var cachedArtworkBookId: String? = null
    private var cachedArtworkPath: String? = null
    private var cachedArtworkBytes: ByteArray? = null

    private val transferTracker = NetworkTransferTracker { stats ->
        stateStore.update { it.copy(transferStats = stats) }
    }

    private val exoPlayer: ExoPlayer = StreamingPlayerFactory.create(
        context = appContext,
        settingsProvider = settingsProvider,
        mediaCacheManager = mediaCacheManager,
        transferTracker = transferTracker,
        onRangeDiagnostics = { diagnostics ->
            stateStore.update {
                it.copy(
                    rangeDiagnostics = diagnostics,
                    isReconnecting = false,
                    reconnectAttempt = 0
                )
            }
        },
        onTransientLoadError = { attempt, _ ->
            stateStore.update {
                it.copy(
                    isReconnecting = true,
                    reconnectAttempt = attempt
                )
            }
        },
        shouldLoadLazyChapters = { bookId ->
            val needsLoad = bookId == activeBookId && persistedChaptersSignature.isEmpty()
            if (needsLoad) {
                awaitingLazyChaptersForBookId = bookId
            }
            needsLoad
        },
        onLazyChaptersLoaded = { bookId, chapters ->
            scope.launch {
                if (awaitingLazyChaptersForBookId == bookId) {
                    awaitingLazyChaptersForBookId = null
                }
                if (activeBookId != bookId) return@launch
                applyChapters(chapters)
                if (chapters.isNotEmpty() && chapters != persistedChaptersSignature) {
                    persistedChaptersSignature = chapters
                    scope.launch(NonCancellable) {
                        chapterCacheRepository.saveChapters(bookId, chapters)
                    }
                }
            }
        },
        headerCache = headerCache,
        onLazyMetadataHook = bookCoverRepository?.let { repo ->
            { bookId, header, reader ->
                if (!repo.hasCachedCover(bookId)) {
                    repo.extractFromParsedHeaderSync(bookId, header, reader)
                }
            }
        },
        activeAccountIdProvider = { activeAccountId }
    )

    val sessionPlayer: ChapterAwarePlayer = ChapterAwarePlayer(
        wrappedPlayer = exoPlayer,
        seekerWindowProvider = { resolveCurrentSeekerWindow() },
        onSeekBack = { seekByConfiguredDelta(forward = false) },
        onSeekForward = { seekByConfiguredDelta(forward = true) },
        onSeekAbsolute = { bookPosMs -> seekTo(bookPosMs) },
        metadataProvider = { buildCurrentMediaMetadata() }
    )

    fun resolveCurrentSeekerWindow(): SeekerWindow {
        val state = stateStore.current
        val liveDuration = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: state.durationMs
        return ChapterNavigator.resolveSeekerWindow(
            chapters = state.chapters,
            activeChapterIndex = state.activeChapterIndex,
            totalDurationMs = liveDuration
        )
    }

    private fun notifyMediaSessionControlsChanged() {
        sessionPlayer.refreshChapterControls()
        onMediaControlsChanged()
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            Log.d(
                TAG,
                "onPlaybackStateChanged(state=$playbackState, playWhenReady=${exoPlayer.playWhenReady}, " +
                    "pos=${exoPlayer.currentPosition}ms, buf=${exoPlayer.bufferedPosition}ms)"
            )
            if (playbackState == Player.STATE_READY) {
                hasReachedReadyForCurrentBook = true
                serviceReconnectAttempt = 0
                reconnectJob?.cancel()
                mediaCacheManager.refreshCacheSize()
            }
            val status = when (playbackState) {
                Player.STATE_IDLE -> if (reconnectJob?.isActive == true) PlaybackStatus.RECONNECTING else PlaybackStatus.IDLE
                Player.STATE_BUFFERING -> PlaybackStatus.BUFFERING
                Player.STATE_READY -> PlaybackStatus.READY
                Player.STATE_ENDED -> PlaybackStatus.ENDED
                else -> PlaybackStatus.IDLE
            }
            val clearReconnect = playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED
            updatePlayerMetrics(
                statusOverride = status,
                clearError = playbackState != Player.STATE_IDLE,
                clearReconnect = clearReconnect
            )
            if (playbackState == Player.STATE_ENDED) {
                persistProgressNow()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val wasPlayWhenReady = lastPlayWhenReady
            lastPlayWhenReady = playWhenReady
            Log.d(
                TAG,
                "onPlayWhenReadyChanged(playWhenReady=$playWhenReady, was=$wasPlayWhenReady, reason=$reason, " +
                    "state=${exoPlayer.playbackState}, pos=${exoPlayer.currentPosition}ms)"
            )
            if (wasPlayWhenReady &&
                !playWhenReady &&
                hasReachedReadyForCurrentBook &&
                activeBookId != null &&
                exoPlayer.playbackState == Player.STATE_READY &&
                reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
            ) {
                val rewindSec = PlaybackRewindConfig.clampPauseRewindSec(
                    settingsProvider().pauseRewindSeconds
                )
                if (rewindSec > 0) {
                    val currentPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    if (currentPos > 0L) {
                        val duration = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                            ?: stateStore.current.durationMs
                        val target = PlaybackPositionHelper.computeSkipTargetMs(
                            currentPositionMs = currentPos,
                            deltaMs = -(rewindSec * 1_000L),
                            durationMs = duration,
                            chapters = stateStore.current.chapters
                        )
                        if (target < currentPos) {
                            exoPlayer.seekTo(target)
                        }
                    }
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            Log.d(
                TAG,
                "onIsPlayingChanged(isPlaying=$isPlaying, state=${exoPlayer.playbackState}, " +
                    "pos=${exoPlayer.currentPosition}ms, buf=${exoPlayer.bufferedPosition}ms)"
            )
            stateStore.update {
                it.copy(isPlaying = isPlaying)
            }
            if (isPlaying) {
                startPositionTicker()
                startAutoSaveTicker()
            } else {
                stopPositionTicker()
                stopAutoSaveTicker()
                updatePlayerMetrics()
                persistProgressNow(pushSync = true)
                mediaCacheManager.refreshCacheSize()
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            val normalized = PlaybackSpeedConfig.clampAndSnap(playbackParameters.speed)
            if (normalized != activePlaybackSpeed) {
                activePlaybackSpeed = normalized
                stateStore.update { it.copy(playbackSpeed = normalized) }
                persistSpeedOnlyOrFull(normalized)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                updatePlayerMetrics()
                persistProgressNow()
                notifyMediaSessionControlsChanged()
                onLiveNotificationTick(true)
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val bookId = activeBookId
            val coverRepo = bookCoverRepository
            if (bookId != null && coverRepo != null && !coverRepo.hasCachedCover(bookId)) {
                val embeddedCover = EmbeddedChapterExtractor.extractEmbeddedCoverBytes(tracks)
                if (embeddedCover != null) {
                    scope.launch(NonCancellable) {
                        coverRepo.saveEmbeddedCoverIfMissing(bookId, embeddedCover)
                    }
                }
            }

            val durationMs = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                ?: stateStore.current.durationMs
            val extracted = EmbeddedChapterExtractor.extractFromTracks(tracks, durationMs)
            if (extracted.isNotEmpty()) {
                applyChapters(extracted)
                if (bookId != null && extracted != persistedChaptersSignature) {
                    persistedChaptersSignature = extracted
                    scope.launch(NonCancellable) {
                        chapterCacheRepository.saveChapters(bookId, extracted)
                    }
                }
            } else if (tracks.groups.isNotEmpty() &&
                stateStore.current.chapters.isEmpty() &&
                awaitingLazyChaptersForBookId != activeBookId
            ) {
                applyChapters(emptyList())
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(
                TAG,
                "onPlayerError(code=${error.errorCodeName}, pos=${exoPlayer.currentPosition}ms, " +
                    "msg=${error.message})",
                error
            )
            stopPositionTicker()
            stopAutoSaveTicker()
            persistProgressNow()

            if (!AudiobookLoadErrorHandlingPolicy.isPermanentError(error) && activeBookId != null) {
                scheduleAutomaticReconnect()
            } else {
                reconnectJob?.cancel()
                stateStore.update {
                    it.copy(
                        status = PlaybackStatus.ERROR,
                        isPlaying = false,
                        isReconnecting = false,
                        reconnectAttempt = 0,
                        errorMessage = mapPlaybackError(error)
                    )
                }
            }
        }
    }

    init {
        exoPlayer.addListener(playerListener)
        bookCoverRepository?.let { repo ->
            scope.launch {
                repo.coverPaths.collect { paths ->
                    val bookId = activeBookId ?: return@collect
                    val newPath = paths[bookId] ?: return@collect
                    if (stateStore.current.activeCoverPath != newPath) {
                        stateStore.update { it.copy(activeCoverPath = newPath) }
                        refreshCachedArtworkBytes(bookId, newPath)
                        notifyMediaSessionControlsChanged()
                    }
                }
            }
        }
    }

    fun loadBook(
        filePath: String,
        displayNameOverride: String? = null,
        relativePathOverride: String? = null
    ) {
        reconnectJob?.cancel()
        loadJob?.cancel()
        loadJob = scope.launch {
            val settings = settingsProvider().takeIf { it.hasCredentials }
                ?: settingsRepository.settingsFlow.first()
            val directLocalUri = localDownloadUriProvider(filePath)
            if (!settings.hasCredentials && directLocalUri == null) {
                stateStore.update {
                    it.copy(
                        status = PlaybackStatus.ERROR,
                        isReconnecting = false,
                        errorMessage = "Add your WebDAV URL, username, and password in Settings first."
                    )
                }
                return@launch
            }

            val parsedAccountId = BookIdentity.extractAccountId(filePath)
            val rawUrlOrPath = BookIdentity.extractRemoteUrl(filePath)
            val targetAccount = settings.findAccount(parsedAccountId) ?: settings.primaryAccount
            val targetBaseUrl = targetAccount?.baseUrl ?: settings.baseUrl
            val resolvedUrl = if (directLocalUri == null) {
                WebDavUrlResolver.resolveFileUrl(targetBaseUrl, rawUrlOrPath).getOrElse { err ->
                    stateStore.update {
                        it.copy(
                            status = PlaybackStatus.ERROR,
                            isReconnecting = false,
                            errorMessage = err.message ?: "That file URL isn't valid."
                        )
                    }
                    return@launch
                }
            } else {
                WebDavUrlResolver.resolveFileUrl(targetBaseUrl, rawUrlOrPath).getOrNull()
            }

            persistProgressWithRewindIfPlaying()
            activeBookId = null
            hasReachedReadyForCurrentBook = false
            lastPlayWhenReady = false
            stopPositionTicker()
            stopAutoSaveTicker()
            exoPlayer.stop()
            exoPlayer.clearMediaItems()

            mediaCacheManager.reconfigureIfIdle(settings.maxCacheSizeMb, isPlayerActive = false)

            val resolvedUrlStr = resolvedUrl?.toString() ?: rawUrlOrPath
            val resolvedAccountId = targetAccount?.id ?: parsedAccountId
            val bookId = if (directLocalUri != null) {
                filePath
            } else {
                BookIdentity.buildBookId(resolvedAccountId, resolvedUrlStr)
            }
            val localPlaybackUri = directLocalUri ?: localDownloadUriProvider(bookId)
            val displayTitle = displayNameOverride?.takeIf { it.isNotBlank() }
                ?: resolvedUrl?.pathSegments?.lastOrNull { it.isNotEmpty() }
                ?: filePath
            val resolvedRelativePath = relativePathOverride?.takeIf { it.isNotBlank() }
                ?: resolvedUrl?.let { url ->
                    targetBaseUrl.trim().toHttpUrlOrNull()?.let { base ->
                        WebDavUrlResolver.computeRelativePath(base, url)
                    }
                }.orEmpty()

            activeBookId = bookId
            activeAccountId = resolvedAccountId
            activeRelativePath = resolvedRelativePath
            hasReachedReadyForCurrentBook = false
            lastNotifiedChapterIndex = null
            lastKnownPositionMs = 0L
            serviceReconnectAttempt = 0
            persistedChaptersSignature = emptyList()
            awaitingLazyChaptersForBookId = null
            transferTracker.reset()

            // Pull latest cross-device WebDAV progress with a short timeout so offline local playback never stalls.
            withTimeoutOrNull(if (localPlaybackUri != null) 1_500L else 3_000L) {
                runCatching { onSyncPullBeforeLoad() }
            }

            val (savedProgress, cachedChapters) = coroutineScope {
                val progressDeferred = async { progressRepository.getProgress(bookId) }
                val chaptersDeferred = async { chapterCacheRepository.getChapters(bookId) }
                progressDeferred.await() to chaptersDeferred.await()
            }
            persistedChaptersSignature = cachedChapters

            // Saved progress is already rewound once on pause or active-playback stop;
            // restore the exact saved position here to prevent double-rewinding.
            val resumeMs = ResumePositionCalculator.computeResumePositionMs(
                savedPositionMs = savedProgress?.positionMs ?: 0L,
                rewindMs = 0L,
                durationMs = savedProgress?.durationMs?.takeIf { it > 0L }
            )
            lastKnownPositionMs = resumeMs
            val restoredSpeed = PlaybackSpeedConfig.clampAndSnap(
                savedProgress?.playbackSpeed ?: PlaybackSpeedConfig.DEFAULT_SPEED
            )
            val resolvedTitle = savedProgress?.title?.takeIf { it.isNotBlank() } ?: displayTitle
            activePlaybackSpeed = restoredSpeed
            val initialChapterIdx = if (cachedChapters.isNotEmpty()) {
                ChapterNavigator.findActiveChapterIndex(cachedChapters, resumeMs)
            } else {
                null
            }
            lastNotifiedChapterIndex = initialChapterIdx

            val initialCoverPath = bookCoverRepository?.getCachedCoverPath(bookId)
            val initialArtworkBytes = refreshCachedArtworkBytes(bookId, initialCoverPath)

            stateStore.set(
                PlayerUiState(
                    status = PlaybackStatus.LOADING,
                    activeBookId = bookId,
                    activeBookTitle = resolvedTitle,
                    activeCoverPath = initialCoverPath,
                    playbackSpeed = restoredSpeed,
                    currentPositionMs = resumeMs,
                    durationMs = savedProgress?.durationMs?.coerceAtLeast(0L) ?: 0L,
                    chapterLoadState = if (cachedChapters.isNotEmpty()) {
                        ChapterLoadState.LOADED
                    } else {
                        ChapterLoadState.LOADING
                    },
                    chapters = cachedChapters,
                    activeChapterIndex = initialChapterIdx
                )
            )

            val metadataBuilder = MediaMetadata.Builder()
                .setTitle(BookTitleFormatter.format(resolvedTitle))
                .setArtist(
                    initialChapterIdx?.let { cachedChapters.getOrNull(it)?.title } ?: "Audiobook"
                )
            if (initialArtworkBytes != null) {
                metadataBuilder.setArtworkData(initialArtworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            }

            val playbackUri = localPlaybackUri ?: resolvedUrlStr
            Log.d(
                TAG,
                "loadBook(bookId=$bookId, source=${if (localPlaybackUri != null) "LOCAL_DOWNLOAD" else "WEBDAV_STREAM"})"
            )
            val mediaItem = MediaItem.Builder()
                .setMediaId(bookId)
                .setUri(playbackUri)
                .setCustomCacheKey(bookId)
                .setMediaMetadata(metadataBuilder.build())
                .build()

            exoPlayer.playbackParameters = PlaybackParameters(restoredSpeed, PITCH_NORMAL)
            exoPlayer.setMediaItem(mediaItem, resumeMs)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
            notifyMediaSessionControlsChanged()
        }
    }

    suspend fun buildLastPlayedResumptionSnapshot(): Pair<MediaItem, Long>? {
        val lastPlayed = progressRepository.observeLastPlayed().first() ?: return null
        val chapters = chapterCacheRepository.getChapters(lastPlayed.bookId)
        val resumeMs = ResumePositionCalculator.computeResumePositionMs(
            savedPositionMs = lastPlayed.positionMs,
            rewindMs = 0L,
            durationMs = lastPlayed.durationMs.takeIf { it > 0L }
        )
        val activeIdx = if (chapters.isNotEmpty()) {
            ChapterNavigator.findActiveChapterIndex(chapters, resumeMs)
        } else {
            null
        }
        val window = ChapterNavigator.resolveSeekerWindow(
            chapters = chapters,
            activeChapterIndex = activeIdx,
            totalDurationMs = lastPlayed.durationMs
        )
        val artworkBytes = bookCoverRepository?.readCachedCoverBytes(lastPlayed.bookId)
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(BookTitleFormatter.format(lastPlayed.title))
            .setArtist(activeIdx?.let { chapters.getOrNull(it)?.title } ?: "Audiobook")
        if (artworkBytes != null) {
            metadataBuilder.setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        }
        val mediaItem = MediaItem.Builder()
            .setMediaId(lastPlayed.bookId)
            .setMediaMetadata(metadataBuilder.build())
            .build()
        val startPosMs = ChapterTimelineMapper.toNotificationPositionMs(resumeMs, window)
        return mediaItem to startPosMs
    }

    fun resumeLastPlayedFromSystem() {
        scope.launch {
            val lastPlayed = progressRepository.observeLastPlayed().first() ?: return@launch
            loadBook(
                filePath = lastPlayed.bookId,
                displayNameOverride = lastPlayed.title,
                relativePathOverride = lastPlayed.relativePath.takeIf { it.isNotBlank() }
            )
        }
    }

    fun previousChapter() {
        val state = stateStore.current
        val targetMs = ChapterNavigator.previousChapterStartMs(state.chapters, state.currentPositionMs) ?: return
        seekTo(targetMs)
    }

    fun nextChapter() {
        val state = stateStore.current
        val targetMs = ChapterNavigator.nextChapterStartMs(state.chapters, state.currentPositionMs) ?: return
        seekTo(targetMs)
    }

    fun seekTo(positionMs: Long) {
        val duration = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
        val clamped = if (duration != null) {
            positionMs.coerceIn(0L, duration)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        lastKnownPositionMs = clamped
        exoPlayer.seekTo(clamped)
        updatePositionState(clamped)
        persistProgressNow(positionOverrideMs = clamped)
    }

    fun stopPlaybackSafely() {
        persistProgressWithRewindIfPlaying()
        activeBookId = null
        activeRelativePath = ""
        hasReachedReadyForCurrentBook = false
        lastPlayWhenReady = false
        reconnectJob?.cancel()
        reconnectJob = null
        loadJob?.cancel()
        stopPositionTicker()
        stopAutoSaveTicker()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        lastNotifiedChapterIndex = null
        lastKnownPositionMs = 0L
        serviceReconnectAttempt = 0
        persistedChaptersSignature = emptyList()
        awaitingLazyChaptersForBookId = null
        transferTracker.reset()
        cachedArtworkBookId = null
        cachedArtworkPath = null
        cachedArtworkBytes = null
        stateStore.set(PlayerUiState())
        notifyMediaSessionControlsChanged()
    }

    fun clearCacheSafely() {
        stopPlaybackSafely()
        mediaCacheManager.clearAllCache()
    }

    /**
     * Persists progress while applying the configured pause-rewind ONLY if playback is still
     * actively running (not already paused), preventing double-rewind across pause -> stop -> resume.
     */
    private fun persistProgressWithRewindIfPlaying() {
        if (!hasReachedReadyForCurrentBook || activeBookId == null) return
        val shouldApplyRewind = exoPlayer.playWhenReady &&
            exoPlayer.playbackState != Player.STATE_ENDED &&
            exoPlayer.playbackState != Player.STATE_IDLE
        if (shouldApplyRewind) {
            val rewindSec = PlaybackRewindConfig.clampPauseRewindSec(
                settingsProvider().pauseRewindSeconds
            )
            if (rewindSec > 0) {
                val currentPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                val duration = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                    ?: stateStore.current.durationMs
                val rewoundPos = PlaybackPositionHelper.computeSkipTargetMs(
                    currentPositionMs = currentPos,
                    deltaMs = -(rewindSec * 1_000L),
                    durationMs = duration,
                    chapters = stateStore.current.chapters
                )
                persistProgressNow(positionOverrideMs = rewoundPos, pushSync = true)
                return
            }
        }
        persistProgressNow(pushSync = true)
    }

    fun persistProgressNow(positionOverrideMs: Long? = null, pushSync: Boolean = false) {
        val bookId = activeBookId ?: return
        if (!hasReachedReadyForCurrentBook) return

        val snapshot = stateStore.current
        val positionMs = (positionOverrideMs ?: exoPlayer.currentPosition).coerceAtLeast(0L)
        lastKnownPositionMs = positionMs
        val durationMs = exoPlayer.duration
            .takeIf { it != C.TIME_UNSET && it > 0L }
            ?: snapshot.durationMs

        scope.launch(NonCancellable) {
            progressRepository.saveProgress(
                bookId = bookId,
                title = snapshot.activeBookTitle,
                relativePath = activeRelativePath,
                positionMs = positionMs,
                durationMs = durationMs,
                playbackSpeed = activePlaybackSpeed
            )
            if (pushSync) {
                runCatching { onSyncPushAfterSave() }
            }
        }
    }

    fun release() {
        persistProgressNow()
        reconnectJob?.cancel()
        loadJob?.cancel()
        stopPositionTicker()
        stopAutoSaveTicker()
        exoPlayer.removeListener(playerListener)
        exoPlayer.release()
        scope.cancel()
    }

    private fun scheduleAutomaticReconnect() {
        if (reconnectJob?.isActive == true) return
        val nextAttempt = serviceReconnectAttempt + 1
        if (nextAttempt > MAX_SERVICE_RECONNECT_ATTEMPTS) {
            stateStore.update {
                it.copy(
                    status = PlaybackStatus.ERROR,
                    isPlaying = false,
                    isReconnecting = false,
                    reconnectAttempt = 0,
                    errorMessage = "Connection lost for too long. Tap Retry to reconnect."
                )
            }
            return
        }
        serviceReconnectAttempt = nextAttempt
        val resumeAtMs = exoPlayer.currentPosition.takeIf { it > 0L } ?: lastKnownPositionMs
        reconnectJob = scope.launch {
            stateStore.update {
                it.copy(
                    status = PlaybackStatus.RECONNECTING,
                    isPlaying = false,
                    isReconnecting = true,
                    reconnectAttempt = nextAttempt,
                    errorMessage = null
                )
            }
            val delayMs = RetryBackoffPolicy.calculateRetryDelayMs(
                errorCount = nextAttempt,
                isPermanentError = false
            ).takeIf { it != C.TIME_UNSET } ?: FALLBACK_RECONNECT_DELAY_MS
            Log.w(TAG, "Playback error recovery attempt #$nextAttempt in ${delayMs}ms")
            delay(delayMs)
            if (!isActive || activeBookId == null) return@launch

            exoPlayer.seekTo(resumeAtMs.coerceAtLeast(0L))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }
    }

    private fun persistSpeedOnlyOrFull(speed: Float) {
        val bookId = activeBookId ?: return
        if (hasReachedReadyForCurrentBook) {
            persistProgressNow(pushSync = true)
        } else {
            scope.launch(NonCancellable) {
                val existing = progressRepository.getProgress(bookId)
                if (existing != null) {
                    progressRepository.updatePlaybackSpeed(bookId, speed)
                } else {
                    val snapshot = stateStore.current
                    progressRepository.saveProgress(
                        bookId = bookId,
                        title = snapshot.activeBookTitle,
                        relativePath = activeRelativePath,
                        positionMs = snapshot.currentPositionMs,
                        durationMs = snapshot.durationMs,
                        playbackSpeed = speed
                    )
                }
                runCatching { onSyncPushAfterSave() }
            }
        }
    }

    private fun applyChapters(chapters: List<BookChapter>) {
        stateStore.update { state ->
            val activeIdx = if (chapters.isEmpty()) {
                null
            } else {
                ChapterNavigator.findActiveChapterIndex(chapters, state.currentPositionMs)
            }
            lastNotifiedChapterIndex = activeIdx
            state.copy(
                chapterLoadState = if (chapters.isEmpty()) {
                    ChapterLoadState.UNAVAILABLE
                } else {
                    ChapterLoadState.LOADED
                },
                chapters = chapters,
                activeChapterIndex = activeIdx
            )
        }
        notifyMediaSessionControlsChanged()
    }

    fun seekByDelta(deltaMs: Long) {
        val currentPos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val duration = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: stateStore.current.durationMs
        val target = PlaybackPositionHelper.computeSkipTargetMs(
            currentPositionMs = currentPos,
            deltaMs = deltaMs,
            durationMs = duration,
            chapters = stateStore.current.chapters
        )
        if (kotlin.math.abs(target - currentPos) < 50L) return
        seekTo(target)
    }

    fun seekByConfiguredDelta(forward: Boolean) {
        val settings = settingsProvider()
        val deltaMs = if (forward) {
            PlaybackRewindConfig.clampSkipSec(settings.skipForwardSeconds) * 1_000L
        } else {
            -(PlaybackRewindConfig.clampSkipSec(settings.skipBackSeconds) * 1_000L)
        }
        seekByDelta(deltaMs)
    }

    private fun startPositionTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive) {
                updatePlayerMetrics()
                onLiveNotificationTick(false)
                delay(POSITION_POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = null
    }

    private fun startAutoSaveTicker() {
        if (autoSaveJob?.isActive == true) return
        autoSaveJob = scope.launch {
            while (isActive) {
                delay(AUTO_SAVE_INTERVAL_MS)
                persistProgressNow()
                mediaCacheManager.refreshCacheSize()
            }
        }
    }

    private fun stopAutoSaveTicker() {
        autoSaveJob?.cancel()
        autoSaveJob = null
    }

    private fun updatePlayerMetrics(
        statusOverride: PlaybackStatus? = null,
        clearError: Boolean = false,
        clearReconnect: Boolean = false
    ) {
        val duration = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val position = exoPlayer.currentPosition.coerceAtLeast(0L)
        val buffered = exoPlayer.bufferedPosition.coerceAtLeast(position)
        lastKnownPositionMs = position
        var chapterChanged = false

        stateStore.update { state ->
            val resolvedDuration = if (duration > 0L) duration else state.durationMs
            val activeIdx = ChapterNavigator.findActiveChapterIndex(state.chapters, position)
            if (activeIdx != lastNotifiedChapterIndex) {
                lastNotifiedChapterIndex = activeIdx
                chapterChanged = true
            }
            state.copy(
                status = statusOverride ?: state.status,
                isPlaying = exoPlayer.isPlaying,
                isReconnecting = if (clearReconnect) false else state.isReconnecting,
                reconnectAttempt = if (clearReconnect) 0 else state.reconnectAttempt,
                currentPositionMs = position,
                bufferedPositionMs = buffered,
                durationMs = resolvedDuration,
                activeChapterIndex = activeIdx,
                errorMessage = if (clearError) null else state.errorMessage
            )
        }
        if (chapterChanged) {
            notifyMediaSessionControlsChanged()
        }
    }

    private fun updatePositionState(positionMs: Long) {
        var chapterChanged = false
        stateStore.update { state ->
            val activeIdx = ChapterNavigator.findActiveChapterIndex(state.chapters, positionMs)
            if (activeIdx != lastNotifiedChapterIndex) {
                lastNotifiedChapterIndex = activeIdx
                chapterChanged = true
            }
            state.copy(
                currentPositionMs = positionMs,
                activeChapterIndex = activeIdx
            )
        }
        if (chapterChanged) {
            notifyMediaSessionControlsChanged()
        }
    }

    private fun refreshCachedArtworkBytes(bookId: String, coverPath: String?): ByteArray? {
        if (bookId == cachedArtworkBookId && coverPath == cachedArtworkPath && cachedArtworkBytes != null) {
            return cachedArtworkBytes
        }
        val bytes = bookCoverRepository?.readCachedCoverBytes(bookId)
        cachedArtworkBookId = bookId
        cachedArtworkPath = coverPath
        cachedArtworkBytes = bytes
        return bytes
    }

    private fun buildCurrentMediaMetadata(): MediaMetadata? {
        val snapshot = stateStore.current
        if (snapshot.activeBookTitle.isBlank()) return null
        val chapterTitle = snapshot.activeChapter?.title
        val builder = MediaMetadata.Builder()
            .setTitle(BookTitleFormatter.format(snapshot.activeBookTitle))
            .setArtist(chapterTitle ?: "Audiobook")
        val bookId = activeBookId
        if (bookId != null) {
            val artworkBytes = if (bookId == cachedArtworkBookId && snapshot.activeCoverPath == cachedArtworkPath) {
                cachedArtworkBytes
            } else {
                refreshCachedArtworkBytes(bookId, snapshot.activeCoverPath)
            }
            if (artworkBytes != null) {
                builder.setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            }
        }
        return builder.build()
    }

    private fun mapPlaybackError(error: PlaybackException): String {
        val cause = error.cause
        if (cause is HttpDataSource.InvalidResponseCodeException) {
            return when (cause.responseCode) {
                401 -> "Sign-in failed (HTTP 401). Check your username and password in Settings."
                403 -> "Access denied for this file (HTTP 403)."
                404 -> "Couldn't find this audio file on the server (HTTP 404)."
                else -> "The server returned an error (HTTP ${cause.responseCode})."
            }
        }
        return error.localizedMessage ?: "Couldn't play audio (${error.errorCodeName})."
    }

    private companion object {
        const val TAG = "PlaybackSession"
        const val POSITION_POLL_INTERVAL_MS = 500L
        const val AUTO_SAVE_INTERVAL_MS = 5_000L
        const val PITCH_NORMAL = 1.0f
        const val MAX_SERVICE_RECONNECT_ATTEMPTS = 12
        const val FALLBACK_RECONNECT_DELAY_MS = 4_000L
    }
}
