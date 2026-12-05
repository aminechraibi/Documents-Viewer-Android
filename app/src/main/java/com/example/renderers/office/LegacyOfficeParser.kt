package com.example.renderers.office

import com.example.core.rendering.NoteParagraph
import com.example.core.rendering.NoteTextRun
import com.example.core.rendering.SpeakerNotesProvider
import com.example.core.rendering.SpeakerNotesResult
import com.example.core.security.HtmlSanitizer
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

data class LegacyPptDeck(
    val slideNames: List<String>,
    val slidesHtml: List<String>,
    val notesBySlideIndex: Map<Int, SpeakerNotesResult>
) {
    fun toNotesProvider(): SpeakerNotesProvider = object : SpeakerNotesProvider {
        override suspend fun getNotesForSlide(slideIndex: Int): SpeakerNotesResult {
            return notesBySlideIndex[slideIndex] ?: SpeakerNotesResult.Empty
        }
    }
}

/**
 * Pure-Kotlin offline parser for legacy MS-CFB OLE2 binary formats (.doc Word 97-2003 & .ppt PowerPoint 97-2003).
 * Extracts real paragraphs/tables and slides/notes while rejecting password-protected or pre-97 binaries honestly.
 */
object LegacyOfficeParser {
    private val windows1252: Charset = Charset.forName("windows-1252")
    private const val MAX_EXTRACTED_CHARS = 2 * 1024 * 1024

    fun extractDocToSanitizedHtml(bytes: ByteArray, darkTheme: Boolean): String {
        val cfb = CompoundFileReader.open(bytes)
        val wordDoc = cfb.readStream("WordDocument")
            ?: throw IOException("Missing WordDocument stream in .doc file.")
        if (wordDoc.size < 512) {
            throw IOException("Corrupt WordDocument FIB header.")
        }

        val bb = ByteBuffer.wrap(wordDoc).order(ByteOrder.LITTLE_ENDIAN)
        val wIdent = bb.getShort(0).toInt() and 0xFFFF
        val nFib = bb.getShort(2).toInt() and 0xFFFF
        if (wIdent != 0xA5EC) {
            throw IOException("Unsupported Word binary signature (0x${wIdent.toString(16)}).")
        }
        if (nFib < 0x00C0) {
            throw IOException("Pre-Word 97 binary .doc formats (nFib=0x${nFib.toString(16)}) are not supported.")
        }

        val flags = bb.getShort(10).toInt() and 0xFFFF
        val fEncrypted = (flags and 0x0100) != 0
        if (fEncrypted) {
            throw IOException("Password-protected .doc documents are not supported.")
        }
        val fWhichTblStm = (flags and 0x0200) != 0
        val tableStreamName = if (fWhichTblStm) "1Table" else "0Table"
        val tableStream = cfb.readStream(tableStreamName)
            ?: throw IOException("Missing $tableStreamName stream in .doc document.")

        // ccpText is at FibRgLw97 offset 0x004C in WordDocument
        val ccpText = if (wordDoc.size >= 0x50) bb.getInt(0x4C).coerceAtLeast(0) else Int.MAX_VALUE

        // FibRgFcLcb97 begins at offset 0x009A; fcClx is pair #33 -> 0x01A2, lcbClx -> 0x01A6
        val extractedText = if (wordDoc.size >= 0x01AA) {
            val fcClx = bb.getInt(0x01A2)
            val lcbClx = bb.getInt(0x01A6)
            if (fcClx >= 0 && lcbClx > 0 && fcClx + lcbClx <= tableStream.size) {
                extractDocTextFromClx(wordDoc, tableStream, fcClx, lcbClx, ccpText)
            } else {
                ""
            }
        } else {
            ""
        }

        val htmlBody = formatWordTextToHtml(extractedText)
        return HtmlSanitizer.sanitizeToOfflineDocument(htmlBody, darkTheme)
    }

