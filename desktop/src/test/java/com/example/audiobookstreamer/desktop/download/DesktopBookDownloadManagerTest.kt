package com.example.audiobookstreamer.desktop.download

import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.desktop.data.DesktopAppPaths
import com.example.audiobookstreamer.desktop.streaming.FileByteRangeReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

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

    @Test
    fun autoDetectsManuallyCopiedAudiobookInConfiguredDownloadFolder() {
        val root = tempFolder.newFolder("app_data_scan")
        val customDir = tempFolder.newFolder("copied_audiobooks")
        val subDir = File(customDir, "SciFi").apply { mkdirs() }
        val payload = ByteArray(2048) { (it % 251).toByte() }
        val copiedFile = File(subDir, "Red Rising - 06 Light Bringer.m4b").apply {
            writeBytes(payload)
        }

        val paths = DesktopAppPaths(rootDir = root)
        val manager = DesktopBookDownloadManager(
            paths = paths,
            settingsProvider = { WebDavSettings() }
        )
        manager.setDownloadDirectory(customDir)

        val catalogBook = WebDavItem(
            name = "Red Rising - 06 Light Bringer.m4b",
            url = "https://app.koofr.net/dav/Koofr/SciFi/Red%20Rising%20-%2006%20Light%20Bringer.m4b",
            isDirectory = false,
            sizeBytes = payload.size.toLong(),
            relativePath = "SciFi/Red Rising - 06 Light Bringer.m4b",
            accountId = "primary",
            bookId = "primary::red-rising-06"
        )
        manager.rescanLocalDownloadsSync(listOf(catalogBook))

        val resolved = manager.resolveLocalFile(catalogBook.bookId)
        assertNotNull(resolved)
        assertEquals(copiedFile.absolutePath, resolved?.absolutePath)
        assertTrue(catalogBook.bookId in manager.downloadedBooks.value)
        manager.close()
    }
}
