package com.example.audiobookstreamer.data.library

/**
 * Domain model representing a user-created local collection and the set of book IDs inside it.
 */
data class BookCollection(
    val id: Long,
    val name: String,
    val bookIds: Set<String>
)
