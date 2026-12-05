package com.example.core.rendering

import android.content.Context
import android.net.Uri
import com.example.core.model.DocumentFormat
import com.example.core.security.SafeZipInspector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets

data class DetectionResult(
    val format: DocumentFormat,
    val reason: String,
    val detectedMime: String?,
    val isTextual: Boolean
)

class DocumentTypeDetector {
    fun detectQuick(displayName: String, mimeType: String?): DocumentFormat {
        val lowerName = displayName.lowercase()
        val ext = lowerName.substringAfterLast('.', "").takeIf { lowerName.contains('.') }
        DocumentFormat.entries.firstOrNull { lowerName in it.exactFileNames }?.let { return it }
        if (ext != null) {
            DocumentFormat.entries.firstOrNull { ext in it.extensions }?.let { return it }
        }
        val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase()
        if (cleanMime != null && cleanMime != "application/octet-stream") {
            DocumentFormat.entries.firstOrNull { cleanMime in it.mimeTypes }?.let { return it }
        }
        return if (cleanMime?.startsWith("text/") == true) DocumentFormat.PLAIN_TEXT else DocumentFormat.UNSUPPORTED
    }

    suspend fun detect(
        context: Context,
        uri: Uri,
        displayName: String,
        declaredMimeType: String?
    ): DetectionResult = withContext(Dispatchers.IO) {
        val header = readBoundedHeader(context, uri, 8192)
            ?: return@withContext DetectionResult(
                format = DocumentFormat.UNSUPPORTED,
                reason = "Unable to read document header bytes",
                detectedMime = declaredMimeType,
                isTextual = false
            )

        val zipInfo = if (isZipSignature(header)) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    SafeZipInspector.inspectZipPackageBounded(stream, 2048)
                }
            }.getOrNull()
        } else null

        detectFromBytesAndMetadata(
            headerBytes = header,
            displayName = displayName,
            declaredMimeType = declaredMimeType,
            zipEntriesProvider = { zipInfo?.entries ?: emptySet() },
            zipOdfMimeProvider = { zipInfo?.odfMimeType },
            oleExtendedBytesProvider = {
                readBoundedHeader(context, uri, 1_572_864) ?: header
            }
        )
    }

    fun detectFromBytesAndMetadata(
        headerBytes: ByteArray,
        displayName: String,
        declaredMimeType: String?,
        zipEntriesProvider: () -> Set<String> = { emptySet() },
        zipOdfMimeProvider: () -> String? = { null },
        oleExtendedBytesProvider: () -> ByteArray = { headerBytes }
    ): DetectionResult {
        val cleanMime = declaredMimeType?.substringBefore(';')?.trim()?.lowercase()
        val lowerName = displayName.lowercase()
        val ext = lowerName.substringAfterLast('.', "").takeIf { lowerName.contains('.') }

        // 1. Magic byte signatures
        if (startsWithAscii(headerBytes, "%PDF-")) {
            return DetectionResult(DocumentFormat.PDF, "Matched %PDF- header signature", "application/pdf", false)
        }
        val trimmedText = decodeSampleText(headerBytes).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (trimmedText.startsWith("{\\rtf", ignoreCase = true)) {
            return DetectionResult(DocumentFormat.RTF, "Matched {\\rtf header signature", "application/rtf", true)
        }
        if (isOle2Signature(headerBytes)) {
            val oleBytes = oleExtendedBytesProvider()
            if (containsUtf16LeAscii(oleBytes, "EncryptedPackage")) {
                return DetectionResult(
                    DocumentFormat.UNSUPPORTED,
                    "Encrypted Office document (password-protected documents are not supported)",
                    cleanMime ?: "application/octet-stream",
                    false
                )
            }
            val oleFormat = classifyOleStreams(oleBytes, ext, cleanMime)
            return DetectionResult(oleFormat, "Matched OLE2 Compound Binary signature", oleFormat.mimeTypes.firstOrNull(), false)
        }
        if (isZipSignature(headerBytes)) {
            val entries = runCatching { zipEntriesProvider() }.getOrDefault(emptySet())
            val odfMime = runCatching { zipOdfMimeProvider() }.getOrNull()
            val zipFormat = classifyZipPackage(entries, odfMime, ext, cleanMime)
            return DetectionResult(zipFormat, "Inspected ZIP/OPC/ODF internal structure", zipFormat.mimeTypes.firstOrNull(), false)
        }

        // 2. Exact filenames (Dockerfile, Makefile, README, LICENSE, .gitignore, etc.)
        DocumentFormat.entries.firstOrNull { lowerName in it.exactFileNames }?.let { fmt ->
            return DetectionResult(fmt, "Matched exact filename '$displayName'", fmt.mimeTypes.firstOrNull() ?: "text/plain", true)
        }

        // 3. Text vs binary check before extension fallback
        val textual = isProbablyText(headerBytes)
        if (!textual && headerBytes.isNotEmpty()) {
            return DetectionResult(
                format = DocumentFormat.UNSUPPORTED,
                reason = "Binary file signature is not a supported document format",
                detectedMime = cleanMime ?: "application/octet-stream",
                isTextual = false
            )
        }

        // 4. Extension match (for textual formats)
        if (ext != null) {
            DocumentFormat.entries.firstOrNull { it != DocumentFormat.UNSUPPORTED && ext in it.extensions }?.let { fmt ->
                // Guard binary formats masquerading with text extension
                if (fmt.category in setOf(
                        com.example.core.model.DocumentCategory.PDF,
                        com.example.core.model.DocumentCategory.EBOOK,
                        com.example.core.model.DocumentCategory.OPENDOCUMENT
                    ) || fmt in setOf(DocumentFormat.DOC, DocumentFormat.DOCX, DocumentFormat.XLS, DocumentFormat.XLSX, DocumentFormat.PPT, DocumentFormat.PPTX)
                ) {
                    return DetectionResult(
                        format = DocumentFormat.UNSUPPORTED,
                        reason = "Extension '.$ext' does not match file signature",
                        detectedMime = cleanMime,
                        isTextual = textual
                    )
                }
                return DetectionResult(fmt, "Matched '.$ext' extension with textual content", fmt.mimeTypes.firstOrNull() ?: "text/plain", true)
            }
        }

        // 5. MIME match (excluding generic octet-stream)
        if (cleanMime != null && cleanMime != "application/octet-stream") {
            DocumentFormat.entries.firstOrNull { cleanMime in it.mimeTypes }?.let { fmt ->
                return DetectionResult(fmt, "Matched MIME type '$cleanMime'", cleanMime, true)
            }
        }

        // 6. Content sniffing for extensionless JSON / XML / HTML / RTF fragments
        if (trimmedText.startsWith("<!DOCTYPE html", ignoreCase = true) || trimmedText.startsWith("<html", ignoreCase = true)) {
            return DetectionResult(DocumentFormat.HTML, "Detected HTML markup content", "text/html", true)
        }
        if (trimmedText.startsWith("<?xml", ignoreCase = true)) {
            return DetectionResult(DocumentFormat.XML, "Detected XML declaration", "application/xml", true)
        }
        if (trimmedText.startsWith("{\\")) {
            return DetectionResult(DocumentFormat.RTF, "Detected RTF control group content", "application/rtf", true)
        }
        if (looksLikeJson(trimmedText)) {
            return DetectionResult(DocumentFormat.JSON, "Detected JSON structure", "application/json", true)
        }

        // 7. Unknown textual fallback -> Plain text
        return if (textual || headerBytes.isEmpty()) {
            DetectionResult(
                format = DocumentFormat.PLAIN_TEXT,
                reason = "Opened textual file in plain-text mode",
                detectedMime = cleanMime ?: "text/plain",
                isTextual = true
            )
        } else {
            DetectionResult(
                format = DocumentFormat.UNSUPPORTED,
                reason = "Unsupported binary file",
                detectedMime = cleanMime,
                isTextual = false
            )
        }
    }

    private fun looksLikeJson(trimmed: String): Boolean {
        if (trimmed.isEmpty()) return false
        val first = trimmed[0]
        if (first != '{' && first != '[') return false
        val rest = trimmed.drop(1).trimStart()
        if (rest.isEmpty()) return false
        return if (first == '{') {
            rest[0] == '"' || rest[0] == '}'
        } else {
            val c = rest[0]
            c == '{' || c == '[' || c == ']' || c == '"' || c == '-' || c in '0'..'9' ||
                rest.startsWith("true") || rest.startsWith("false") || rest.startsWith("null")
        }
    }

    private fun readBoundedHeader(context: Context, uri: Uri, maxBytes: Int): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(maxBytes)
                var offset = 0
                while (offset < maxBytes) {
                    val read = stream.read(buf, offset, maxBytes - offset)
                    if (read <= 0) break
                    offset += read
                }
                buf.copyOf(offset)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun classifyZipPackage(
        entries: Set<String>,
        odfMime: String?,
        ext: String?,
        mime: String?
    ): DocumentFormat {
        val lowerEntries = entries.map { it.lowercase() }.toSet()
        if ("word/document.xml" in lowerEntries) return DocumentFormat.DOCX
        if ("xl/workbook.xml" in lowerEntries) return DocumentFormat.XLSX
        if ("ppt/presentation.xml" in lowerEntries) return DocumentFormat.PPTX
        if ("meta-inf/container.xml" in lowerEntries || "oebps/content.opf" in lowerEntries) {
            return DocumentFormat.EPUB
        }
        val normalizedOdfMime = odfMime?.lowercase()?.trim()
        when (normalizedOdfMime) {
            "application/vnd.oasis.opendocument.spreadsheet" -> return DocumentFormat.ODS
            "application/vnd.oasis.opendocument.presentation" -> return DocumentFormat.ODP
            "application/vnd.oasis.opendocument.text" -> return DocumentFormat.ODT
        }
        if ("content.xml" in lowerEntries && ("styles.xml" in lowerEntries || "mimetype" in lowerEntries)) {
            return when {
                mime == "application/vnd.oasis.opendocument.spreadsheet" || ext == "ods" -> DocumentFormat.ODS
                mime == "application/vnd.oasis.opendocument.presentation" || ext == "odp" -> DocumentFormat.ODP
                else -> DocumentFormat.ODT
            }
        }
        return when (ext) {
            "docx" -> DocumentFormat.DOCX
            "xlsx" -> DocumentFormat.XLSX
            "pptx" -> DocumentFormat.PPTX
            "odt" -> DocumentFormat.ODT
            "ods" -> DocumentFormat.ODS
            "odp" -> DocumentFormat.ODP
            "epub" -> DocumentFormat.EPUB
            else -> DocumentFormat.UNSUPPORTED
        }
    }

    private fun classifyOleStreams(bytes: ByteArray, ext: String?, mime: String?): DocumentFormat {
        if (containsUtf16LeAscii(bytes, "WordDocument")) return DocumentFormat.DOC
        if (containsUtf16LeAscii(bytes, "Workbook") || containsUtf16LeAscii(bytes, "Book")) return DocumentFormat.XLS
        if (containsUtf16LeAscii(bytes, "PowerPoint Document")) return DocumentFormat.PPT
        return when (ext) {
            "doc" -> DocumentFormat.DOC
            "xls" -> DocumentFormat.XLS
            "ppt" -> DocumentFormat.PPT
            else -> when (mime) {
                "application/msword" -> DocumentFormat.DOC
                "application/vnd.ms-excel" -> DocumentFormat.XLS
                "application/vnd.ms-powerpoint" -> DocumentFormat.PPT
                else -> DocumentFormat.UNSUPPORTED
            }
        }
    }

    private fun containsUtf16LeAscii(haystack: ByteArray, needle: String): Boolean {
        if (haystack.size < needle.length * 2) return false
        val target = ByteArray(needle.length * 2)
        for (i in needle.indices) {
            target[i * 2] = needle[i].code.toByte()
            target[i * 2 + 1] = 0
        }
        outer@ for (i in 0..(haystack.size - target.size)) {
            for (j in target.indices) {
                if (haystack[i + j] != target[j]) continue@outer
            }
            return true
        }
        return false
    }

    private fun isOle2Signature(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val sig = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        return sig.indices.all { bytes[it] == sig[it] }
    }

    private fun isZipSignature(bytes: ByteArray): Boolean {
        return bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()))
    }

    private fun startsWithAscii(bytes: ByteArray, prefix: String): Boolean {
        if (bytes.size < prefix.length) return false
        return prefix.indices.all { bytes[it] == prefix[it].code.toByte() }
    }

    private fun isProbablyText(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        // UTF-8 BOM
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) return true
        // UTF-16 LE / BE BOM
        if (bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))) {
            return true
        }
        var suspiciousControl = 0
        for (b in bytes) {
            val u = b.toInt() and 0xFF
            if (u == 0) return false
            if (u < 0x09 || (u in 0x0E..0x1F && u != 0x1B)) {
                suspiciousControl++
            }
        }
        return suspiciousControl * 20 <= bytes.size
    }

    private fun decodeSampleText(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        return try {
            ByteArrayInputStream(bytes).bufferedReader(StandardCharsets.UTF_8).readText()
        } catch (_: Exception) {
            ""
        }
    }
}
