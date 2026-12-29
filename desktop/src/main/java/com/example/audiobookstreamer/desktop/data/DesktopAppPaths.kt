package com.example.audiobookstreamer.desktop.data

import java.io.File

/**
 * Resolves per-user Windows storage directories under `%LOCALAPPDATA%\AudiobookStreamer\`
 * (or `~/.local/share/AudiobookStreamer` on non-Windows hosts).
 */
class DesktopAppPaths(
    val rootDir: File = defaultRootDir()
) {
    val databaseFile: File get() = File(rootDir, "audiobook_streamer.db")
    val settingsFile: File get() = File(rootDir, "settings.json")
    val windowStateFile: File get() = File(rootDir, "window_state.json")
    val logFile: File get() = File(rootDir, "desktop.log")
    val audioCacheDir: File get() = File(File(rootDir, "cache"), "audio")
    val mp4HeadersDir: File get() = File(rootDir, "mp4_headers")
    val bookCoversDir: File get() = File(rootDir, "book_covers")
    val updatesDir: File get() = File(rootDir, "updates")
    val updateMetaFile: File get() = File(rootDir, "update_meta.json")
    val downloadedBooksIndexFile: File get() = File(rootDir, "downloaded_books.json")
    val downloadConfigFile: File get() = File(rootDir, "download_config.json")
    val defaultDownloadsDir: File get() = defaultUserDownloadsDir(rootDir)

    fun ensureDirectories() {
        rootDir.mkdirs()
        audioCacheDir.mkdirs()
        mp4HeadersDir.mkdirs()
        bookCoversDir.mkdirs()
        updatesDir.mkdirs()
    }

    companion object {
        fun defaultRootDir(): File {
            val localAppData = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            if (localAppData != null) {
                return File(localAppData, "AudiobookStreamer")
            }
            val userHome = System.getProperty("user.home") ?: "."
            return File(File(userHome, ".local/share"), "AudiobookStreamer")
        }

        fun defaultUserDownloadsDir(fallbackRootDir: File): File {
            val userHome = System.getProperty("user.home")?.takeIf { it.isNotBlank() }
            if (userHome != null) {
                val musicDir = File(userHome, "Music")
                if (musicDir.isDirectory) {
                    return File(musicDir, "Audiobook Streamer")
                }
                val downloadsDir = File(userHome, "Downloads")
                if (downloadsDir.isDirectory) {
                    return File(downloadsDir, "Audiobook Streamer")
                }
            }
            return File(fallbackRootDir, "downloads")
        }
    }
}
