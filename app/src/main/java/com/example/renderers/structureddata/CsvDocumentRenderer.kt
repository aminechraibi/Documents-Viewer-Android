package com.example.renderers.structureddata

import android.content.Context
import android.net.Uri
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.RendererCapabilities
import com.example.core.model.UserPreferences
import com.example.core.rendering.CsvDocumentSession
import com.example.core.rendering.CsvSearchMatch
import com.example.core.rendering.DocumentRenderer
import com.example.core.rendering.DocumentSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.csv.CSVFormat
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.coroutines.coroutineContext

class CsvDocumentRenderer(
    private val context: Context
) : DocumentRenderer {
    override val rendererId: String = "csv_tsv"
    override val displayName: String = "CSV / TSV Table Viewer"
    override val supportedFormats: Set<DocumentFormat> = setOf(
        DocumentFormat.CSV,
        DocumentFormat.TSV
    )

    override suspend fun openSession(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        initialPosition: ReadingPosition,
        preferences: UserPreferences
    ): DocumentSession {
        val defaultDelimiter = if (format == DocumentFormat.TSV) '\t' else detectDelimiter(source.uriString)
        return openWithDelimiter(source, format, detectionReason, defaultDelimiter)
    }

    internal suspend fun openWithDelimiter(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        delimiter: Char
    ): CsvDocumentSession = withContext(Dispatchers.IO) {
        val uri = Uri.parse(source.uriString)
        val maxRowsInMemory = 25_000
        val rows = mutableListOf<List<String>>()
        var truncated = false
        var maxCols = 0

        val csvFormat = CSVFormat.Builder.create(CSVFormat.DEFAULT)
            .setDelimiter(delimiter)
            .setIgnoreEmptyLines(false)
            .setAllowMissingColumnNames(true)
            .get()

        context.contentResolver.openInputStream(uri)?.use { stream ->
            val bomReader = openBomAwareReader(stream)
            BufferedReader(bomReader).use { reader ->
                csvFormat.parse(reader).use { parser ->
                    val iter = parser.iterator()
                    while (true) {
                        coroutineContext.ensureActive()
                        val hasNext = runCatching { iter.hasNext() }.getOrElse {
                            truncated = true
                            false
                        }
                        if (!hasNext) break
                        if (rows.size >= maxRowsInMemory) {
                            truncated = true
                            break
                        }
                        val record = runCatching { iter.next() }.getOrNull() ?: break
                        val rowValues = (0 until record.size()).map { idx ->
                            val raw = record.get(idx) ?: ""
                            if (rows.isEmpty() && idx == 0) raw.removePrefix("\uFEFF") else raw
                        }
                        if (rowValues.size > maxCols) maxCols = rowValues.size
                        rows.add(rowValues)
                    }
                }
            }
        }

        val headers = if (rows.isNotEmpty()) rows.first() else emptyList()
        val dataRows = if (rows.size > 1) rows.drop(1) else emptyList()

        CsvSessionImpl(
            renderer = this@CsvDocumentRenderer,
            source = source,
            format = format,
            detectionReason = detectionReason,
            delimiter = delimiter,
            headers = headers,
            rows = dataRows,
            columnCount = maxCols.coerceAtLeast(headers.size),
            isTruncatedPreview = truncated
        )
    }

    private fun openBomAwareReader(stream: java.io.InputStream): InputStreamReader {
        val pushback = java.io.PushbackInputStream(stream, 4)
        val bom = ByteArray(4)
        val read = pushback.read(bom, 0, bom.size)
        val charset = when {
            read >= 3 && bom[0] == 0xEF.toByte() && bom[1] == 0xBB.toByte() && bom[2] == 0xBF.toByte() -> {
                if (read > 3) pushback.unread(bom, 3, read - 3)
                Charsets.UTF_8
            }
            read >= 2 && bom[0] == 0xFF.toByte() && bom[1] == 0xFE.toByte() -> {
                if (read > 2) pushback.unread(bom, 2, read - 2)
                Charsets.UTF_16LE
            }
            read >= 2 && bom[0] == 0xFE.toByte() && bom[1] == 0xFF.toByte() -> {
                if (read > 2) pushback.unread(bom, 2, read - 2)
                Charsets.UTF_16BE
            }
            else -> {
                if (read > 0) pushback.unread(bom, 0, read)
                Charsets.UTF_8
            }
        }
        return InputStreamReader(pushback, charset)
    }

    private suspend fun detectDelimiter(uriString: String): Char = withContext(Dispatchers.IO) {
        val sampleLines = mutableListOf<String>()
        runCatching {
            context.contentResolver.openInputStream(Uri.parse(uriString))?.use { stream ->
                BufferedReader(openBomAwareReader(stream)).use { reader ->
                    repeat(5) {
                        val line = reader.readLine() ?: return@repeat
                        sampleLines.add(line)
                    }
                }
            }
        }
        val sample = sampleLines.joinToString("\n")
        val candidates = listOf(',', '\t', ';', '|')
        candidates.maxByOrNull { ch -> sample.count { it == ch } }?.takeIf { ch -> sample.count { it == ch } > 0 } ?: ','
    }
}

