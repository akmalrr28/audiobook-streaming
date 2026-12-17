package com.example.audiobookstreamer.desktop.data

import com.example.audiobookstreamer.core.CoreLogger
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight rotating diagnostic log writer (`%LOCALAPPDATA%\AudiobookStreamer\desktop.log`)
 * capturing playback cold-start timing, cache hits/misses, throughput, and libmpv diagnostics
 * without ever recording credentials or Authorization headers.
 */
class DesktopFileLogger(
    private val logFile: File,
    private val maxBytes: Long = 2L * 1024L * 1024L
) {
    private val lock = Any()
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun install() {
        CoreLogger.sink = { level, tag, message, throwable ->
            write(level, tag, message, throwable)
            if (level == CoreLogger.Level.WARN || level == CoreLogger.Level.ERROR) {
                System.err.println("[${level.name}/$tag] $message")
                throwable?.let { System.err.println("  cause: ${it.javaClass.simpleName}: ${it.message}") }
            }
        }
    }

    fun write(level: CoreLogger.Level, tag: String, message: String, throwable: Throwable? = null) {
        synchronized(lock) {
            runCatching {
                logFile.parentFile?.mkdirs()
                if (logFile.isFile && logFile.length() >= maxBytes) {
                    val backup = File(logFile.parentFile, "${logFile.name}.1")
                    if (backup.exists()) backup.delete()
                    logFile.renameTo(backup)
                }
                val ts = dateFormat.format(Date())
                FileOutputStream(logFile, true).use { fos ->
                    OutputStreamWriter(fos, Charsets.UTF_8).use { writer ->
                        writer.append(ts)
                            .append(" [")
                            .append(level.name)
                            .append('/')
                            .append(tag)
                            .append("] ")
                            .append(message)
                            .append('\n')
                        if (throwable != null) {
                            writer.append("    cause: ")
                                .append(throwable.javaClass.name)
                                .append(": ")
                                .append(throwable.message ?: "")
                                .append('\n')
                        }
                    }
                }
            }
        }
    }
}
