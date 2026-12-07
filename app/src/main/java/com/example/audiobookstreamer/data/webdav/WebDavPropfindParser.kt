package com.example.audiobookstreamer.data.webdav

import com.example.audiobookstreamer.data.model.SupportedAudioFormats
import com.example.audiobookstreamer.data.model.WebDavItem
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Parses a WebDAV 207 Multi-Status PROPFIND (Depth: 1) XML response into sorted [WebDavItem] entries.
 * Filters out the queried folder itself and keeps only subdirectories and .m4b files.
 */
object WebDavPropfindParser {

    fun parse(
        xmlStream: InputStream,
        requestUrl: HttpUrl,
        baseUrl: HttpUrl
    ): List<WebDavItem> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // Disable external entities for XML safety.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val document = factory.newDocumentBuilder().parse(xmlStream)
        val root = document.documentElement ?: return emptyList()

        val normalizedRequestSegments = requestUrl.pathSegments.filter { it.isNotEmpty() }
        val items = mutableListOf<WebDavItem>()

        val responseNodes = childElements(root, "response")
        for (responseEl in responseNodes) {
            val rawHref = childElements(responseEl, "href")
                .firstOrNull()
                ?.textContent
                ?.trim()
                .orEmpty()
            if (rawHref.isEmpty()) continue

            val resolvedUrl = resolveHref(requestUrl, rawHref) ?: continue
            val itemSegments = resolvedUrl.pathSegments.filter { it.isNotEmpty() }

            // Depth: 1 includes the requested directory itself; skip self entry.
            if (itemSegments == normalizedRequestSegments) continue

            val prop = findBestPropElement(responseEl)
            val isDirectory = prop?.let { hasCollectionResourceType(it) } ?: rawHref.endsWith("/")
            val displayName = prop?.let { childText(it, "displayname") }
                ?.takeIf { it.isNotBlank() }
                ?: itemSegments.lastOrNull()
                ?: continue

            if (!isDirectory && !SupportedAudioFormats.isSupportedAudioFile(displayName)) {
                continue
            }

            val sizeBytes = if (isDirectory) {
                null
            } else {
                prop?.let { childText(it, "getcontentlength") }?.toLongOrNull()
            }

            val finalUrl = if (isDirectory) {
                WebDavUrlResolver.normalizeDirectoryUrl(resolvedUrl.toString()) ?: resolvedUrl
            } else {
                resolvedUrl
            }

            items.add(
                WebDavItem(
                    name = displayName,
                    url = finalUrl.toString(),
                    relativePath = WebDavUrlResolver.computeRelativePath(baseUrl, finalUrl),
                    isDirectory = isDirectory,
                    sizeBytes = sizeBytes
                )
            )
        }

        return items.sortedWith(
            compareByDescending<WebDavItem> { it.isDirectory }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        )
    }

    private fun resolveHref(requestUrl: HttpUrl, rawHref: String): HttpUrl? {
        return if (rawHref.startsWith("http://", ignoreCase = true) ||
            rawHref.startsWith("https://", ignoreCase = true)
        ) {
            rawHref.toHttpUrlOrNull()
        } else {
            requestUrl.resolve(rawHref)
        }
    }

    private fun findBestPropElement(responseEl: Element): Element? {
        val propstats = childElements(responseEl, "propstat")
        if (propstats.isEmpty()) return null

        val okPropstat = propstats.firstOrNull { propstat ->
            val status = childText(propstat, "status").orEmpty()
            status.contains(" 200 ")
        } ?: propstats.firstOrNull()

        return okPropstat?.let { childElements(it, "prop").firstOrNull() }
    }

    private fun hasCollectionResourceType(propEl: Element): Boolean {
        val resourceType = childElements(propEl, "resourcetype").firstOrNull() ?: return false
        return childElements(resourceType, "collection").isNotEmpty()
    }

    private fun childText(parent: Element, localName: String): String? {
        return childElements(parent, localName).firstOrNull()?.textContent?.trim()
    }

    private fun childElements(parent: Element, targetLocalName: String): List<Element> {
        val result = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val el = node as Element
                val name = el.localName ?: el.nodeName.substringAfter(':')
                if (name.equals(targetLocalName, ignoreCase = true)) {
                    result.add(el)
                }
            }
        }
        return result
    }
}
