package com.example.audiobookstreamer.desktop.download

import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.desktop.data.DesktopAppPaths
import com.example.audiobookstreamer.desktop.streaming.FileByteRangeReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopBookDownloadManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun customDownloadDirectoryPersistsAndResetsToDefault() {
        val root = tempFolder.newFolder("app_data")
        val customDir = tempFolder.newFolder("my_audiobooks")
        val paths = DesktopAppPaths(rootDir = root)

        val manager1 = DesktopBookDownloadManager(
            paths = paths,
            settingsProvider = { WebDavSettings() }
        )
        assertFalse(manager1.hasCustomDirectory.value)
        assertEquals(paths.defaultDownloadsDir.absolutePath, manager1.downloadDirectory.value.absolutePath)

        manager1.setDownloadDirectory(customDir)
        assertTrue(manager1.hasCustomDirectory.value)
        assertEquals(customDir.absolutePath, manager1.downloadDirectory.value.absolutePath)
        manager1.close()

        val manager2 = DesktopBookDownloadManager(
            paths = paths,
            settingsProvider = { WebDavSettings() }
        )
        assertTrue(manager2.hasCustomDirectory.value)
        assertEquals(customDir.absolutePath, manager2.downloadDirectory.value.absolutePath)

        manager2.setDownloadDirectory(null)
        assertFalse(manager2.hasCustomDirectory.value)
        assertEquals(paths.defaultDownloadsDir.absolutePath, manager2.downloadDirectory.value.absolutePath)
        manager2.close()
    }

    @Test
    fun fileByteRangeReaderReadsExactBoundedSlices() {
        val sample = tempFolder.newFile("book.m4b").apply {
            writeBytes("0123456789ABCDEF".toByteArray(Charsets.US_ASCII))
        }
        FileByteRangeReader(sample).use { reader ->
            assertEquals(16L, reader.totalLength)
            assertArrayEquals("4567".toByteArray(Charsets.US_ASCII), reader.readRange(4L, 4))
            assertArrayEquals("EF".toByteArray(Charsets.US_ASCII), reader.readRange(14L, 10))
            assertEquals(0, reader.readRange(16L, 4).size)
        }
    }
}
