package com.example.audiobookstreamer.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class FileSizeFormatterTest {

    @Test
    fun formatsBytesKilobytesMegabytesAndGigabytes() {
        assertEquals("", FileSizeFormatter.format(null))
        assertEquals("", FileSizeFormatter.format(-1L))
        assertEquals("512 B", FileSizeFormatter.format(512L))
        assertEquals("2.0 KB", FileSizeFormatter.format(2048L))
        assertEquals("471.9 MB", FileSizeFormatter.format(494802013L))
        assertEquals("1.50 GB", FileSizeFormatter.format((1.5 * 1024 * 1024 * 1024).toLong()))
    }
}
