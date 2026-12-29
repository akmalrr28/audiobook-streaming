package com.example.audiobookstreamer.data.webdav

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavUploadClientTest {

    @Test
    fun parsesQuotaXmlAcrossNamespaces() {
        val koofrXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:propstat>
                  <D:prop>
                    <D:quota-used-bytes>2147483648</D:quota-used-bytes>
                    <D:quota-available-bytes>8589934592</D:quota-available-bytes>
                  </D:prop>
                </D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()

        val (used, avail) = WebDavUploadClient.parseQuotaXml(koofrXml)
        assertEquals(2_147_483_648L, used)
        assertEquals(8_589_934_592L, avail)

        val quota = WebDavStorageQuota("primary", used, avail)
        assertTrue(quota.hasSpaceFor(500_000_000L))
        assertFalse(quota.hasSpaceFor(9_000_000_000L))

        val (missingUsed, missingAvail) = WebDavUploadClient.parseQuotaXml("<multistatus/>")
        assertNull(missingUsed)
        assertNull(missingAvail)
    }

    @Test
    fun normalizesFoldersAndEncodesTargetUrlsSafely() {
        assertEquals("", WebDavUploadClient.normalizeRelativeFolder(" / "))
        assertEquals("Sci-Fi/Red Rising", WebDavUploadClient.normalizeRelativeFolder("/Sci-Fi\\Red Rising/"))
        assertEquals("Books", WebDavUploadClient.normalizeRelativeFolder("../Books/./"))

        val base = "https://app.koofr.net/dav/Koofr/".toHttpUrl()
        val url = WebDavUploadClient.buildTargetFileUrl(
            baseUrl = base,
            cleanFolder = "Sci-Fi/Red Rising",
            fileName = "06 Light Bringer.m4b"
        )
        assertEquals(
            "https://app.koofr.net/dav/Koofr/Sci-Fi/Red%20Rising/06%20Light%20Bringer.m4b",
            url.toString()
        )
    }
}
