package com.example.audiobookstreamer.core

/**
 * Lightweight platform-neutral logger for shared `:core` components.
 * Android wires this to `android.util.Log`; Desktop prints concise diagnostics to stderr.
 * Never log passwords, sensitive usernames, or Authorization headers.
 */
object CoreLogger {
    enum class Level { DEBUG, INFO, WARN, ERROR }

    @Volatile
    var sink: (level: Level, tag: String, message: String, throwable: Throwable?) -> Unit =
        { level, tag, message, throwable ->
            if (level == Level.WARN || level == Level.ERROR) {
                System.err.println("[${level.name}/$tag] $message")
                throwable?.let { System.err.println("  cause: ${it.javaClass.simpleName}: ${it.message}") }
            }
        }

    fun d(tag: String, message: String) = sink(Level.DEBUG, tag, message, null)
    fun i(tag: String, message: String) = sink(Level.INFO, tag, message, null)
    fun w(tag: String, message: String, throwable: Throwable? = null) = sink(Level.WARN, tag, message, throwable)
    fun e(tag: String, message: String, throwable: Throwable? = null) = sink(Level.ERROR, tag, message, throwable)
}
