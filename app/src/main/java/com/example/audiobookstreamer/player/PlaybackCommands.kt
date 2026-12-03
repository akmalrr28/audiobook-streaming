package com.example.audiobookstreamer.player

import android.os.Bundle
import androidx.media3.session.SessionCommand

/**
 * Custom MediaSession commands exchanged between UI [MediaController] and [AudiobookPlaybackService].
 */
object PlaybackCommands {
    const val ACTION_LOAD_BOOK = "com.example.audiobookstreamer.action.LOAD_BOOK"
    const val ACTION_PREVIOUS_CHAPTER = "com.example.audiobookstreamer.action.PREVIOUS_CHAPTER"
    const val ACTION_NEXT_CHAPTER = "com.example.audiobookstreamer.action.NEXT_CHAPTER"
    const val ACTION_PERSIST_PROGRESS = "com.example.audiobookstreamer.action.PERSIST_PROGRESS"
    const val ACTION_CLEAR_CACHE = "com.example.audiobookstreamer.action.CLEAR_CACHE"
    const val ACTION_STOP_PLAYBACK = "com.example.audiobookstreamer.action.STOP_PLAYBACK"

    const val EXTRA_FILE_PATH = "extra_file_path"
    const val EXTRA_DISPLAY_NAME = "extra_display_name"
    const val EXTRA_RELATIVE_PATH = "extra_relative_path"

    val COMMAND_LOAD_BOOK = SessionCommand(ACTION_LOAD_BOOK, Bundle.EMPTY)
    val COMMAND_PREVIOUS_CHAPTER = SessionCommand(ACTION_PREVIOUS_CHAPTER, Bundle.EMPTY)
    val COMMAND_NEXT_CHAPTER = SessionCommand(ACTION_NEXT_CHAPTER, Bundle.EMPTY)
    val COMMAND_PERSIST_PROGRESS = SessionCommand(ACTION_PERSIST_PROGRESS, Bundle.EMPTY)
    val COMMAND_CLEAR_CACHE = SessionCommand(ACTION_CLEAR_CACHE, Bundle.EMPTY)
    val COMMAND_STOP_PLAYBACK = SessionCommand(ACTION_STOP_PLAYBACK, Bundle.EMPTY)

    val ALL_CUSTOM_COMMANDS: List<SessionCommand> = listOf(
        COMMAND_LOAD_BOOK,
        COMMAND_PREVIOUS_CHAPTER,
        COMMAND_NEXT_CHAPTER,
        COMMAND_PERSIST_PROGRESS,
        COMMAND_CLEAR_CACHE,
        COMMAND_STOP_PLAYBACK
    )

    fun buildLoadBookArgs(
        filePath: String,
        displayName: String? = null,
        relativePath: String? = null
    ): Bundle = Bundle().apply {
        putString(EXTRA_FILE_PATH, filePath)
        if (!displayName.isNullOrBlank()) putString(EXTRA_DISPLAY_NAME, displayName)
        if (!relativePath.isNullOrBlank()) putString(EXTRA_RELATIVE_PATH, relativePath)
    }
}