    private fun extractDocTextFromClx(
        wordDoc: ByteArray,
        tableStream: ByteArray,
        fcClx: Int,
        lcbClx: Int,
        ccpText: Int
    ): String {
        val tbb = ByteBuffer.wrap(tableStream).order(ByteOrder.LITTLE_ENDIAN)
        var pos = fcClx
        val end = fcClx + lcbClx
        // Skip optional Prc (0x01) blocks until Pcdt (0x02)
        while (pos < end) {
            val clxt = tableStream[pos].toInt() and 0xFF
            if (clxt == 0x01) {
                if (pos + 3 > end) return ""
                val cbGrpprl = tbb.getShort(pos + 1).toInt() and 0xFFFF
                pos += 3 + cbGrpprl
            } else if (clxt == 0x02) {
                if (pos + 5 > end) return ""
                val lcb = tbb.getInt(pos + 1)
                val plcStart = pos + 5
                if (lcb <= 4 || plcStart + lcb > tableStream.size) return ""
                // PlcPcd: (n + 1) CPs of 4 bytes + n PCDs of 8 bytes => lcb = 4 + 12 * n
                val n = (lcb - 4) / 12
                if (n <= 0) return ""
                val pcdBase = plcStart + (n + 1) * 4
                val out = StringBuilder()
                val targetMaxCp = ccpText.coerceAtMost(MAX_EXTRACTED_CHARS)

                for (i in 0 until n) {
                    val cpStart = tbb.getInt(plcStart + i * 4)
                    val cpEnd = tbb.getInt(plcStart + (i + 1) * 4)
                    if (cpStart >= targetMaxCp) break
                    val clippedEnd = cpEnd.coerceAtMost(targetMaxCp)
                    val charCount = clippedEnd - cpStart
                    if (charCount <= 0) continue

                    val fcCompressed = tbb.getInt(pcdBase + i * 8 + 2)
                    val isCompressed = (fcCompressed and 0x4000_0000) != 0
                    if (isCompressed) {
                        val byteOffset = (fcCompressed and 0x3FFF_FFFF) ushr 1
                        if (byteOffset in 0 until wordDoc.size) {
                            val avail = (wordDoc.size - byteOffset).coerceAtMost(charCount)
                            out.append(String(wordDoc, byteOffset, avail, windows1252))
                        }
                    } else {
                        val byteOffset = fcCompressed and 0x3FFF_FFFF
                        val byteCount = charCount * 2
                        if (byteOffset in 0 until wordDoc.size) {
                            val avail = (wordDoc.size - byteOffset).coerceAtMost(byteCount)
                            val evenAvail = avail - (avail % 2)
                            if (evenAvail > 0) {
                                out.append(String(wordDoc, byteOffset, evenAvail, Charsets.UTF_16LE))
                            }
                        }
                    }
                    if (out.length >= MAX_EXTRACTED_CHARS) break
                }
                return out.toString()
            } else {
                break
            }
        }
        return ""
    }

