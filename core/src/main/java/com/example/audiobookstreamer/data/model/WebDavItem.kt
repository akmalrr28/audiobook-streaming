package com.example.audiobookstreamer.data.model

/**
 * Represents a directory or .m4b audiobook entry returned by WebDAV PROPFIND.
 */
data class WebDavItem(
    val name: String,
    val url: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long? = null
)
