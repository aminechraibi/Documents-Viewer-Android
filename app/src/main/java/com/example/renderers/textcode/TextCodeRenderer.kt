package com.example.renderers.textcode

import android.content.Context
import android.net.Uri
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.RendererCapabilities
import com.example.core.model.UserPreferences
import com.example.core.rendering.DocumentRenderer
import com.example.core.rendering.DocumentSession
import com.example.core.rendering.IndexedTextLine
import com.example.core.rendering.LineSearchMatch
import com.example.core.rendering.TextCodeDocumentSession
import com.example.core.storage.TempCacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import kotlin.coroutines.coroutineContext

class TextCodeRenderer(
    private val context: Context,
    private val tempCacheManager: TempCacheManager
) : DocumentRenderer {
    override val rendererId: String = "text_code"
    override val displayName: String = "Text & Source Code Viewer"
    override val supportedFormats: Set<DocumentFormat> = setOf(
        DocumentFormat.PLAIN_TEXT,
        DocumentFormat.C_CPP,
        DocumentFormat.JAVA,
        DocumentFormat.KOTLIN,
        DocumentFormat.PYTHON,
        DocumentFormat.JAVASCRIPT_TYPESCRIPT,
        DocumentFormat.SQL,
        DocumentFormat.OTHER_CODE,
        DocumentFormat.SCRIPT,
        DocumentFormat.BUILD_FILE,
        DocumentFormat.CONFIG,
        DocumentFormat.CSS,
        DocumentFormat.OTHER_TEXT
    )

    override suspend fun openSession(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        initialPosition: ReadingPosition,
        preferences: UserPreferences
    ): DocumentSession {
        val thresholdBytes = (preferences.largeFileThresholdMb.coerceAtLeast(1)) * 1024L * 1024L
        return openWithEncoding(
            source = source,
            format = format,
            detectionReason = detectionReason,
            preferredEncoding = preferences.preferredEncoding,
            largeFileThresholdBytes = thresholdBytes
        )
    }

    internal suspend fun openWithEncoding(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        preferredEncoding: String,
        largeFileThresholdBytes: Long
    ): TextCodeDocumentSession = withContext(Dispatchers.IO) {
        val uri = Uri.parse(source.uriString)
        val detectedBomCharset = detectBomCharset(uri)
        val charset = when {
            preferredEncoding != "AUTO" -> runCatching { Charset.forName(preferredEncoding) }.getOrDefault(StandardCharsets.UTF_8)
            detectedBomCharset != null -> detectedBomCharset.first
            else -> StandardCharsets.UTF_8
        }
        val bomSkipBytes = if (preferredEncoding == "AUTO" && detectedBomCharset != null) detectedBomCharset.second else 0

        val isLargeFile = source.sizeBytes > largeFileThresholdBytes || source.sizeBytes < 0 && estimateExceedsThreshold(uri, largeFileThresholdBytes)

        if (!isLargeFile) {
            val content = readBoundedText(uri, charset, bomSkipBytes, largeFileThresholdBytes)
            val lineCount = if (content.isEmpty()) 1 else content.count { it == '\n' } + 1
            StandardTextCodeSession(
                renderer = this@TextCodeRenderer,
                source = source,
                format = format,
                detectionReason = detectionReason,
                fullText = content,
                totalLines = lineCount,
                currentEncoding = charset.name(),
                largeFileThresholdBytes = largeFileThresholdBytes
            )
        } else {
            // Large-file mode: build sparse byte-offset index without loading full text into RAM
            val tempFile = tempCacheManager.copyUriToPrivateTempFile(uri, "txt", source.sizeBytes)
            val sparseIndex = buildSparseLineIndex(tempFile, stride = 256, bomSkipBytes = bomSkipBytes)
            LargeFileTextSession(
                renderer = this@TextCodeRenderer,
                source = source,
                format = format,
                detectionReason = detectionReason,
                backingFile = tempFile,
                tempCacheManager = tempCacheManager,
                charset = charset,
                sparseIndex = sparseIndex,
                largeFileThresholdBytes = largeFileThresholdBytes
            )
        }
    }

    private fun detectBomCharset(uri: Uri): Pair<Charset, Int>? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val header = ByteArray(3)
                val read = stream.read(header)
                when {
                    read >= 3 && header[0] == 0xEF.toByte() && header[1] == 0xBB.toByte() && header[2] == 0xBF.toByte() ->
                        StandardCharsets.UTF_8 to 3
                    read >= 2 && header[0] == 0xFF.toByte() && header[1] == 0xFE.toByte() ->
                        StandardCharsets.UTF_16LE to 2
                    read >= 2 && header[0] == 0xFE.toByte() && header[1] == 0xFF.toByte() ->
                        StandardCharsets.UTF_16BE to 2
                    else -> null
                }
            }
        }.getOrNull()
    }

    private fun estimateExceedsThreshold(uri: Uri, thresholdBytes: Long): Boolean {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(8192)
                var total = 0L
                while (total <= thresholdBytes) {
                    val r = stream.read(buf)
                    if (r <= 0) return@use false
                    total += r
                }
                true
            } ?: false
        }.getOrDefault(false)
    }

    private fun readBoundedText(uri: Uri, charset: Charset, skipBom: Int, maxBytes: Long): String {
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            if (skipBom > 0) stream.skip(skipBom.toLong())
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0L
            while (total < maxBytes) {
                val r = stream.read(buf)
                if (r <= 0) break
                val allowed = minOf(r.toLong(), maxBytes - total).toInt()
                out.write(buf, 0, allowed)
                total += allowed
            }
            out.toByteArray()
        } ?: ByteArray(0)
        return String(bytes, charset)
    }

    private suspend fun buildSparseLineIndex(
        file: File,
        stride: Int,
        bomSkipBytes: Int
    ): SparseLineIndex = withContext(Dispatchers.IO) {
        val offsets = mutableListOf<Long>()
        offsets.add(bomSkipBytes.toLong())
        var lineNumber = 1
        BufferedInputStream(file.inputStream(), 64 * 1024).use { bis ->
            if (bomSkipBytes > 0) bis.skip(bomSkipBytes.toLong())
            var bytePos = bomSkipBytes.toLong()
            val buf = ByteArray(64 * 1024)
            while (true) {
                coroutineContext.ensureActive()
                val read = bis.read(buf)
                if (read <= 0) break
                for (i in 0 until read) {
                    if (buf[i] == '\n'.code.toByte()) {
                        lineNumber++
                        if ((lineNumber - 1) % stride == 0) {
                            offsets.add(bytePos + i + 1)
                        }
                    }
                }
                bytePos += read
            }
        }
        SparseLineIndex(stride = stride, blockOffsets = offsets.toLongArray(), totalLines = lineNumber)
    }
}