    private fun formatWordTextToHtml(raw: String): String {
        if (raw.isBlank()) {
            return "<p><em>No readable text content found in this legacy .doc file.</em></p>"
        }
        val sb = StringBuilder()
        var inFieldCode = false
        val cleaned = StringBuilder()
        for (ch in raw) {
            when (ch) {
                '\u0013' -> inFieldCode = true
                '\u0014' -> inFieldCode = false
                '\u0015' -> inFieldCode = false
                '\u0001', '\u0002', '\u0005', '\u0008' -> Unit
                '\u000B' -> if (!inFieldCode) cleaned.append('\n')
                '\u000C' -> if (!inFieldCode) cleaned.append('\r')
                else -> if (!inFieldCode) cleaned.append(ch)
            }
        }

        // Convert Word paragraphs (\r) and cell markers (\u0007) cleanly
        val segments = cleaned.toString().split('\r')
        var inTable = false
        val currentRowCells = mutableListOf<String>()
        val cellAccum = StringBuilder()

        fun flushTableIfOpen() {
            if (inTable) {
                sb.append("</tbody></table>\n")
                inTable = false
            }
        }

        for (seg in segments) {
            if (seg.contains('\u0007')) {
                val parts = seg.split('\u0007')
                for (pIdx in parts.indices) {
                    val part = parts[pIdx]
                    if (pIdx == parts.lastIndex && part.isEmpty()) {
                        // End of table row (\u0007\r or trailing \u0007 cell terminator)
                        if (currentRowCells.isNotEmpty()) {
                            if (!inTable) {
                                sb.append("<table><tbody>\n")
                                inTable = true
                            }
                            sb.append("<tr>")
                            for (cell in currentRowCells) {
                                sb.append("<td>").append(escapeAndBreaks(cell.ifBlank { "\u00A0" })).append("</td>")
                            }
                            sb.append("</tr>\n")
                            currentRowCells.clear()
                        }
                    } else {
                        if (cellAccum.isNotEmpty()) cellAccum.append('\n')
                        cellAccum.append(part)
                        if (pIdx < parts.lastIndex) {
                            currentRowCells.add(cellAccum.toString().trim())
                            cellAccum.setLength(0)
                        }
                    }
                }
            } else {
                if (currentRowCells.isNotEmpty() || cellAccum.isNotEmpty()) {
                    cellAccum.append(seg)
                    currentRowCells.add(cellAccum.toString().trim())
                    cellAccum.setLength(0)
                } else {
                    flushTableIfOpen()
                    val trimmed = seg.trim()
                    if (trimmed.isNotEmpty()) {
                        sb.append("<p>").append(escapeAndBreaks(trimmed)).append("</p>\n")
                    }
                }
            }
        }
        flushTableIfOpen()

        return if (sb.isBlank()) {
            "<p><em>No readable text content found in this legacy .doc file.</em></p>"
        } else {
            sb.toString()
        }
    }

