package com.example.core.security

import android.net.Uri
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.safety.Safelist
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

object SecurityLimits {
    const val MAX_ZIP_ENTRIES = 8_192
    const val MAX_ZIP_ENTRY_BYTES = 16L * 1024L * 1024L // 16 MiB per inspected entry
    const val MAX_ZIP_TOTAL_BYTES = 128L * 1024L * 1024L // 128 MiB bounded total
    const val MAX_COMPRESSION_RATIO = 100.0
    const val MAX_XML_NODES = 250_000
    const val MAX_TREE_DEPTH = 64
    const val MAX_JSON_NODES = 20_000
    const val MAX_HTML_INPUT_BYTES = 4 * 1024 * 1024 // 4 MiB
}

class SecurityLimitException(message: String) : IOException(message)

object SecureXmlFactory {
    fun createPullParser(): XmlPullParser {
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newPullParser().apply {
            trySetFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            trySetFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            trySetFeature("http://xmlpull.org/v1/doc/features.html#process-docdecl", false)
            trySetFeature("http://xml.org/sax/features/external-general-entities", false)
            trySetFeature("http://xml.org/sax/features/external-parameter-entities", false)
            trySetFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
    }

    private fun XmlPullParser.trySetFeature(name: String, state: Boolean) {
        try {
            setFeature(name, state)
        } catch (_: Throwable) {
            // Android's KXmlParser throws on optional SAX/Apache features not supported by KXmlParser
        }
    }
}

data class ZipInspectionSummary(
    val entries: Set<String>,
    val odfMimeType: String? = null
)

object SafeZipInspector {
    private const val COMPRESSION_CHECK_MIN_BYTES = 1024L * 1024L

    fun normalizeZipPath(rawPath: String): String? {
        val unified = rawPath.replace('\\', '/').trim()
        if (unified.isEmpty() || unified.startsWith("/")) return null
        val segments = ArrayDeque<String>()
        for (part in unified.split('/')) {
            when {
                part.isEmpty() || part == "." -> continue
                part == ".." -> {
                    if (segments.isEmpty()) return null // Path traversal attempt
                    segments.removeLast()
                }
                part.contains('\u0000') -> return null
                else -> segments.addLast(part)
            }
        }
        if (segments.isEmpty()) return null
        return segments.joinToString("/")
    }

    fun resolveRelativePart(basePartPath: String, target: String): String? {
        val trimmed = target.trim().replace('\\', '/')
        if (trimmed.isEmpty() || trimmed.contains("://")) return null
        val decoded = runCatching { Uri.decode(trimmed) }.getOrDefault(trimmed)
        if (decoded.startsWith("/")) {
            return normalizeZipPath(decoded.removePrefix("/"))
        }
        val baseDir = basePartPath.substringBeforeLast('/', "")
        val combined = if (baseDir.isEmpty()) decoded else "$baseDir/$decoded"
        return normalizeZipPath(combined)
    }

    fun listEntryNamesBounded(inputStream: InputStream, maxEntries: Int = 2048): Set<String> {
        return inspectZipPackageBounded(inputStream, maxEntries).entries
    }