private class CsvSessionImpl(
    private val renderer: CsvDocumentRenderer,
    override val source: DocumentSource,
    override val format: DocumentFormat,
    private val detectionReason: String,
    override val delimiter: Char,
    override val headers: List<String>,
    private val rows: List<List<String>>,
    override val columnCount: Int,
    override val isTruncatedPreview: Boolean
) : CsvDocumentSession {
    override val totalRows: Int = rows.size

    override val capabilities: RendererCapabilities = RendererCapabilities(
        supportsContinuousScroll = true,
        supportsSearch = true,
        supportsTextSelection = true,
        supportsGoToLine = true
    )

    override val metadata: DocumentMetadataInfo = DocumentMetadataInfo(
        displayName = source.displayName,
        uriString = source.uriString,
        format = format,
        detectedMimeType = format.mimeTypes.firstOrNull(),
        detectionReason = detectionReason,
        sizeBytes = source.sizeBytes,
        isLargeFileMode = isTruncatedPreview,
        extraDetails = buildMap {
            put("Parser", "Apache Commons CSV (streaming)")
            put("Delimiter", when (delimiter) {
                '\t' -> "Tab (\\t)"
                ',' -> "Comma (,)"
                ';' -> "Semicolon (;)"
                '|' -> "Pipe (|)"
                else -> delimiter.toString()
            })
            put("Rows", totalRows.toString())
            put("Columns", columnCount.toString())
            if (isTruncatedPreview) {
                put("Notice", "Truncated at 25,000 rows to protect RAM")
            }
        }
    )

    override suspend fun loadRows(startRow: Int, count: Int): List<List<String>> {
        if (startRow >= rows.size || startRow < 0) return emptyList()
        val end = (startRow + count).coerceAtMost(rows.size)
        return rows.subList(startRow, end)
    }

    override suspend fun search(query: String, maxMatches: Int): List<CsvSearchMatch> = withContext(Dispatchers.Default) {
        if (query.isBlank()) return@withContext emptyList()
        val matches = mutableListOf<CsvSearchMatch>()
        for (rIdx in rows.indices) {
            coroutineContext.ensureActive()
            val row = rows[rIdx]
            for (cIdx in row.indices) {
                if (row[cIdx].contains(query, ignoreCase = true)) {
                    matches.add(
                        CsvSearchMatch(
                            rowIndex = rIdx,
                            columnIndex = cIdx,
                            preview = "Row ${rIdx + 1}, Col ${cIdx + 1}: ${row[cIdx].take(80)}"
                        )
                    )
                    if (matches.size >= maxMatches) return@withContext matches
                }
            }
        }
        matches
    }

    override suspend fun reopenWithDelimiter(newDelimiter: Char): CsvDocumentSession {
        return renderer.openWithDelimiter(source, format, detectionReason, newDelimiter)
    }

    override fun close() = Unit
}