private class SparseLineIndex(
    val stride: Int,
    val blockOffsets: LongArray,
    val totalLines: Int
)

private class StandardTextCodeSession(
    private val renderer: TextCodeRenderer,
    override val source: DocumentSource,
    override val format: DocumentFormat,
    private val detectionReason: String,
    private val fullText: String,
    override val totalLines: Int,
    override val currentEncoding: String,
    private val largeFileThresholdBytes: Long
) : TextCodeDocumentSession {
    override val isLargeFileMode: Boolean = false
    override val availableEncodings: List<String> = listOf("UTF-8", "UTF-16LE", "UTF-16BE", "ISO-8859-1", "windows-1252")

    private val linesCache: List<String> by lazy {
        if (fullText.isEmpty()) listOf("") else fullText.lines()
    }

    override val capabilities: RendererCapabilities = RendererCapabilities(
        supportsContinuousScroll = true,
        supportsSearch = true,
        supportsTextSelection = true,
        supportsGoToLine = true,
        supportsWordWrap = true,
        supportsEncodingSelection = true
    )

    override val metadata: DocumentMetadataInfo = DocumentMetadataInfo(
        displayName = source.displayName,
        uriString = source.uriString,
        format = format,
        detectedMimeType = format.mimeTypes.firstOrNull() ?: "text/plain",
        detectionReason = detectionReason,
        sizeBytes = source.sizeBytes,
        encoding = currentEncoding,
        isLargeFileMode = false,
        extraDetails = mapOf(
            "Renderer" to "Sora Editor (strictly read-only)",
            "TextMate Scope" to (format.textMateScope ?: "text.plain"),
            "Lines" to totalLines.toString(),
            "Encoding" to currentEncoding
        )
    )

    override suspend fun loadFullTextForCodeEditor(): String = fullText

    override suspend fun readLineWindow(startLine: Int, count: Int): List<IndexedTextLine> {
        val zeroBased = (startLine - 1).coerceIn(0, (linesCache.size - 1).coerceAtLeast(0))
        val end = (zeroBased + count).coerceAtMost(linesCache.size)
        return (zeroBased until end).map { idx ->
            IndexedTextLine(lineNumber = idx + 1, content = linesCache[idx])
        }
    }

    override suspend fun searchLines(query: String, maxMatches: Int): List<LineSearchMatch> = withContext(Dispatchers.Default) {
        if (query.isBlank()) return@withContext emptyList()
        val matches = mutableListOf<LineSearchMatch>()
        for (i in linesCache.indices) {
            coroutineContext.ensureActive()
            val line = linesCache[i]
            if (line.contains(query, ignoreCase = true)) {
                matches.add(LineSearchMatch(lineNumber = i + 1, preview = line.trim().take(100)))
                if (matches.size >= maxMatches) break
            }
        }
        matches
    }

    override suspend fun reopenWithEncoding(charsetName: String): TextCodeDocumentSession {
        return renderer.openWithEncoding(source, format, detectionReason, charsetName, largeFileThresholdBytes)
    }

    override fun close() = Unit
}

