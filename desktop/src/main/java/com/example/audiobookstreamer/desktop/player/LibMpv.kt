package com.example.audiobookstreamer.desktop.player

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.io.File

/**
 * Minimal JNA binding to `libmpv-2.dll` (client API v2) for lightweight audio-only streaming.
 */
@Suppress("FunctionName", "unused")
interface LibMpv : Library {

    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_wakeup(ctx: Pointer)

    fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_free(data: Pointer)

    fun mpv_observe_property(ctx: Pointer, replyUserData: Long, name: String, format: Int): Int
    fun mpv_request_log_messages(ctx: Pointer, minLevel: String): Int
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_command_async(ctx: Pointer, replyUserData: Long, args: Array<String?>): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): MpvEvent?

    @Structure.FieldOrder("event_id", "error", "reply_userdata", "data")
    open class MpvEvent : Structure() {
        @JvmField var event_id: Int = 0
        @JvmField var error: Int = 0
        @JvmField var reply_userdata: Long = 0L
        @JvmField var data: Pointer? = null
    }

    @Structure.FieldOrder("name", "format", "data")
    open class MpvEventProperty(p: Pointer) : Structure(p) {
        @JvmField var name: String? = null
        @JvmField var format: Int = 0
        @JvmField var data: Pointer? = null

        init {
            read()
        }
    }

    @Structure.FieldOrder("reason", "error")
    open class MpvEventEndFile(p: Pointer) : Structure(p) {
        @JvmField var reason: Int = 0
        @JvmField var error: Int = 0

        init {
            read()
        }
    }

    @Structure.FieldOrder("prefix", "level", "text", "log_level")
    open class MpvEventLogMessage(p: Pointer) : Structure(p) {
        @JvmField var prefix: String? = null
        @JvmField var level: String? = null
        @JvmField var text: String? = null
        @JvmField var log_level: Int = 0

        init {
            read()
        }
    }

    companion object {
        const val MPV_FORMAT_NONE = 0
        const val MPV_FORMAT_STRING = 1
        const val MPV_FORMAT_FLAG = 3
        const val MPV_FORMAT_INT64 = 4
        const val MPV_FORMAT_DOUBLE = 5

        const val MPV_EVENT_NONE = 0
        const val MPV_EVENT_SHUTDOWN = 1
        const val MPV_EVENT_LOG_MESSAGE = 2
        const val MPV_EVENT_START_FILE = 6
        const val MPV_EVENT_END_FILE = 7
        const val MPV_EVENT_FILE_LOADED = 8
        const val MPV_EVENT_SEEK = 20
        const val MPV_EVENT_PLAYBACK_RESTART = 21
        const val MPV_EVENT_PROPERTY_CHANGE = 22

        const val MPV_END_FILE_REASON_EOF = 0
        const val MPV_END_FILE_REASON_STOP = 2
        const val MPV_END_FILE_REASON_QUIT = 3
        const val MPV_END_FILE_REASON_ERROR = 4

        /**
         * Locates and loads `libmpv-2.dll` from bundled Compose resources, explicit `LIBMPV_PATH`,
         * local dev `desktop/native/` folders, or the system PATH.
         */
        fun load(): Result<LibMpv> = runCatching {
            val candidates = buildList {
                System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let { dir ->
                    add(File(dir, "libmpv-2.dll"))
                    add(File(File(dir, "windows-x64"), "libmpv-2.dll"))
                }
                System.getenv("LIBMPV_PATH")?.takeIf { it.isNotBlank() }?.let { path ->
                    val f = File(path)
                    add(if (f.isDirectory) File(f, "libmpv-2.dll") else f)
                }
                val cwd = File(System.getProperty("user.dir") ?: ".")
                add(File(cwd, "desktop/native/windows-x64/libmpv-2.dll"))
                add(File(cwd, "desktop/native/common/libmpv-2.dll"))
                add(File(cwd, "desktop/native/win-x64/libmpv-2.dll"))
                add(File(cwd, "native/windows-x64/libmpv-2.dll"))
                add(File(cwd, "native/common/libmpv-2.dll"))
                add(File(cwd, "libmpv-2.dll"))
            }

            for (file in candidates) {
                if (file.isFile) {
                    return@runCatching Native.load(file.absolutePath, LibMpv::class.java)
                }
            }

            val names = listOf("libmpv-2", "mpv-2", "libmpv", "mpv")
            var lastErr: Throwable? = null
            for (name in names) {
                try {
                    return@runCatching Native.load(name, LibMpv::class.java)
                } catch (t: Throwable) {
                    lastErr = t
                }
            }
            throw IllegalStateException(
                "libmpv-2.dll was not found. Place libmpv-2.dll in desktop/native/windows-x64/ or set LIBMPV_PATH.",
                lastErr
            )
        }
    }
}