    fun inspectZipPackageBounded(inputStream: InputStream, maxEntries: Int = 2048): ZipInspectionSummary {
        val names = linkedSetOf<String>()
        var odfMime: String? = null
        ZipInputStream(inputStream).use { zis ->
            var count = 0
            var entry: ZipEntry? = zis.nextEntry
            while (entry != null) {
                count++
                if (count > maxEntries) break
                val normalized = normalizeZipPath(entry.name)
                if (normalized != null) {
                    names.add(normalized)
                    if (normalized.equals("mimetype", ignoreCase = true) && odfMime == null) {
                        val buf = ByteArray(256)
                        val read = zis.read(buf)
                        if (read > 0) {
                            odfMime = String(buf, 0, read, Charsets.UTF_8).trim()
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return ZipInspectionSummary(entries = names, odfMimeType = odfMime)
    }

    fun readEntryBytesBounded(
        zipFile: ZipFile,
        entryPath: String,
        maxBytes: Long = SecurityLimits.MAX_ZIP_ENTRY_BYTES
    ): ByteArray {
        val normalized = normalizeZipPath(entryPath)
            ?: throw SecurityLimitException("Invalid ZIP entry path: $entryPath")
        val entry = zipFile.getEntry(normalized)
            ?: throw IOException("ZIP entry not found: $normalized")
        if (entry.size > maxBytes) {
            throw SecurityLimitException("ZIP entry exceeds size limit: $normalized")
        }
        val compressed = entry.compressedSize
        if (compressed > 0 && entry.size > COMPRESSION_CHECK_MIN_BYTES) {
            val ratio = entry.size.toDouble() / compressed.toDouble()
            if (ratio > SecurityLimits.MAX_COMPRESSION_RATIO) {
                throw SecurityLimitException("Suspicious ZIP compression ratio in $normalized")
            }
        }
        zipFile.getInputStream(entry).use { stream ->
            return readStreamBounded(stream, maxBytes, compressed)
        }
    }

    fun validateArchiveBounds(zipFile: ZipFile) {
        val entries = zipFile.entries()
        var count = 0
        var declaredTotal = 0L
        while (entries.hasMoreElements()) {
            count++
            if (count > SecurityLimits.MAX_ZIP_ENTRIES) {
                throw SecurityLimitException("ZIP entry count exceeds limit (${SecurityLimits.MAX_ZIP_ENTRIES})")
            }
            val entry = entries.nextElement()
            normalizeZipPath(entry.name)
                ?: throw SecurityLimitException("Unsafe path in ZIP archive: ${entry.name}")
            if (entry.size > 0) {
                declaredTotal += entry.size
                if (declaredTotal > SecurityLimits.MAX_ZIP_TOTAL_BYTES) {
                    throw SecurityLimitException("ZIP declared uncompressed size exceeds limit")
                }
            }
            if (entry.compressedSize > 0 && entry.size > COMPRESSION_CHECK_MIN_BYTES) {
                val ratio = entry.size.toDouble() / entry.compressedSize.toDouble()
                if (ratio > SecurityLimits.MAX_COMPRESSION_RATIO) {
                    throw SecurityLimitException("ZIP compression ratio exceeds safety threshold")
                }
            }
        }
    }

    fun readStreamBounded(
        input: InputStream,
        maxBytes: Long,
        compressedHint: Long = -1L
    ): ByteArray {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw SecurityLimitException("Decompressed stream exceeds $maxBytes bytes")
            }
            if (compressedHint > 0 && total > COMPRESSION_CHECK_MIN_BYTES &&
                total.toDouble() / compressedHint.toDouble() > SecurityLimits.MAX_COMPRESSION_RATIO
            ) {
                throw SecurityLimitException("Stream expansion ratio exceeds safety limit")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}

object HtmlSanitizer {
    private val safeList: Safelist = Safelist.relaxed()
        .addTags("article", "section", "header", "footer", "main", "nav", "aside", "hr", "pre", "code")
        .addAttributes("a", "href", "title")
        .addAttributes("img", "alt", "title", "width", "height")
        .addAttributes("code", "class")
        .addAttributes("pre", "class")
        .addAttributes("th", "colspan", "rowspan", "align")
        .addAttributes("td", "colspan", "rowspan", "align")
        .addProtocols("a", "href", "http", "https", "mailto")

    fun sanitizeToOfflineDocument(rawHtml: String, darkTheme: Boolean): String {
        val bounded = if (rawHtml.length > SecurityLimits.MAX_HTML_INPUT_BYTES) {
            rawHtml.substring(0, SecurityLimits.MAX_HTML_INPUT_BYTES)
        } else {
            rawHtml
        }
        val cleanBody = Jsoup.clean(
            bounded,
            "",
            safeList,
            Document.OutputSettings().prettyPrint(false)
        )
        val doc = Jsoup.parseBodyFragment(cleanBody)
        // Strip any remote img src or unsafe schemes so zero automatic network fetches occur
        for (img in doc.select("img")) {
            val src = img.attr("src").trim()
            if (src.startsWith("http://", ignoreCase = true) ||
                src.startsWith("https://", ignoreCase = true) ||
                src.startsWith("javascript:", ignoreCase = true) ||
                src.startsWith("file:", ignoreCase = true)
            ) {
                img.removeAttr("src")
                if (!img.hasAttr("alt") || img.attr("alt").isBlank()) {
                    img.attr("alt", "[Remote image blocked offline]")
                }
            }
        }
        val bgColor = if (darkTheme) "#0F172A" else "#FFFFFF"
        val textColor = if (darkTheme) "#E2E8F0" else "#1E293B"
        val mutedColor = if (darkTheme) "#94A3B8" else "#64748B"
        val borderColor = if (darkTheme) "#334155" else "#E2E8F0"
        val codeBg = if (darkTheme) "#1E293B" else "#F1F5F9"
        val linkColor = if (darkTheme) "#60A5FA" else "#2563EB"

        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data:;" />
              <style>
                body {
                  font-family: sans-serif;
                  background-color: $bgColor;
                  color: $textColor;
                  line-height: 1.6;
                  margin: 0;
                  padding: 16px;
                  word-wrap: break-word;
                }
                a { color: $linkColor; }
                pre, code {
                  font-family: monospace;
                  background-color: $codeBg;
                  border-radius: 6px;
                }
                pre { padding: 12px; overflow-x: auto; }
                code { padding: 2px 5px; }
                table { border-collapse: collapse; width: 100%; margin: 12px 0; }
                th, td { border: 1px solid $borderColor; padding: 8px; text-align: left; }
                th { background-color: $codeBg; }
                blockquote {
                  border-left: 3px solid $linkColor;
                  margin: 12px 0;
                  padding-left: 12px;
                  color: $mutedColor;
                }
                img { max-width: 100%; height: auto; }
              </style>
            </head>
            <body>${doc.body().html()}</body>
            </html>
        """.trimIndent()
    }

    fun isSafeExternalLink(uriString: String): Boolean {
        val parsed = Uri.parse(uriString)
        val scheme = parsed.scheme?.lowercase() ?: return false
        return scheme == "https" || scheme == "http" || scheme == "mailto"
    }
}

object UriSecurityValidator {
    private val allowedSchemes = setOf("content", "file")

    fun isSupportedUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return scheme in allowedSchemes
    }

    fun isSafeCacheChild(cacheDir: File, target: File): Boolean {
        return try {
            val baseCanonical = cacheDir.canonicalPath
            val targetCanonical = target.canonicalPath
            targetCanonical.startsWith(baseCanonical + File.separator)
        } catch (_: IOException) {
            false
        }
    }
}