    fun parsePptDeck(bytes: ByteArray, darkTheme: Boolean): LegacyPptDeck {
        val cfb = CompoundFileReader.open(bytes)
        if (cfb.hasStream("EncryptedSummary")) {
            throw IOException("Password-protected .ppt presentations are not supported.")
        }
        val pptBytes = cfb.readStream("PowerPoint Document")
            ?: throw IOException("Missing PowerPoint Document stream in .ppt file.")

        val docSlides = mutableListOf<MutableList<String>>()
        val notesListsText = mutableListOf<MutableList<String>>()
        val slideTextMap = linkedMapOf<Int, MutableList<String>>() // psrId / order
        val containerNotes = mutableListOf<String>()

        var latestDocStart = -1
        var latestDocEnd = -1
        val bb = ByteBuffer.wrap(pptBytes).order(ByteOrder.LITTLE_ENDIAN)

        // Find the last top-level Document container (0x03E8) to reflect latest UserEdit
        var pos = 0
        while (pos + 8 <= pptBytes.size) {
            val verInst = bb.getShort(pos).toInt() and 0xFFFF
            val recType = bb.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = bb.getInt(pos + 4).coerceAtLeast(0)
            val bodyStart = pos + 8
            val bodyEnd = (bodyStart + recLen).coerceAtMost(pptBytes.size)
            if (recType == 0x03E8 && (verInst and 0xF) == 0xF) {
                latestDocStart = bodyStart
                latestDocEnd = bodyEnd
            } else if (recType == 0x03F0 && (verInst and 0xF) == 0xF) {
                // Notes container: collect any freeform text atoms in notes frames
                val noteTexts = collectTextAtomsRecursive(pptBytes, bb, bodyStart, bodyEnd, 0)
                if (noteTexts.isNotEmpty()) {
                    containerNotes.add(noteTexts.joinToString("\n"))
                }
            } else if (recType == 0x03EE && (verInst and 0xF) == 0xF) {
                // Top-level Slide container (excludes MainMaster 0x03F8)
                val psrTexts = collectClientTextboxTexts(pptBytes, bb, bodyStart, bodyEnd, 0)
                if (psrTexts.isNotEmpty()) {
                    slideTextMap[slideTextMap.size] = psrTexts.toMutableList()
                }
            }
            if (bodyEnd <= pos) break
            pos = bodyEnd
        }

        if (latestDocStart >= 0) {
            parseDocumentContainer(
                data = pptBytes,
                bb = bb,
                start = latestDocStart,
                end = latestDocEnd,
                outSlides = docSlides,
                outNotes = notesListsText
            )
        }

        val totalSlides = maxOf(docSlides.size, slideTextMap.size)
        if (totalSlides == 0) {
            return LegacyPptDeck(
                slideNames = emptyList(),
                slidesHtml = emptyList(),
                notesBySlideIndex = emptyMap()
            )
        }

        val slideNames = (1..totalSlides).map { "Slide $it" }
        val slidesHtml = ArrayList<String>(totalSlides)
        val notesMap = linkedMapOf<Int, SpeakerNotesResult>()

        for (idx in 0 until totalSlides) {
            val fromList = docSlides.getOrNull(idx).orEmpty()
            val fromContainer = slideTextMap[idx].orEmpty()
            val merged = LinkedHashSet<String>()
            for (t in fromList) if (t.isNotBlank()) merged.add(t.trim())
            for (t in fromContainer) if (t.isNotBlank()) merged.add(t.trim())

            val html = buildString {
                append("<h2>Slide ").append(idx + 1).append("</h2>")
                if (merged.isEmpty()) {
                    append("<p><em>(No text elements extracted on this slide)</em></p>")
                } else {
                    merged.forEachIndexed { lineIdx, block ->
                        val escaped = escapeAndBreaks(block)
                        if (lineIdx == 0) {
                            append("<h3>").append(escaped).append("</h3>\n")
                        } else {
                            append("<p>").append(escaped).append("</p>\n")
                        }
                    }
                }
            }
            slidesHtml.add(HtmlSanitizer.sanitizeToOfflineDocument(html, darkTheme))

            val noteLines = notesListsText.getOrNull(idx).orEmpty().filter { it.isNotBlank() }
                .ifEmpty { containerNotes.getOrNull(idx)?.let { listOf(it) } ?: emptyList() }
            if (noteLines.isNotEmpty()) {
                val paragraphs = noteLines.flatMap { block ->
                    block.split('\r', '\n')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .map { line -> NoteParagraph(runs = listOf(NoteTextRun(line))) }
                }
                if (paragraphs.isNotEmpty()) {
                    notesMap[idx] = SpeakerNotesResult.Available(
                        paragraphs = paragraphs,
                        plainText = paragraphs.joinToString("\n") { p -> p.runs.joinToString("") { it.text } },
                        isRtl = false
                    )
                }
            }
        }

        return LegacyPptDeck(
            slideNames = slideNames,
            slidesHtml = slidesHtml,
            notesBySlideIndex = notesMap
        )
    }

    private fun parseDocumentContainer(
        data: ByteArray,
        bb: ByteBuffer,
        start: Int,
        end: Int,
        outSlides: MutableList<MutableList<String>>,
        outNotes: MutableList<MutableList<String>>
    ) {
        var pos = start
        while (pos + 8 <= end) {
            val verInst = bb.getShort(pos).toInt() and 0xFFFF
            val ver = verInst and 0xF
            val inst = verInst ushr 4
            val recType = bb.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = bb.getInt(pos + 4).coerceAtLeast(0)
            val bodyStart = pos + 8
            val bodyEnd = (bodyStart + recLen).coerceAtMost(end)

            if (recType == 0x0FF0 && ver == 0xF) {
                // inst == 0 -> Slides, inst == 2 -> Notes (ignore inst == 1 Masters)
                if (inst == 0) {
                    parseSlideListWithText(data, bb, bodyStart, bodyEnd, outSlides)
                } else if (inst == 2) {
                    parseSlideListWithText(data, bb, bodyStart, bodyEnd, outNotes)
                }
            }
            if (bodyEnd <= pos) break
            pos = bodyEnd
        }
    }

