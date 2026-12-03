package com.example.audiobookstreamer.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.progress.ProgressRepository
import com.example.audiobookstreamer.data.progress.ResumePositionCalculator
import com.example.audiobookstreamer.data.webdav.ChapterClient
import com.example.audiobookstreamer.data.webdav.ChapterFetchResult
import com.example.audiobookstreamer.data.webdav.WebDavUrlResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Owns the long-lived ExoPlayer inside [AudiobookPlaybackService], coordinates sidecar chapters,
 * updates [PlaybackStateStore], and persists playback progress & speed to Room.
 */
@OptIn(UnstableApi::class)
class PlaybackSessionManager(
    context: Context,
    private val settingsRepository: SettingsRepository,
    private val settingsProvider: () -> WebDavSettings,
    private val progressRepository: ProgressRepository,
    private val chapterClient: ChapterClient,
    private val stateStore: PlaybackStateStore
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var positionTickerJob: Job? = null
    private var autoSaveJob: Job? = null
    private var chapterFetchJob: Job? = null
    private var loadJob: Job? = null

    private var activeBookId: String? = null
    private var activeRelativePath: String = ""
    private var activePlaybackSpeed: Float = PlaybackSpeedConfig.DEFAULT_SPEED
    private var hasReachedReadyForCurrentBook: Boolean = false
    private var lastNotifiedChapterIndex: Int? = null

    private val exoPlayer: ExoPlayer = StreamingPlayerFactory.create(
        context = appContext,
        settingsProvider = settingsProvider,
        onRangeDiagnostics = { diagnostics ->
            stateStore.update { it.copy(rangeDiagnostics = diagnostics) }
        }
    )

    val sessionPlayer: ChapterAwarePlayer = ChapterAwarePlayer(
        player = exoPlayer,
        hasPreviousChapterProvider = { stateStore.current.hasPreviousChapter },
        hasNextChapterProvider = { stateStore.current.hasNextChapter },
        onPreviousChapter = { previousChapter() },
        onNextChapter = { nextChapter() },
        metadataProvider = { buildCurrentMediaMetadata() }
    )

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                hasReachedReadyForCurrentBook = true
            }
            val status = when (playbackState) {
                Player.STATE_IDLE -> PlaybackStatus.IDLE
                Player.STATE_BUFFERING -> PlaybackStatus.BUFFERING
                Player.STATE_READY -> PlaybackStatus.READY
                Player.STATE_ENDED -> PlaybackStatus.ENDED
                else -> PlaybackStatus.IDLE
            }
            updatePlayerMetrics(statusOverride = status, clearError = playbackState != Player.STATE_IDLE)
            if (playbackState == Player.STATE_ENDED) {
                persistProgressNow()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            stateStore.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                startPositionTicker()
                startAutoSaveTicker()
            } else {
                stopPositionTicker()
                stopAutoSaveTicker()
                updatePlayerMetrics()
                persistProgressNow()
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
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            stopPositionTicker()
            stopAutoSaveTicker()
            persistProgressNow()
            stateStore.update {
                it.copy(
                    status = PlaybackStatus.ERROR,
                    isPlaying = false,
                    errorMessage = mapPlaybackError(error)
                )
            }
        }
    }

    init {
        exoPlayer.addListener(playerListener)
    }

    fun loadBook(
        filePath: String,
        displayNameOverride: String? = null,
        relativePathOverride: String? = null
    ) {
        loadJob?.cancel()
        loadJob = scope.launch {
            val settings = settingsRepository.settingsFlow.first()
            if (!settings.hasCredentials) {
                stateStore.update {
                    it.copy(
                        status = PlaybackStatus.ERROR,
                        errorMessage = "Lengkapi URL WebDAV, username, dan password di menu Pengaturan dulu."
                    )
                }
                return@launch
            }

            val resolvedUrl = WebDavUrlResolver.resolveFileUrl(settings.baseUrl, filePath).getOrElse { err ->
                stateStore.update {
                    it.copy(
                        status = PlaybackStatus.ERROR,
                        errorMessage = err.message ?: "URL file tidak valid."
                    )
                }
                return@launch
            }

            persistProgressNow()
            chapterFetchJob?.cancel()
            stopPositionTicker()
            stopAutoSaveTicker()
            exoPlayer.stop()
            exoPlayer.clearMediaItems()

            val bookId = resolvedUrl.toString()
            val displayTitle = displayNameOverride?.takeIf { it.isNotBlank() }
                ?: resolvedUrl.pathSegments.lastOrNull { it.isNotEmpty() }
                ?: filePath
            val resolvedRelativePath = relativePathOverride?.takeIf { it.isNotBlank() }
                ?: settings.baseUrl.trim().toHttpUrlOrNull()?.let { base ->
                    WebDavUrlResolver.computeRelativePath(base, resolvedUrl)
                }.orEmpty()

            activeBookId = bookId
            activeRelativePath = resolvedRelativePath
            hasReachedReadyForCurrentBook = false
            lastNotifiedChapterIndex = null

            val savedProgress = progressRepository.getProgress(bookId)
            val resumeMs = ResumePositionCalculator.computeResumePositionMs(
                savedPositionMs = savedProgress?.positionMs ?: 0L,
                durationMs = savedProgress?.durationMs?.takeIf { it > 0L }
            )
            val restoredSpeed = PlaybackSpeedConfig.clampAndSnap(
                savedProgress?.playbackSpeed ?: PlaybackSpeedConfig.DEFAULT_SPEED
            )
            val resolvedTitle = savedProgress?.title?.takeIf { it.isNotBlank() } ?: displayTitle
            activePlaybackSpeed = restoredSpeed

            stateStore.set(
                PlayerUiState(
                    status = PlaybackStatus.LOADING,
                    activeBookTitle = resolvedTitle,
                    playbackSpeed = restoredSpeed,
                    currentPositionMs = resumeMs,
                    durationMs = savedProgress?.durationMs?.coerceAtLeast(0L) ?: 0L,
                    chapterLoadState = ChapterLoadState.LOADING
                )
            )

            val mediaItem = MediaItem.Builder()
                .setMediaId(bookId)
                .setUri(bookId)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(resolvedTitle)
                        .setArtist("Audiobook")
                        .build()
                )
                .build()

            exoPlayer.playbackParameters = PlaybackParameters(restoredSpeed, PITCH_NORMAL)
            exoPlayer.setMediaItem(mediaItem, resumeMs)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
            sessionPlayer.refreshChapterControls()

            loadSidecarChapters(settings, resolvedUrl)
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
        exoPlayer.seekTo(clamped)
        updatePositionState(clamped)
        persistProgressNow(positionOverrideMs = clamped)
    }

    fun persistProgressNow(positionOverrideMs: Long? = null) {
        val bookId = activeBookId ?: return
        if (!hasReachedReadyForCurrentBook) return

        val snapshot = stateStore.current
        val positionMs = (positionOverrideMs ?: exoPlayer.currentPosition).coerceAtLeast(0L)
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
        }
    }

    fun release() {
        persistProgressNow()
        loadJob?.cancel()
        chapterFetchJob?.cancel()
        stopPositionTicker()
        stopAutoSaveTicker()
        exoPlayer.removeListener(playerListener)
        exoPlayer.release()
        scope.cancel()
    }

    private fun persistSpeedOnlyOrFull(speed: Float) {
        val bookId = activeBookId ?: return
        if (hasReachedReadyForCurrentBook) {
            persistProgressNow()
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
            }
        }
    }

    private fun loadSidecarChapters(settings: WebDavSettings, bookUrl: HttpUrl) {
        chapterFetchJob?.cancel()
        chapterFetchJob = scope.launch {
            when (val result = chapterClient.fetchChapters(settings, bookUrl)) {
                is ChapterFetchResult.Loaded -> {
                    val bookChapters = result.bookChapters
                    stateStore.update { state ->
                        val resolvedTitle = bookChapters.title.ifBlank { state.activeBookTitle }
                        val resolvedDuration = if (state.durationMs > 0L) {
                            state.durationMs
                        } else {
                            bookChapters.durationMs
                        }
                        val activeIdx = ChapterNavigator.findActiveChapterIndex(
                            bookChapters.chapters,
                            state.currentPositionMs
                        )
                        lastNotifiedChapterIndex = activeIdx
                        state.copy(
                            activeBookTitle = resolvedTitle,
                            durationMs = resolvedDuration,
                            chapterLoadState = if (bookChapters.chapters.isEmpty()) {
                                ChapterLoadState.UNAVAILABLE
                            } else {
                                ChapterLoadState.LOADED
                            },
                            chapters = bookChapters.chapters,
                            activeChapterIndex = activeIdx
                        )
                    }
                    sessionPlayer.refreshChapterControls()
                }
                ChapterFetchResult.NotFound,
                ChapterFetchResult.Unavailable -> {
                    lastNotifiedChapterIndex = null
                    stateStore.update { state ->
                        state.copy(
                            chapterLoadState = ChapterLoadState.UNAVAILABLE,
                            chapters = emptyList(),
                            activeChapterIndex = null
                        )
                    }
                    sessionPlayer.refreshChapterControls()
                }
            }
        }
    }

    private fun startPositionTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive) {
                updatePlayerMetrics()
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
            }
        }
    }

    private fun stopAutoSaveTicker() {
        autoSaveJob?.cancel()
        autoSaveJob = null
    }

    private fun updatePlayerMetrics(
        statusOverride: PlaybackStatus? = null,
        clearError: Boolean = false
    ) {
        val duration = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val position = exoPlayer.currentPosition.coerceAtLeast(0L)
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
                currentPositionMs = position,
                durationMs = resolvedDuration,
                activeChapterIndex = activeIdx,
                errorMessage = if (clearError) null else state.errorMessage
            )
        }
        if (chapterChanged) {
            sessionPlayer.refreshChapterControls()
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
            sessionPlayer.refreshChapterControls()
        }
    }

    private fun buildCurrentMediaMetadata(): MediaMetadata? {
        val snapshot = stateStore.current
        if (snapshot.activeBookTitle.isBlank()) return null
        val chapterTitle = snapshot.activeChapter?.title
        return MediaMetadata.Builder()
            .setTitle(snapshot.activeBookTitle)
            .setArtist(chapterTitle ?: "Audiobook")
            .build()
    }

    private fun mapPlaybackError(error: PlaybackException): String {
        val cause = error.cause
        if (cause is HttpDataSource.InvalidResponseCodeException) {
            return when (cause.responseCode) {
                401 -> "Autentikasi gagal (HTTP 401). Periksa username atau App Password."
                403 -> "Akses ditolak (HTTP 403)."
                404 -> "File .m4b tidak ditemukan di server (HTTP 404)."
                else -> "Server mengembalikan HTTP ${cause.responseCode}."
            }
        }
        return error.localizedMessage ?: "Gagal memutar audio (${error.errorCodeName})."
    }

    private companion object {
        const val POSITION_POLL_INTERVAL_MS = 500L
        const val AUTO_SAVE_INTERVAL_MS = 5_000L
        const val PITCH_NORMAL = 1.0f
    }
}
