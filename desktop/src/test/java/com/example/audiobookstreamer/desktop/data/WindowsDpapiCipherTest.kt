package com.example.audiobookstreamer.desktop.data

import com.example.audiobookstreamer.ui.theme.AppTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WindowsDpapiCipherTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `dpapi encrypts and decrypts password without storing plaintext in settings json`() = runBlocking {
        assumeTrue(System.getProperty("os.name").lowercase().contains("win"))

        val cipher = WindowsDpapiCipher()
        val secret = "s3cr3t-app-password-!@#"
        val encrypted = cipher.encrypt(secret)
        assertNotEquals(secret, encrypted)
        assertTrue(encrypted.startsWith("dpapi:v1:"))
        assertEquals(secret, cipher.decrypt(encrypted))

        val settingsFile = File(tempFolder.root, "settings.json")
        val repo = DesktopSettingsRepository(settingsFile, cipher)
        repo.saveWebDavSettings("https://app.koofr.net/dav/Koofr/", "reader@example.com", secret)
        repo.saveAppTheme(AppTheme.MIDNIGHT_AMBER)
        repo.saveMaxCacheSizeMb(180)
        repo.saveProgressSyncEnabled(false)

        val rawJson = settingsFile.readText(Charsets.UTF_8)
        assertFalse("Plaintext password must never appear on disk", rawJson.contains(secret))

        val reloaded = DesktopSettingsRepository(settingsFile, cipher).currentSettings()
        assertEquals("https://app.koofr.net/dav/Koofr/", reloaded.baseUrl)
        assertEquals("reader@example.com", reloaded.username)
        assertEquals(secret, reloaded.password)
        assertEquals(AppTheme.MIDNIGHT_AMBER, reloaded.appTheme)
        assertEquals(180, reloaded.maxCacheSizeMb)
        assertFalse(reloaded.progressSyncEnabled)
    }
}