    private fun parseSlideListWithText(
        data: ByteArray,
        bb: ByteBuffer,
        start: Int,
        end: Int,
        targetList: MutableList<MutableList<String>>
    ) {
        var pos = start
        var currentSlideTexts: MutableList<String>? = null
        while (pos + 8 <= end) {
            val recType = bb.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = bb.getInt(pos + 4).coerceAtLeast(0)
            val bodyStart = pos + 8
            val bodyEnd = (bodyStart + recLen).coerceAtMost(end)

            when (recType) {
                0x03F3 -> {
                    currentSlideTexts = mutableListOf()
                    targetList.add(currentSlideTexts)
                }
                0x0FA0 -> {
                    val txt = decodeUtf16Clean(data, bodyStart, bodyEnd)
                    if (txt.isNotBlank()) currentSlideTexts?.add(txt)
                }
                0x0FA8 -> {
                    val txt = decodeCp1252Clean(data, bodyStart, bodyEnd)
                    if (txt.isNotBlank()) currentSlideTexts?.add(txt)
                }
            }
            if (bodyEnd <= pos) break
            pos = bodyEnd
        }
    }

    private fun collectClientTextboxTexts(
        data: ByteArray,
        bb: ByteBuffer,
        start: Int,
        end: Int,
        depth: Int
    ): List<String> {
        if (depth > 8) return emptyList()
        val res = mutableListOf<String>()
        var pos = start
        while (pos + 8 <= end) {
            val verInst = bb.getShort(pos).toInt() and 0xFFFF
            val ver = verInst and 0xF
            val recType = bb.getShort(pos + 2).toInt() and 0xFFFF
            val recLen = bb.getInt(pos + 4).coerceAtLeast(0)
            val bodyStart = pos + 8
            val bodyEnd = (bodyStart + recLen).coerceAtMost(end)

            when (recType) {
                0x0FA0 -> {
                    val t = decodeUtf16Clean(data, bodyStart, bodyEnd)
                    if (t.isNotBlank()) res.add(t)
                }
                0x0FA8 -> {
                    val t = decodeCp1252Clean(data, bodyStart, bodyEnd)
                    if (t.isNotBlank()) res.add(t)
                }
                else -> if (ver == 0xF) {
                    res.addAll(collectClientTextboxTexts(data, bb, bodyStart, bodyEnd, depth + 1))
                }
            }
            if (bodyEnd <= pos) break
            pos = bodyEnd
        }
        return res
    }

    private fun collectTextAtomsRecursive(
        data: ByteArray,
        bb: ByteBuffer,
        start: Int,
        end: Int,
        depth: Int
    ): List<String> = collectClientTextboxTexts(data, bb, start, end, depth)

    private fun decodeUtf16Clean(data: ByteArray, start: Int, end: Int): String {
        val len = (end - start).coerceAtLeast(0)
        val even = len - (len % 2)
        if (even <= 0) return ""
        return String(data, start, even, Charsets.UTF_16LE)
            .replace('\u000B', '\n')
            .replace('\r', '\n')
            .trim()
    }

    private fun decodeCp1252Clean(data: ByteArray, start: Int, end: Int): String {
        val len = (end - start).coerceAtLeast(0)
        if (len <= 0) return ""
        return String(data, start, len, windows1252)
            .replace('\u000B', '\n')
            .replace('\r', '\n')
            .trim()
    }

    private fun escapeAndBreaks(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\n' -> sb.append("<br/>")
                else -> if (ch >= ' ' || ch == '\t') sb.append(ch)
            }
        }
        return sb.toString()
    }
}
