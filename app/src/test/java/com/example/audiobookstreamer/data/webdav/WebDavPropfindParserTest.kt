package com.example.audiobookstreamer.data.webdav

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavPropfindParserTest {

    private val baseUrl = "https://app.koofr.net/dav/Koofr/".toHttpUrl()

    @Test
    fun parsesDirectoriesAndM4bFilesWhileHidingOtherExtensions() {
        val requestUrl = "https://app.koofr.net/dav/Koofr/Audiobook/".toHttpUrl()
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/dav/Koofr/Audiobook/</D:href>
                <D:propstat>
                  <D:prop>
                    <D:resourcetype><D:collection/></D:resourcetype>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Koofr/Audiobook/Zebra%20Book.M4B</D:href>
                <D:propstat>
                  <D:prop>
                    <D:displayname>Zebra Book.M4B</D:displayname>
                    <D:resourcetype/>
                    <D:getcontentlength>104857600</D:getcontentlength>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Koofr/Audiobook/Zebra%20Book.chapters.json</D:href>
                <D:propstat>
                  <D:prop>
                    <D:resourcetype/>
                    <D:getcontentlength>2048</D:getcontentlength>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Koofr/Audiobook/cover.jpg</D:href>
                <D:propstat>
                  <D:prop>
                    <D:resourcetype/>
                    <D:getcontentlength>50000</D:getcontentlength>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Koofr/Audiobook/Fantasy%20Series/</D:href>
                <D:propstat>
                  <D:prop>
                    <D:displayname>Fantasy Series</D:displayname>
                    <D:resourcetype><D:collection/></D:resourcetype>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Koofr/Audiobook/Assassin's%20Apprentice%20(Paul%20Boehmer).m4b</D:href>
                <D:propstat>
                  <D:prop>
                    <D:resourcetype/>
                    <D:getcontentlength>494802013</D:getcontentlength>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()

        val items = WebDavPropfindParser.parse(xml.byteInputStream(), requestUrl, baseUrl)

        assertEquals(3, items.size)

        // Folders sorted first
        assertTrue(items[0].isDirectory)
        assertEquals("Fantasy Series", items[0].name)
        assertEquals("https://app.koofr.net/dav/Koofr/Audiobook/Fantasy%20Series/", items[0].url)
        assertEquals("Audiobook/Fantasy Series", items[0].relativePath)
        assertNull(items[0].sizeBytes)

        // Then .m4b files sorted alphabetically
        assertEquals("Assassin's Apprentice (Paul Boehmer).m4b", items[1].name)
        assertEquals(494802013L, items[1].sizeBytes)
        assertEquals("Audiobook/Assassin's Apprentice (Paul Boehmer).m4b", items[1].relativePath)

        assertEquals("Zebra Book.M4B", items[2].name)
        assertEquals(104857600L, items[2].sizeBytes)
    }

    @Test
    fun parsesDefaultNamespaceAndMultiplePropstats() {
        val requestUrl = "https://app.koofr.net/dav/Koofr/".toHttpUrl()
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <multistatus xmlns="DAV:">
              <response>
                <href>/dav/Koofr</href>
                <propstat>
                  <prop><resourcetype><collection/></resourcetype></prop>
                  <status>HTTP/1.1 200 OK</status>
                </propstat>
              </response>
              <response>
                <href>/dav/Koofr/SciFi</href>
                <propstat>
                  <prop><displayname/></prop>
                  <status>HTTP/1.1 404 Not Found</status>
                </propstat>
                <propstat>
                  <prop><resourcetype><collection/></resourcetype></prop>
                  <status>HTTP/1.1 200 OK</status>
                </propstat>
              </response>
            </multistatus>
        """.trimIndent()

        val items = WebDavPropfindParser.parse(xml.byteInputStream(), requestUrl, baseUrl)

        assertEquals(1, items.size)
        assertTrue(items[0].isDirectory)
        assertEquals("SciFi", items[0].name)
        assertEquals("https://app.koofr.net/dav/Koofr/SciFi/", items[0].url)
    }

    @Test
    fun parsesM4aMp4AndMp3FilesWhileSkippingUnsupportedFormats() {
        val requestUrl = "https://app.koofr.net/dav/Koofr/Normal%20People/".toHttpUrl()
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/dav/Koofr/Normal%20People/</D:href>
                <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Koofr/Normal%20People/Normal%20People-Cover.jpg</D:href>
                <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>126657</D:getcontentlength></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Koofr/Normal%20People/Normal%20People-Part01.mp3</D:href>
                <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>35268816</D:getcontentlength></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Koofr/Normal%20People/Bonus%20Essay.M4A</D:href>
                <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>12345678</D:getcontentlength></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Koofr/Normal%20People/Interview.mp4</D:href>
                <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>8765432</D:getcontentlength></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Koofr/Normal%20People/Ignored.flac</D:href>
                <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>50000000</D:getcontentlength></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()

        val items = WebDavPropfindParser.parse(xml.byteInputStream(), requestUrl, baseUrl)

        assertEquals(listOf("Bonus Essay.M4A", "Interview.mp4", "Normal People-Part01.mp3"), items.map { it.name })
    }
}
