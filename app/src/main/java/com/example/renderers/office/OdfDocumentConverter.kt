package com.example.renderers.office

import android.util.Base64
import com.example.core.security.HtmlSanitizer
import com.example.core.security.SafeZipInspector
import com.example.core.security.SecureXmlFactory
import com.example.core.security.SecurityLimits
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Pure-Kotlin offline converter for OpenDocument Text (.odt) and OpenDocument Presentation (.odp).
 * - Rejects encrypted ODF containers cleanly.
 * - Bounds archive entries, XML node count, and embedded raster image sizes.
 * - Sanitizes all generated HTML via [HtmlSanitizer].
 */
object OdfDocumentConverter {
    private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024L
    private const val MAX_TOTAL_IMAGE_BYTES = 10L * 1024 * 1024L

    private fun verifyNotEncrypted(zipFile: ZipFile) {
        val manifestEntry = zipFile.getEntry("META-INF/manifest.xml") ?: return
        if (manifestEntry.size > 1024 * 1024L) return
        val manifestText = runCatching {
            SafeZipInspector.readEntryBytesBounded(zipFile, "META-INF/manifest.xml", 512 * 1024L)
                .toString(Charsets.UTF_8)
        }.getOrDefault("")
        if (manifestText.contains("encryption-data", ignoreCase = true)) {
            throw IOException("Encrypted OpenDocument files are not supported.")
        }
    }

    fun odtToSanitizedHtml(zipFile: ZipFile, darkTheme: Boolean): String {
        SafeZipInspector.validateArchiveBounds(zipFile)
        verifyNotEncrypted(zipFile)
        if (zipFile.getEntry("content.xml") == null) {
            throw IOException("Missing content.xml in ODT package.")
        }

        val contentBytes = SafeZipInspector.readEntryBytesBounded(zipFile, "content.xml")
        val rawHtml = renderOdtContentXml(zipFile, contentBytes)
        return HtmlSanitizer.sanitizeToOfflineDocument(rawHtml, darkTheme)
    }

    fun odpToSanitizedSlidesHtml(zipFile: ZipFile, darkTheme: Boolean): List<String> {
        SafeZipInspector.validateArchiveBounds(zipFile)
        verifyNotEncrypted(zipFile)
        if (zipFile.getEntry("content.xml") == null) {
            throw IOException("Missing content.xml in ODP package.")
        }

        val contentBytes = SafeZipInspector.readEntryBytesBounded(zipFile, "content.xml")
        val rawSlides = renderOdpContentXml(zipFile, contentBytes)
        return rawSlides.map { slideRawHtml ->
            HtmlSanitizer.sanitizeToOfflineDocument(slideRawHtml, darkTheme)
        }
    }

