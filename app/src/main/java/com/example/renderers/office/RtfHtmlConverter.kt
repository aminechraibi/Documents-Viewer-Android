package com.example.renderers.office

import com.example.core.security.HtmlSanitizer
import java.nio.charset.Charset

/**
 * Hardened streaming RTF-to-HTML converter.
 * Skips metadata/control groups ({\*\...}, fonttbl, colortbl, stylesheet, info, pict, object)
 * and renders readable paragraphs, inline formatting (\b, \i, \ul, \strike), Unicode escapes,
 * and RTF tables (\trowd...\cell...\row).
 */
object RtfHtmlConverter {
    private val windows1252: Charset = Charset.forName("windows-1252")
    private const val MAX_RTF_BYTES = 8 * 1024 * 1024
    private const val MAX_OUT_CHARS = 3 * 1024 * 1024

    private data class RtfGroupState(
        var bold: Boolean = false,
        var italic: Boolean = false,
        var underline: Boolean = false,
        var strike: Boolean = false,
        var uc: Int = 1,
        var skipGroup: Boolean = false,
        var skipAfterStar: Boolean = false
    )

    private val skippedDestinations = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "object",
        "header", "footer", "headerl", "headerr", "headerf", "footerl",
        "footerr", "footerf", "fldinst", "listtable", "listoverridetable",
        "revtbl", "rsidtbl", "generator", "xmlnstbl", "datastore", "themedata",
        "colorschememapping", "latentstyles"
    )

    fun convertToSanitizedHtml(rtfBytes: ByteArray, darkTheme: Boolean): String {
        if (rtfBytes.size > MAX_RTF_BYTES) {
            throw IllegalArgumentException("RTF file exceeds 8 MiB offline preview limit.")
        }
        val text = rtfBytes.toString(windows1252)
        val trimmedStart = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (!(trimmedStart.startsWith("{\\rtf", ignoreCase = true) ||
                trimmedStart.startsWith("{\\pard", ignoreCase = true) ||
                trimmedStart.startsWith("{\\trowd", ignoreCase = true))
        ) {
            throw IllegalArgumentException("Not a valid RTF document.")
        }

        val stack = ArrayDeque<RtfGroupState>()
        var state = RtfGroupState()
        val rawBody = StringBuilder()

        var inTable = false
        var inRow = false
        var inCell = false
        val rowCells = mutableListOf<String>()
        val cellBuf = StringBuilder()
        var currentParaBuf = StringBuilder()

        var activeBold = false
        var activeItalic = false
        var activeUnderline = false
        var activeStrike = false

        fun targetBuf(): StringBuilder = if (inCell || inRow) cellBuf else currentParaBuf

        fun syncTags(target: StringBuilder) {
            // Re-sync minimal inline tags only when emitting visible text
            if (activeStrike != state.strike) {
                target.append(if (state.strike) "<s>" else "</s>")
                activeStrike = state.strike
            }
            if (activeUnderline != state.underline) {
                target.append(if (state.underline) "<u>" else "</u>")
                activeUnderline = state.underline
            }
            if (activeItalic != state.italic) {
                target.append(if (state.italic) "<em>" else "</em>")
                activeItalic = state.italic
            }
            if (activeBold != state.bold) {
                target.append(if (state.bold) "<strong>" else "</strong>")
                activeBold = state.bold
            }
        }

        fun closeInlineTags(target: StringBuilder) {
            if (activeBold) { target.append("</strong>"); activeBold = false }
            if (activeItalic) { target.append("</em>"); activeItalic = false }
            if (activeUnderline) { target.append("</u>"); activeUnderline = false }
            if (activeStrike) { target.append("</s>"); activeStrike = false }
        }

        fun flushParagraph() {
            closeInlineTags(currentParaBuf)
            val content = currentParaBuf.toString().trim()
            if (content.isNotEmpty()) {
                if (inTable) {
                    rawBody.append("</tbody></table>")
                    inTable = false
                }
                rawBody.append("<p>").append(content).append("</p>\n")
            }
            currentParaBuf.setLength(0)
        }

        fun appendEscapedText(s: String) {
            if (state.skipGroup || rawBody.length > MAX_OUT_CHARS) return
            val buf = targetBuf()
            syncTags(buf)
            for (ch in s) {
                when (ch) {
                    '&' -> buf.append("&amp;")
                    '<' -> buf.append("&lt;")
                    '>' -> buf.append("&gt;")
                    '"' -> buf.append("&quot;")
                    '\n', '\r' -> Unit
                    else -> if (ch >= ' ' || ch == '\t') buf.append(ch)
                }
            }
        }

        var i = 0
        val len = text.length
        var skipFallbackChars = 0

        while (i < len && rawBody.length < MAX_OUT_CHARS) {
            val c = text[i]
            if (skipFallbackChars > 0 && c != '{' && c != '}' && c != '\\') {
                skipFallbackChars--
                i++
                continue
            }

            when (c) {
                '{' -> {
                    stack.addLast(state.copy())
                    state = state.copy(skipAfterStar = false)
                    skipFallbackChars = 0
                    i++
                }
                '}' -> {
                    if (stack.isNotEmpty()) {
                        state = stack.removeLast()
                    }
                    skipFallbackChars = 0
                    i++
                }
                '\\' -> {
                    if (i + 1 >= len) break
                    val next = text[i + 1]
                    if (!next.isLetter()) {
                        i += 2
                        when (next) {
                            '*' -> {
                                // Only skip destination if this is immediately inside a group
                                state.skipGroup = true
                            }
                            '\\', '{', '}' -> {
                                if (skipFallbackChars > 0) skipFallbackChars-- else appendEscapedText(next.toString())
                            }
                            '~' -> if (!state.skipGroup) appendEscapedText("\u00A0")
                            '_' -> if (!state.skipGroup) appendEscapedText("-")
                            '\'' -> {
                                if (i + 1 < len) {
                                    val hex = text.substring(i, i + 2)
                                    i += 2
                                    if (skipFallbackChars > 0) {
                                        skipFallbackChars--
                                    } else if (!state.skipGroup) {
                                        val code = hex.toIntOrNull(16)
                                        if (code != null) {
                                            val decoded = String(byteArrayOf(code.toByte()), windows1252)
                                            appendEscapedText(decoded)
                                        }
                                    }
                                }
                            }
                            '\r', '\n' -> {
                                if (!state.skipGroup) {
                                    if (inRow) {
                                        if (cellBuf.isNotEmpty()) targetBuf().append("<br/>")
                                    } else {
                                        flushParagraph()
                                    }
                                }
                            }
                        }
                        continue
                    }

                    // Control word
                    var j = i + 1
                    while (j < len && text[j].isLetter()) j++
                    val word = text.substring(i + 1, j)
                    var param: Int? = null
                    if (j < len && (text[j] == '-' || text[j].isDigit())) {
                        val pStart = j
                        if (text[j] == '-') j++
                        while (j < len && text[j].isDigit()) j++
                        param = text.substring(pStart, j).toIntOrNull()
                    }
                    if (j < len && text[j] == ' ') j++
                    i = j

                    if (word in skippedDestinations) {
                        state.skipGroup = true
                        continue
                    }
                    if (state.skipGroup) continue

                    when (word) {
                        "b" -> state.bold = (param != 0)
                        "i" -> state.italic = (param != 0)
                        "ul" -> state.underline = (param != 0)
                        "ulnone" -> state.underline = false
                        "strike" -> state.strike = (param != 0)
                        "plain" -> {
                            state.bold = false
                            state.italic = false
                            state.underline = false
                            state.strike = false
                        }
                        "uc" -> state.uc = (param ?: 1).coerceIn(0, 8)
                        "u" -> {
                            val code = param ?: 0
                            val cp = if (code < 0) 65536 + code else code
                            if (cp in 32..0x10FFFF) {
                                appendEscapedText(String(Character.toChars(cp)))
                            }
                            skipFallbackChars = state.uc
                        }
                        "par" -> {
                            if (inRow || inCell) {
                                if (cellBuf.isNotEmpty()) cellBuf.append("<br/>")
                            } else {
                                flushParagraph()
                            }
                        }
                        "line" -> {
                            closeInlineTags(targetBuf())
                            targetBuf().append("<br/>")
                        }
                        "tab" -> appendEscapedText("    ")
                        "emdash" -> appendEscapedText("—")
                        "endash" -> appendEscapedText("–")
                        "lquote" -> appendEscapedText("‘")
                        "rquote" -> appendEscapedText("’")
                        "ldblquote" -> appendEscapedText("“")
                        "rdblquote" -> appendEscapedText("”")
                        "bullet" -> appendEscapedText("• ")
                        "trowd" -> {
                            flushParagraph()
                            inRow = true
                            inCell = true
                            rowCells.clear()
                            cellBuf.setLength(0)
                        }
                        "cell" -> {
                            closeInlineTags(cellBuf)
                            rowCells.add(cellBuf.toString().trim())
                            cellBuf.setLength(0)
                            inCell = true
                        }
                        "row" -> {
                            closeInlineTags(cellBuf)
                            if (cellBuf.isNotEmpty()) {
                                rowCells.add(cellBuf.toString().trim())
                                cellBuf.setLength(0)
                            }
                            if (rowCells.isNotEmpty()) {
                                if (!inTable) {
                                    rawBody.append("<table><tbody>\n")
                                    inTable = true
                                }
                                rawBody.append("<tr>")
                                for (cell in rowCells) {
                                    rawBody.append("<td>").append(cell.ifEmpty { "&nbsp;" }).append("</td>")
                                }
                                rawBody.append("</tr>\n")
                            }
                            rowCells.clear()
                            inRow = false
                            inCell = false
                        }
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    val start = i
                    while (i < len && text[i] != '\\' && text[i] != '{' && text[i] != '}' && text[i] != '\r' && text[i] != '\n') {
                        i++
                    }
                    appendEscapedText(text.substring(start, i))
                }
            }
        }

        flushParagraph()
        if (inTable) {
            rawBody.append("</tbody></table>")
        }

        val finalFragment = if (rawBody.isBlank()) {
            "<p><em>No readable text content found in this RTF document.</em></p>"
        } else {
            rawBody.toString()
        }
        return HtmlSanitizer.sanitizeToOfflineDocument(finalFragment, darkTheme)
    }
}
