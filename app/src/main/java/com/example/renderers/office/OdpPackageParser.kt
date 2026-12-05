package com.example.renderers.office

import com.example.core.rendering.NoteParagraph
import com.example.core.rendering.NoteTextRun
import com.example.core.rendering.SpeakerNotesResult
import com.example.core.security.SafeZipInspector
import com.example.core.security.SecureXmlFactory
import com.example.core.security.SecurityLimits
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.util.zip.ZipFile

data class OdpDeckSummary(
    val slideNames: List<String>,
    val notesBySlideIndex: Map<Int, SpeakerNotesResult>,
    val errorMessage: String? = null
)

object OdpPackageParser {
    fun parseDeckAndNotes(zipFile: ZipFile): OdpDeckSummary {
        SafeZipInspector.validateArchiveBounds(zipFile)

        val manifestEntry = zipFile.getEntry("META-INF/manifest.xml")
        if (manifestEntry != null) {
            val manifestText = runCatching {
                SafeZipInspector.readEntryBytesBounded(zipFile, "META-INF/manifest.xml", 512 * 1024L)
                    .toString(Charsets.UTF_8)
            }.getOrDefault("")
            if (manifestText.contains("encryption-data", ignoreCase = true)) {
                return OdpDeckSummary(
                    slideNames = emptyList(),
                    notesBySlideIndex = emptyMap(),
                    errorMessage = "Encrypted ODP presentations are not supported."
                )
            }
        }

        if (zipFile.getEntry("content.xml") == null) {
            return OdpDeckSummary(emptyList(), emptyMap())
        }

        return try {
            parseContentXml(SafeZipInspector.readEntryBytesBounded(zipFile, "content.xml"))
        } catch (e: Exception) {
            OdpDeckSummary(
                slideNames = emptyList(),
                notesBySlideIndex = emptyMap(),
                errorMessage = "Unable to parse ODP notes XML: ${e.message ?: "malformed XML"}"
            )
        }
    }

    private fun parseContentXml(contentBytes: ByteArray): OdpDeckSummary {
        val parser = SecureXmlFactory.createPullParser()
        parser.setInput(ByteArrayInputStream(contentBytes), "UTF-8")

        val slideNames = mutableListOf<String>()
        val notesMap = linkedMapOf<Int, SpeakerNotesResult>()

        var currentSlideIdx = -1
        var insideNotes = false
        var insideNotesFrame = false
        var insideNotesTextBox = false
        var listDepth = 0

        val currentParagraphs = mutableListOf<NoteParagraph>()
        var currentRuns: MutableList<NoteTextRun>? = null
        val textBuf = StringBuilder()
        var collectingText = false
        var nodes = 0
        var event = parser.eventType

        while (event != XmlPullParser.END_DOCUMENT) {
            if (++nodes > SecurityLimits.MAX_XML_NODES) break
            when (event) {
                XmlPullParser.START_TAG -> {
                    val local = parser.name?.substringAfter(':') ?: ""
                    when (local) {
                        "page" -> {
                            currentSlideIdx++
                            val pageName = findAttributeByLocalName(parser, "name")
                                ?.takeIf { it.isNotBlank() }
                                ?: "Slide ${currentSlideIdx + 1}"
                            slideNames.add(pageName)
                            currentParagraphs.clear()
                        }
                        "notes" -> {
                            insideNotes = true
                            currentParagraphs.clear()
                        }
                        "frame" -> if (insideNotes) {
                            val presClass = findAttributeByLocalName(parser, "class")
                            insideNotesFrame = presClass == null || presClass == "notes"
                        }
                        "text-box" -> if (insideNotes && insideNotesFrame) {
                            insideNotesTextBox = true
                        }
                        "list" -> if (insideNotesTextBox) {
                            listDepth++
                        }
                        "p", "h" -> if (insideNotesTextBox) {
                            currentRuns = mutableListOf()
                            collectingText = true
                            textBuf.setLength(0)
                        }
                        "line-break" -> if (currentRuns != null) {
                            if (textBuf.isNotEmpty()) {
                                currentRuns.add(NoteTextRun(textBuf.toString()))
                                textBuf.setLength(0)
                            }
                            currentRuns.add(NoteTextRun("\n"))
                        }
                        "s" -> if (collectingText) {
                            val count = findAttributeByLocalName(parser, "c")?.toIntOrNull() ?: 1
                            repeat(count.coerceAtMost(32)) { textBuf.append(' ') }
                        }
                        "tab" -> if (collectingText) {
                            textBuf.append('\t')
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (collectingText) {
                        textBuf.append(parser.text.orEmpty())
                    }
                }
                XmlPullParser.END_TAG -> {
                    val local = parser.name?.substringAfter(':') ?: ""
                    when (local) {
                        "p", "h" -> if (currentRuns != null) {
                            if (textBuf.isNotEmpty()) {
                                currentRuns.add(NoteTextRun(textBuf.toString()))
                                textBuf.setLength(0)
                            }
                            currentParagraphs.add(
                                NoteParagraph(
                                    runs = currentRuns.toList(),
                                    isBullet = listDepth > 0
                                )
                            )
                            currentRuns = null
                            collectingText = false
                        }
                        "list" -> if (insideNotesTextBox && listDepth > 0) listDepth--
                        "text-box" -> insideNotesTextBox = false
                        "frame" -> insideNotesFrame = false
                        "notes" -> {
                            insideNotes = false
                            val hasContent = currentParagraphs.any { p -> p.runs.any { it.text.isNotBlank() } }
                            if (currentSlideIdx >= 0) {
                                notesMap[currentSlideIdx] = if (hasContent) {
                                    SpeakerNotesResult.Available(
                                        paragraphs = currentParagraphs.toList(),
                                        plainText = currentParagraphs.joinToString("\n") { p ->
                                            (if (p.isBullet) "• " else "") + p.runs.joinToString("") { it.text }
                                        }.trim(),
                                        isRtl = false
                                    )
                                } else {
                                    SpeakerNotesResult.Empty
                                }
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }

        return OdpDeckSummary(slideNames = slideNames, notesBySlideIndex = notesMap)
    }

    private fun findAttributeByLocalName(parser: XmlPullParser, localName: String): String? {
        for (i in 0 until parser.attributeCount) {
            if (parser.getAttributeName(i).substringAfter(':') == localName) {
                return parser.getAttributeValue(i)
            }
        }
        return null
    }
}
