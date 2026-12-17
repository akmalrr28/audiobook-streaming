package com.example.audiobookstreamer.desktop.os

import com.example.audiobookstreamer.core.CoreLogger
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinUser
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Registers Windows global hardware media keys (keyboard & Bluetooth headset Play/Pause,
 * Next Track, Previous Track, Stop) using Win32 `RegisterHotKey` on a dedicated daemon message
 * loop thread so controls keep working even when minimized to the System Tray.
 */
class WindowsMediaKeyBridge(
    private val onPlayPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onStop: () -> Unit
) : Closeable {

    private val running = AtomicBoolean(false)
    @Volatile private var nativeThreadId: Int = 0
    private var thread: Thread? = null

    fun start() {
        if (!System.getProperty("os.name").lowercase().contains("win")) return
        if (!running.compareAndSet(false, true)) return

        thread = Thread({
            val user32 = User32.INSTANCE
            nativeThreadId = Kernel32.INSTANCE.GetCurrentThreadId()

            val registered = mutableListOf<Int>()
            fun tryRegister(id: Int, vk: Int) {
                if (user32.RegisterHotKey(null, id, 0, vk)) {
                    registered.add(id)
                }
            }

            try {
                tryRegister(ID_PLAY_PAUSE, VK_MEDIA_PLAY_PAUSE)
                tryRegister(ID_NEXT, VK_MEDIA_NEXT_TRACK)
                tryRegister(ID_PREV, VK_MEDIA_PREV_TRACK)
                tryRegister(ID_STOP, VK_MEDIA_STOP)

                if (registered.isEmpty()) {
                    CoreLogger.w(TAG, "No Windows media hotkeys could be registered (already claimed by another app).")
                    return@Thread
                }

                val msg = WinUser.MSG()
                while (running.get() && user32.GetMessage(msg, null, 0, 0) > 0) {
                    if (msg.message == WinUser.WM_HOTKEY) {
                        when (msg.wParam.toInt()) {
                            ID_PLAY_PAUSE -> runCatching { onPlayPause() }
                            ID_NEXT -> runCatching { onNext() }
                            ID_PREV -> runCatching { onPrevious() }
                            ID_STOP -> runCatching { onStop() }
                        }
                    }
                }
            } catch (t: Throwable) {
                CoreLogger.w(TAG, "Windows media key loop stopped: ${t.message}")
            } finally {
                registered.forEach { id -> runCatching { user32.UnregisterHotKey(null, id) } }
            }
        }, "windows-media-keys").apply {
            isDaemon = true
            start()
        }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        val tid = nativeThreadId
        if (tid != 0) {
            runCatching {
                User32.INSTANCE.PostThreadMessage(tid, WinUser.WM_QUIT, WPARAM(0), LPARAM(0))
            }
        }
        runCatching { thread?.join(500L) }
    }

    private companion object {
        const val TAG = "WindowsMediaKeys"
        const val ID_PLAY_PAUSE = 1001
        const val ID_NEXT = 1002
        const val ID_PREV = 1003
        const val ID_STOP = 1004

        const val VK_MEDIA_NEXT_TRACK = 0xB0
        const val VK_MEDIA_PREV_TRACK = 0xB1
        const val VK_MEDIA_STOP = 0xB2
        const val VK_MEDIA_PLAY_PAUSE = 0xB3
    }
}