    private fun renderOdtContentXml(zipFile: ZipFile, contentBytes: ByteArray): String {
        val parser = SecureXmlFactory.createPullParser()
        parser.setInput(ByteArrayInputStream(contentBytes), "UTF-8")

        val out = StringBuilder()
        var inBodyText = false
        var listDepth = 0
        var inTable = false
        var inRow = false
        var inCell = false
        var inParagraphTag: String? = null
        var remainingImageBudget = MAX_TOTAL_IMAGE_BYTES

        var nodes = 0
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && nodes++ < SecurityLimits.MAX_XML_NODES) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val local = parser.name?.substringAfter(':') ?: ""
                    when (local) {
                        "text" -> if (parser.depth <= 3) inBodyText = true
                        "list" -> if (inBodyText) {
                            listDepth++
                            out.append("<ul>")
                        }
                        "list-item" -> if (inBodyText && listDepth > 0) {
                            out.append("<li>")
                        }
                        "table" -> if (inBodyText) {
                            inTable = true
                            out.append("<table><tbody>")
                        }
                        "table-row" -> if (inBodyText && inTable) {
                            inRow = true
                            out.append("<tr>")
                        }
                        "table-cell" -> if (inBodyText && inRow) {
                            inCell = true
                            out.append("<td>")
                        }
                        "h" -> if (inBodyText) {
                            val level = (findAttr(parser, "outline-level")?.toIntOrNull() ?: 2).coerceIn(1, 4)
                            val tag = "h$level"
                            inParagraphTag = tag
                            out.append("<").append(tag).append(">")
                        }
                        "p" -> if (inBodyText) {
                            inParagraphTag = "p"
                            out.append("<p>")
                        }
                        "line-break" -> if (inParagraphTag != null) out.append("<br/>")
                        "s" -> if (inParagraphTag != null) {
                            val count = (findAttr(parser, "c")?.toIntOrNull() ?: 1).coerceIn(1, 24)
                            repeat(count) { out.append(' ') }
                        }
                        "tab" -> if (inParagraphTag != null) out.append("    ")
                        "image" -> if (inBodyText) {
                            val href = findAttr(parser, "href")
                            val imgTag = buildEmbeddedImageTag(zipFile, href, remainingImageBudget) { consumed ->
                                remainingImageBudget = (remainingImageBudget - consumed).coerceAtLeast(0L)
                            }
                            if (imgTag != null) out.append(imgTag)
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inParagraphTag != null) {
                        appendHtmlEscaped(out, parser.text.orEmpty())
                    }
                }
                XmlPullParser.END_TAG -> {
                    val local = parser.name?.substringAfter(':') ?: ""
                    when (local) {
                        "text" -> if (parser.depth <= 3) inBodyText = false
                        "h", "p" -> if (inParagraphTag != null) {
                            out.append("</").append(inParagraphTag).append(">\n")
                            inParagraphTag = null
                        }
                        "table-cell" -> if (inCell) {
                            out.append("</td>")
                            inCell = false
                        }
                        "table-row" -> if (inRow) {
                            out.append("</tr>\n")
                            inRow = false
                        }
                        "table" -> if (inTable) {
                            out.append("</tbody></table>\n")
                            inTable = false
                        }
                        "list-item" -> if (inBodyText && listDepth > 0) out.append("</li>")
                        "list" -> if (inBodyText && listDepth > 0) {
                            listDepth--
                            out.append("</ul>")
                        }
                    }
                }
            }
            event = parser.next()
        }

        return if (out.isBlank()) {
            "<p><em>No readable text content found in this ODT document.</em></p>"
        } else {
            out.toString()
        }
    }

    private fun renderOdpContentXml(zipFile: ZipFile, contentBytes: ByteArray): List<String> {
        val parser = SecureXmlFactory.createPullParser()
        parser.setInput(ByteArrayInputStream(contentBytes), "UTF-8")

        val slides = mutableListOf<String>()
        var currentSlideBuf: StringBuilder? = null
        var insideNotes = false
        var insideParagraphTag: String? = null
        var listDepth = 0
        var inTable = false
        var inRow = false
        var inCell = false
        var slideNum = 0
        var slideTitle: String? = null
        var remainingImageBudget = MAX_TOTAL_IMAGE_BYTES

        var nodes = 0
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && nodes++ < SecurityLimits.MAX_XML_NODES) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val local = parser.name?.substringAfter(':') ?: ""
                    when (local) {
                        "page" -> {
                            slideNum++
                            slideTitle = findAttr(parser, "name")?.takeIf { it.isNotBlank() } ?: "Slide $slideNum"
                            currentSlideBuf = StringBuilder()
                            insideNotes = false
                            insideParagraphTag = null
                            listDepth = 0
                            inTable = false
                            inRow = false
                            inCell = false
                        }
                        "notes" -> if (currentSlideBuf != null) {
                            insideNotes = true
                        }
                        "list" -> if (currentSlideBuf != null && !insideNotes) {
                            listDepth++
                            currentSlideBuf.append("<ul>")
                        }
                        "list-item" -> if (currentSlideBuf != null && !insideNotes && listDepth > 0) {
                            currentSlideBuf.append("<li>")
                        }
                        "table" -> if (currentSlideBuf != null && !insideNotes) {
                            inTable = true
                            currentSlideBuf.append("<table><tbody>")
                        }
                        "table-row" -> if (currentSlideBuf != null && !insideNotes && inTable) {
                            inRow = true
                            currentSlideBuf.append("<tr>")
                        }
                        "table-cell" -> if (currentSlideBuf != null && !insideNotes && inRow) {
                            inCell = true
                            currentSlideBuf.append("<td>")
                        }
                        "h" -> if (currentSlideBuf != null && !insideNotes) {
                            insideParagraphTag = "h2"
                            currentSlideBuf.append("<h2>")
                        }
                        "p" -> if (currentSlideBuf != null && !insideNotes) {
                            insideParagraphTag = "p"
                            currentSlideBuf.append("<p>")
                        }
                        "line-break" -> if (currentSlideBuf != null && !insideNotes && insideParagraphTag != null) {
                            currentSlideBuf.append("<br/>")
                        }
                        "s" -> if (currentSlideBuf != null && !insideNotes && insideParagraphTag != null) {
                            val count = (findAttr(parser, "c")?.toIntOrNull() ?: 1).coerceIn(1, 24)
                            repeat(count) { currentSlideBuf.append(' ') }
                        }
                        "image" -> if (currentSlideBuf != null && !insideNotes) {
                            val href = findAttr(parser, "href")
                            val imgTag = buildEmbeddedImageTag(zipFile, href, remainingImageBudget) { consumed ->
                                remainingImageBudget = (remainingImageBudget - consumed).coerceAtLeast(0L)
                            }
                            if (imgTag != null) currentSlideBuf.append(imgTag)
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val buf = currentSlideBuf
                    if (buf != null && !insideNotes && insideParagraphTag != null) {
                        appendHtmlEscaped(buf, parser.text.orEmpty())
                    }
                }
                XmlPullParser.END_TAG -> {
                    val local = parser.name?.substringAfter(':') ?: ""
                    when (local) {
                        "notes" -> insideNotes = false
                        "h", "p" -> if (currentSlideBuf != null && !insideNotes && insideParagraphTag != null) {
                            currentSlideBuf.append("</").append(insideParagraphTag).append(">\n")
                            insideParagraphTag = null
                        }
                        "table-cell" -> if (currentSlideBuf != null && inCell) {
                            currentSlideBuf.append("</td>")
                            inCell = false
                        }
                        "table-row" -> if (currentSlideBuf != null && inRow) {
                            currentSlideBuf.append("</tr>\n")
                            inRow = false
                        }
                        "table" -> if (currentSlideBuf != null && inTable) {
                            currentSlideBuf.append("</tbody></table>\n")
                            inTable = false
                        }
                        "list-item" -> if (currentSlideBuf != null && !insideNotes && listDepth > 0) {
                            currentSlideBuf.append("</li>")
                        }
                        "list" -> if (currentSlideBuf != null && !insideNotes && listDepth > 0) {
                            listDepth--
                            currentSlideBuf.append("</ul>")
                        }
                        "page" -> {
                            val body = currentSlideBuf?.toString().orEmpty().trim()
                            val header = "<p><strong>${escapeHtml(slideTitle ?: "Slide $slideNum")}</strong></p><hr/>"
                            val slideContent = if (body.isBlank()) {
                                "$header<p><em>(No text or images on this slide)</em></p>"
                            } else {
                                "$header$body"
                            }
                            slides.add(slideContent)
                            currentSlideBuf = null
                        }
                    }
                }
            }
            event = parser.next()
        }
        return slides
    }

    private fun buildEmbeddedImageTag(
        zipFile: ZipFile,
        rawHref: String?,
        remainingBudget: Long,
        onConsumed: (Long) -> Unit
    ): String? {
        if (rawHref.isNullOrBlank() || remainingBudget <= 0L) return null
        val normalized = SafeZipInspector.normalizeZipPath(rawHref) ?: return null
        val mime = when (normalized.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            else -> return null
        }
        val entry = zipFile.getEntry(normalized) ?: return null
        val maxRead = minOf(MAX_IMAGE_BYTES, remainingBudget)
        if (entry.size > maxRead) return null
        val bytes = runCatching {
            SafeZipInspector.readEntryBytesBounded(zipFile, normalized, maxRead)
        }.getOrNull() ?: return null
        onConsumed(bytes.size.toLong())
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return """<p><img src="data:$mime;base64,$b64" alt="Embedded slide image" /></p>"""
    }

    private fun findAttr(parser: XmlPullParser, localName: String): String? {
        for (i in 0 until parser.attributeCount) {
            if (parser.getAttributeName(i).substringAfter(':') == localName) {
                return parser.getAttributeValue(i)
            }
        }
        return null
    }

    private fun appendHtmlEscaped(out: StringBuilder, s: String) {
        for (ch in s) {
            when (ch) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                else -> out.append(ch)
            }
        }
    }

    private fun escapeHtml(s: String): String {
        val sb = StringBuilder(s.length)
        appendHtmlEscaped(sb, s)
        return sb.toString()
    }
}
