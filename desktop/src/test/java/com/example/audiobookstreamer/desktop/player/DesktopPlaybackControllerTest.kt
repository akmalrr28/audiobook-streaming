package com.example.audiobookstreamer.desktop.player

import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.storage.BookProgress
import com.example.audiobookstreamer.desktop.data.DesktopDatabase
import com.example.audiobookstreamer.desktop.data.SqliteChapterStore
import com.example.audiobookstreamer.desktop.data.SqliteProgressStore
import com.example.audiobookstreamer.desktop.streaming.DesktopBookCoverRepository
import com.example.audiobookstreamer.desktop.streaming.DesktopDiskRangeCache
import com.example.audiobookstreamer.desktop.streaming.LocalWebDavRangeProxy
import com.example.audiobookstreamer.player.lazymp4.LazyMp4HeaderCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopPlaybackControllerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeAudioEngine : DesktopAudioEngine {
        override val isAvailable: Boolean = true
        override val unavailableReason: String? = null
        private var listener: DesktopAudioEngineListener? = null

        var lastLoadedUrl: String? = null
        var lastStartMs: Long = -1L
        var lastSpeed: Float = 1.0f
        var lastSeekMs: Long = -1L
        var currentVolume: Int = 100
        var currentMuted: Boolean = false
        var emitPositionOnSeek: Boolean = true

        fun emitStalePosition(positionMs: Long) {
            listener?.onPositionChanged(positionMs)
        }

        override fun setListener(listener: DesktopAudioEngineListener?) {
            this.listener = listener
        }

        override fun load(url: String, startPositionMs: Long, speed: Float, playWhenReady: Boolean) {
            lastLoadedUrl = url
            lastStartMs = startPositionMs
            lastSpeed = speed
            listener?.onFileLoaded(600_000L)
            listener?.onPositionChanged(startPositionMs)
            listener?.onPlayingChanged(playWhenReady)
        }

        override fun play() { listener?.onPlayingChanged(true) }
        override fun pause() { listener?.onPlayingChanged(false) }
        override fun seekTo(positionMs: Long) {
            lastSeekMs = positionMs
            if (emitPositionOnSeek) {
                listener?.onPositionChanged(positionMs)
            }
        }
        override fun setSpeed(speed: Float) { lastSpeed = speed }
        override fun setVolume(volumePercent: Int) { currentVolume = volumePercent }
        override fun setMuted(muted: Boolean) { currentMuted = muted }
        override fun stop() { listener?.onPlayingChanged(false) }
        override fun close() = Unit
    }

    @Test
    fun `resumes synced position, applies pause rewind once, and clamps skips to chapter bounds`() = runBlocking {
        val db = DesktopDatabase(File(tempFolder.root, "ctrl.db"))
        val progressStore = SqliteProgressStore(db)
        val chapterStore = SqliteChapterStore(db)
        val settings = WebDavSettings(
            baseUrl = "https://dav.test/",
            username = "u",
            password = "p",
            pauseRewindSeconds = 4,
            skipBackSeconds = 15,
            skipForwardSeconds = 30
        )
        val book = WebDavItem("TestBook.mp3", "https://dav.test/TestBook.mp3", "TestBook.mp3", false, 1000L)

        progressStore.upsert(
            BookProgress(
                bookId = book.url,
                title = book.name,
                relativePath = book.relativePath,
                positionMs = 120_000L,
                durationMs = 600_000L,
                lastPlayedAt = 1_000L,
                playbackSpeed = 1.5f
            )
        )
        chapterStore.saveChapters(
            book.url,
            listOf(
                BookChapter(0, "Chapter 1", 0L, 100_000L),
                BookChapter(1, "Chapter 2", 100_000L, 200_000L),
                BookChapter(2, "Chapter 3", 200_000L, 600_000L)
            )
        )

        val diskCache = DesktopDiskRangeCache(File(tempFolder.root, "cache"), { settings })
        val headerCache = LazyMp4HeaderCache(File(tempFolder.root, "headers"))
        val coverRepo = DesktopBookCoverRepository(File(tempFolder.root, "covers"), diskCache, headerCache) { false }
        val proxy = LocalWebDavRangeProxy(diskCache)
        val fakeEngine = FakeAudioEngine()
        var syncPushCount = 0

        DesktopPlaybackController(
            engine = fakeEngine,
            proxy = proxy,
            diskCache = diskCache,
            headerCache = headerCache,
            progressStore = progressStore,
            chapterStore = chapterStore,
            coverRepository = coverRepo,
            settingsProvider = { settings },
            onSyncPushAfterSave = { syncPushCount++ }
        ).use { controller ->
            controller.openBook(book, playWhenReady = true)
            delay(150L)

            assertEquals(120_000L, fakeEngine.lastStartMs)
            assertEquals(1.5f, fakeEngine.lastSpeed, 0.001f)
            assertTrue(fakeEngine.lastLoadedUrl!!.startsWith("http://127.0.0.1:"))

            // Skip back 15s from 105s inside Chapter 2 (start=100s) -> clamps to 100s
            controller.seekTo(105_000L)
            controller.skipBackward()
            assertEquals(100_000L, fakeEngine.lastSeekMs)

            // Skip forward 30s from 185s inside Chapter 2 (next chapter=200s) -> snaps to 200s
            controller.seekTo(185_000L)
            controller.skipForward()
            assertEquals(200_000L, fakeEngine.lastSeekMs)

            // Pause applies 4s pause-rewind once and triggers sync push
            controller.seekTo(250_000L)
            controller.pause()
            delay(150L)
            assertEquals(246_000L, fakeEngine.lastSeekMs)
            assertEquals(246_000L, progressStore.getProgress(book.url)?.positionMs)
            assertTrue(syncPushCount >= 1)

            // Volume & mute
            controller.setVolume(70)
            assertEquals(70, fakeEngine.currentVolume)
            controller.toggleMute()
            assertTrue(fakeEngine.currentMuted)
        }
        proxy.close()
        db.close()
    }

    @Test
    fun `applies updated pauseRewindSeconds immediately and ignores stale pre-seek time-pos`() = runBlocking {
        val db = DesktopDatabase(File(tempFolder.root, "ctrl_live.db"))
        val progressStore = SqliteProgressStore(db)
        val chapterStore = SqliteChapterStore(db)
        var liveSettings = WebDavSettings(
            baseUrl = "https://dav.test/",
            username = "u",
            password = "p",
            pauseRewindSeconds = 3
        )
        val book = WebDavItem("LiveRewind.mp3", "https://dav.test/LiveRewind.mp3", "LiveRewind.mp3", false, 1000L)
        val diskCache = DesktopDiskRangeCache(File(tempFolder.root, "cache2"), { liveSettings })
        val headerCache = LazyMp4HeaderCache(File(tempFolder.root, "headers2"))
        val coverRepo = DesktopBookCoverRepository(File(tempFolder.root, "covers2"), diskCache, headerCache) { false }
        val proxy = LocalWebDavRangeProxy(diskCache)
        val fakeEngine = FakeAudioEngine()

        DesktopPlaybackController(
            engine = fakeEngine,
            proxy = proxy,
            diskCache = diskCache,
            headerCache = headerCache,
            progressStore = progressStore,
            chapterStore = chapterStore,
            coverRepository = coverRepo,
            settingsProvider = { liveSettings }
        ).use { controller ->
            controller.openBook(book, playWhenReady = true)
            delay(150L)

            // User changes pause rewind from 3s -> 10s mid-session
            liveSettings = liveSettings.copy(pauseRewindSeconds = 10)
            controller.seekTo(120_000L)

            // Simulate async seek where an older queued time-pos event arrives right after pause()
            fakeEngine.emitPositionOnSeek = false
            controller.pause()
            fakeEngine.emitStalePosition(120_000L)
            delay(150L)

            assertEquals(110_000L, fakeEngine.lastSeekMs)
            assertEquals(110_000L, controller.uiState.value.currentPositionMs)
            assertEquals(110_000L, progressStore.getProgress(book.url)?.positionMs)
        }
        proxy.close()
        db.close()
    }

    @Test
    fun `parses libmpv demuxer-cache-state seekable ranges accurately`() {
        val json = """{"seekable-ranges":[{"start":12.5,"end":195.25}]}"""
        val range = MpvAudioEngine.parseSeekableCacheRangeMs(json)
        assertEquals(12_500L to 195_250L, range)
        assertEquals(null, MpvAudioEngine.parseSeekableCacheRangeMs("""{"seekable-ranges":[]}"""))
    }
}
