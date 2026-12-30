package com.example.audiobookstreamer.desktop.os

import com.sun.jna.Native
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import java.io.File

/**
 * JNA binding to `audiobook_smtc.dll`, our lightweight WinRT COM bridge for Windows 10/11
 * System Media Transport Controls (Volume OSD flyout, Quick Settings media card, lock screen,
 * and Bluetooth/keyboard hardware media keys).
 */
@Suppress("FunctionName")
interface WindowsSmtcLibrary : StdCallLibrary {

    interface ButtonCallback : StdCallLibrary.StdCallCallback {
        fun invoke(buttonId: Int)
    }

    interface SeekCallback : StdCallLibrary.StdCallCallback {
        fun invoke(positionMs: Long)
    }

    fun smtc_init(onButton: ButtonCallback?, onSeek: SeekCallback?): Int
    fun smtc_set_enabled(enabled: Int)
    fun smtc_set_playback_status(status: Int)
    fun smtc_set_controls(
        canPlay: Int,
        canPause: Int,
        canStop: Int,
        canPrevious: Int,
        canNext: Int,
        canRewind: Int,
        canFastForward: Int
    )
    fun smtc_update_metadata(
        title: WString,
        artist: WString,
        albumTitle: WString,
        thumbnailPath: WString
    )
    fun smtc_update_timeline(startMs: Long, endMs: Long, positionMs: Long)
    fun smtc_clear()
    fun smtc_shutdown()

    companion object {
        const val STATUS_CLOSED = 0
        const val STATUS_CHANGING = 1
        const val STATUS_STOPPED = 2
        const val STATUS_PLAYING = 3
        const val STATUS_PAUSED = 4

        const val BUTTON_PLAY = 0
        const val BUTTON_PAUSE = 1
        const val BUTTON_STOP = 2
        const val BUTTON_FAST_FORWARD = 4
        const val BUTTON_REWIND = 5
        const val BUTTON_NEXT = 6
        const val BUTTON_PREVIOUS = 7

        fun load(): Result<WindowsSmtcLibrary> = runCatching {
            val candidates = buildList {
                System.getProperty("compose.application.resources.dir")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { dir ->
                        add(File(dir, "audiobook_smtc.dll"))
                        add(File(File(dir, "windows-x64"), "audiobook_smtc.dll"))
                    }
                System.getenv("AUDIOBOOK_SMTC_PATH")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { path ->
                        val f = File(path)
                        add(if (f.isDirectory) File(f, "audiobook_smtc.dll") else f)
                    }
                val cwd = File(System.getProperty("user.dir") ?: ".")
                add(File(cwd, "desktop/native/windows-x64/audiobook_smtc.dll"))
                add(File(cwd, "desktop/native/common/audiobook_smtc.dll"))
                add(File(cwd, "native/windows-x64/audiobook_smtc.dll"))
                add(File(cwd, "audiobook_smtc.dll"))
            }

            for (file in candidates) {
                if (file.isFile) {
                    return@runCatching Native.load(file.absolutePath, WindowsSmtcLibrary::class.java)
                }
            }
            Native.load("audiobook_smtc", WindowsSmtcLibrary::class.java)
        }
    }
}
