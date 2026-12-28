package com.example.audiobookstreamer.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitHubReleaseUpdateCheckerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun semanticVersionParsesAndComparesCorrectly() {
        val v113 = SemanticVersion.parse("v1.1.3")
        val v120 = SemanticVersion.parse("1.2.0")
        val v1100 = SemanticVersion.parse("v1.10.0")
        val v200 = SemanticVersion.parse("2.0.0-beta.1")

        assertNotNull(v113)
        assertNotNull(v120)
        assertNotNull(v1100)
        assertNotNull(v200)

        assertTrue(v120!! > v113!!)
        assertTrue(v1100!! > v120)
        assertTrue(v200!! > v1100)
        assertEquals(0, SemanticVersion.parse("1.1.3")!!.compareTo(v113))
        assertNull(SemanticVersion.parse("invalid-tag"))
    }

    @Test
    fun parsesAndroidAndWindowsAssetsAndChecksumsFromGitHubReleaseJson() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "name": "Audiobook Streamer v1.2.0",
              "draft": false,
              "html_url": "https://github.com/akmalrr28/audiobook-streaming/releases/tag/v1.2.0",
              "published_at": "2026-12-28T07:00:00Z",
              "body": "## Download Installer\n- **Android (APK):** `app.apk`\n\n## What's Changed\n* Added Android 16 media notification buttons\n* Added in-app updater",
              "assets": [
                {
                  "name": "Audiobook-Streamer-v1.2.0-android.apk",
                  "browser_download_url": "https://example.com/v1.2.0/app.apk",
                  "size": 14176256
                },
                {
                  "name": "Audiobook-Streamer-v1.2.0-windows-x64.msi",
                  "browser_download_url": "https://example.com/v1.2.0/app.msi",
                  "size": 130023424
                },
                {
                  "name": "SHA256SUMS.txt",
                  "browser_download_url": "https://example.com/v1.2.0/SHA256SUMS.txt",
                  "size": 210
                }
              ]
            }
        """.trimIndent()

        val android = GitHubReleaseUpdateChecker.parseLatestReleaseJson(json, AppPlatform.ANDROID)
        assertNotNull(android)
        assertEquals("1.2.0", android!!.versionName)
        assertEquals("Audiobook-Streamer-v1.2.0-android.apk", android.assetName)
        assertEquals("https://example.com/v1.2.0/app.apk", android.assetDownloadUrl)
        assertEquals("https://example.com/v1.2.0/SHA256SUMS.txt", android.checksumsUrl)
        assertTrue(android.notes.contains("Added Android 16 media notification buttons"))

        val windows = GitHubReleaseUpdateChecker.parseLatestReleaseJson(json, AppPlatform.WINDOWS_X64)
        assertNotNull(windows)
        assertEquals("Audiobook-Streamer-v1.2.0-windows-x64.msi", windows!!.assetName)
        assertEquals(130023424L, windows.assetSizeBytes)
    }

    @Test
    fun sha256VerifierParsesSumsAndValidatesFiles() {
        val sampleFile = tempFolder.newFile("sample.apk").apply {
            writeText("audiobook-streamer-update-payload")
        }
        val expectedHash = Sha256Verifier.computeFileSha256Hex(sampleFile)
        val sumsText = """
            $expectedHash  Audiobook-Streamer-v1.2.0-android.apk
            0000000000000000000000000000000000000000000000000000000000000000 *other.msi
        """.trimIndent()

        val parsed = Sha256Verifier.parseChecksums(sumsText)
        assertEquals(expectedHash, parsed["Audiobook-Streamer-v1.2.0-android.apk"])
        assertEquals(
            "0000000000000000000000000000000000000000000000000000000000000000",
            parsed["other.msi"]
        )
        assertTrue(Sha256Verifier.verifyFile(sampleFile, expectedHash))
        assertFalse(
            Sha256Verifier.verifyFile(
                sampleFile,
                "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
            )
        )
    }
}