private class LargeFileTextSession(
    private val renderer: TextCodeRenderer,
    override val source: DocumentSource,
    override val format: DocumentFormat,
    private val detectionReason: String,
    private val backingFile: File,
    private val tempCacheManager: TempCacheManager,
    private val charset: Charset,
    private val sparseIndex: SparseLineIndex,
    private val largeFileThresholdBytes: Long
) : TextCodeDocumentSession {
    override val totalLines: Int = sparseIndex.totalLines
    override val isLargeFileMode: Boolean = true
    override val currentEncoding: String = charset.name()
    override val availableEncodings: List<String> = listOf("UTF-8", "UTF-16LE", "UTF-16BE", "ISO-8859-1", "windows-1252")

    override val capabilities: RendererCapabilities = RendererCapabilities(
        supportsContinuousScroll = true,
        supportsSearch = true,
        supportsTextSelection = true,
        supportsGoToLine = true,
        supportsWordWrap = true,
        supportsEncodingSelection = true
    )

    override val metadata: DocumentMetadataInfo = DocumentMetadataInfo(
        displayName = source.displayName,
        uriString = source.uriString,
        format = format,
        detectedMimeType = format.mimeTypes.firstOrNull() ?: "text/plain",
        detectionReason = detectionReason,
        sizeBytes = source.sizeBytes,
        encoding = currentEncoding,
        isLargeFileMode = true,
        extraDetails = mapOf(
            "Renderer" to "Sparse-indexed streaming viewer (Large-File Mode)",
            "Total Lines" to totalLines.toString(),
            "Index Stride" to "${sparseIndex.stride} lines",
            "Note" to "Full syntax highlighting disabled to protect RAM"
        )
    )

    override suspend fun loadFullTextForCodeEditor(): String? = null

    override suspend fun readLineWindow(startLine: Int, count: Int): List<IndexedTextLine> = withContext(Dispatchers.IO) {
        val safeStart = startLine.coerceIn(1, totalLines.coerceAtLeast(1))
        val blockIdx = ((safeStart - 1) / sparseIndex.stride).coerceIn(0, sparseIndex.blockOffsets.lastIndex)
        val blockStartLine = blockIdx * sparseIndex.stride + 1
        val startOffset = sparseIndex.blockOffsets[blockIdx]

        val result = mutableListOf<IndexedTextLine>()
        RandomAccessFile(backingFile, "r").use { raf ->
            raf.seek(startOffset)
            var currentLine = blockStartLine
            while (result.size < count && currentLine <= totalLines) {
                coroutineContext.ensureActive()
                val rawLine = readUtfLineBytes(raf) ?: break
                if (currentLine >= safeStart) {
                    result.add(IndexedTextLine(currentLine, String(rawLine, charset).trimEnd('\r')))
                }
                currentLine++
            }
        }
        result
    }

    override suspend fun searchLines(query: String, maxMatches: Int): List<LineSearchMatch> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val matches = mutableListOf<LineSearchMatch>()
        var lineNum = 1
        backingFile.bufferedReader(charset, 64 * 1024).use { reader ->
            while (matches.size < maxMatches) {
                coroutineContext.ensureActive()
                val line = reader.readLine() ?: break
                if (line.contains(query, ignoreCase = true)) {
                    matches.add(LineSearchMatch(lineNumber = lineNum, preview = line.trim().take(100)))
                }
                lineNum++
            }
        }
        matches
    }

    override suspend fun reopenWithEncoding(charsetName: String): TextCodeDocumentSession {
        return renderer.openWithEncoding(source, format, detectionReason, charsetName, largeFileThresholdBytes)
    }

    override fun close() {
        tempCacheManager.releaseFile(backingFile)
    }

    private fun readUtfLineBytes(raf: RandomAccessFile): ByteArray? {
        val out = java.io.ByteArrayOutputStream(128)
        var anyRead = false
        while (true) {
            val b = raf.read()
            if (b == -1) break
            anyRead = true
            if (b == '\n'.code) break
            out.write(b)
            if (out.size() > 65_536) break // Bound single ultra-long line
        }
        return if (anyRead) out.toByteArray() else null
    }
}
