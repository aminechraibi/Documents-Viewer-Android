package com.example.renderers.office

import com.example.core.rendering.NoteParagraph
import com.example.core.rendering.NoteTextRun
import com.example.core.rendering.SpeakerNotesResult
import com.example.core.security.SafeZipInspector
import com.example.core.security.SecureXmlFactory
import com.example.core.security.SecurityLimits
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile

data class PptxSlideDescriptor(
    val slideIndex: Int,
    val slidePartPath: String,
    val notesPartPath: String?
)

data class PptxDeckSummary(
    val slides: List<PptxSlideDescriptor>
)

object PptxPackageParser {
    private const val REL_TYPE_NOTES_SLIDE_SUFFIX = "/notesslide"
    private const val REL_TYPE_SLIDE_SUFFIX = "/slide"

    fun parseDeckStructure(zipFile: ZipFile): PptxDeckSummary {
        SafeZipInspector.validateArchiveBounds(zipFile)

        val presentationBytes = SafeZipInspector.readEntryBytesBounded(zipFile, "ppt/presentation.xml")
        val presRelsPath = "ppt/_rels/presentation.xml.rels"
        val presRels = if (zipFile.getEntry(presRelsPath) != null) {
            parseRelationships(
                basePartPath = "ppt/presentation.xml",
                xmlBytes = SafeZipInspector.readEntryBytesBounded(zipFile, presRelsPath)
            )
        } else {
            emptyMap()
        }

        val orderedRelIds = parsePresentationSlideRelIds(presentationBytes)
        val slidePaths = orderedRelIds.mapNotNull { relId ->
            val rel = presRels[relId] ?: return@mapNotNull null
            if (rel.isExternal) return@mapNotNull null
            if (!rel.type.lowercase().endsWith(REL_TYPE_SLIDE_SUFFIX)) return@mapNotNull null
            rel.resolvedTargetPath
        }

        val descriptors = slidePaths.mapIndexed { index, slidePath ->
            val slideFileName = slidePath.substringAfterLast('/')
            val slideDir = slidePath.substringBeforeLast('/', "")
            val relsPath = if (slideDir.isEmpty()) {
                "_rels/$slideFileName.rels"
            } else {
                "$slideDir/_rels/$slideFileName.rels"
            }

            val notesPath = if (zipFile.getEntry(relsPath) != null) {
                val slideRels = parseRelationships(
                    basePartPath = slidePath,
                    xmlBytes = SafeZipInspector.readEntryBytesBounded(zipFile, relsPath)
                )
                slideRels.values.firstOrNull { rel ->
                    !rel.isExternal &&
                        rel.type.lowercase().endsWith(REL_TYPE_NOTES_SLIDE_SUFFIX) &&
                        rel.resolvedTargetPath != null &&
                        zipFile.getEntry(rel.resolvedTargetPath) != null
                }?.resolvedTargetPath
            } else {
                null
            }

            PptxSlideDescriptor(
                slideIndex = index,
                slidePartPath = slidePath,
                notesPartPath = notesPath
            )
        }

        return PptxDeckSummary(slides = descriptors)
    }

    fun extractNotesForSlide(file: File, slideDescriptor: PptxSlideDescriptor): SpeakerNotesResult {
        val notesPath = slideDescriptor.notesPartPath ?: return SpeakerNotesResult.Empty
        return try {
            ZipFile(file).use { zip ->
                val xmlBytes = SafeZipInspector.readEntryBytesBounded(zip, notesPath)
                parseNotesSlideXml(xmlBytes)
            }
        } catch (e: Exception) {
            SpeakerNotesResult.Error("Failed to extract speaker notes: ${e.message ?: "unknown error"}")
        }
    }

    internal data class OpcRelationship(
        val id: String,
        val type: String,
        val resolvedTargetPath: String?,
        val isExternal: Boolean
    )

    internal fun parseRelationships(basePartPath: String, xmlBytes: ByteArray): Map<String, OpcRelationship> {
        val parser = SecureXmlFactory.createPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        val map = linkedMapOf<String, OpcRelationship>()
        var event = parser.eventType
        var nodes = 0
        while (event != XmlPullParser.END_DOCUMENT) {
            if (++nodes > SecurityLimits.MAX_XML_NODES) break
            if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                val id = parser.getAttributeValue(null, "Id").orEmpty()
                val type = parser.getAttributeValue(null, "Type").orEmpty()
                val target = parser.getAttributeValue(null, "Target").orEmpty()
                val targetMode = parser.getAttributeValue(null, "TargetMode").orEmpty()
                val isExternal = targetMode.equals("External", ignoreCase = true)
                val resolved = if (isExternal) null else SafeZipInspector.resolveRelativePart(basePartPath, target)
                if (id.isNotEmpty()) {
                    map[id] = OpcRelationship(id, type, resolved, isExternal)
                }
            }
            event = parser.next()
        }
        return map
    }

    internal fun parsePresentationSlideRelIds(xmlBytes: ByteArray): List<String> {
        val parser = SecureXmlFactory.createPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        val relIds = mutableListOf<String>()
        var inSlideList = false
        var event = parser.eventType
        var nodes = 0
        while (event != XmlPullParser.END_DOCUMENT) {
            if (++nodes > SecurityLimits.MAX_XML_NODES) break
            when (event) {
                XmlPullParser.START_TAG -> {
                    val local = parser.name?.substringAfter(':') ?: ""
                    if (local == "sldIdLst") {
                        inSlideList = true
                    } else if (inSlideList && local == "sldId") {
                        val rId = parser.getAttributeValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                            ?: parser.getAttributeValue("http://purl.oclc.org/ooxml/officeDocument/relationships", "id")
                            ?: (0 until parser.attributeCount).firstOrNull { idx ->
                                val attrName = parser.getAttributeName(idx).substringAfter(':')
                                val attrNs = parser.getAttributeNamespace(idx).orEmpty()
                                val attrPrefix = parser.getAttributePrefix(idx).orEmpty()
                                attrName == "id" && (attrNs.contains("relationships", ignoreCase = true) || attrPrefix == "r")
                            }?.let { parser.getAttributeValue(it) }
                        if (!rId.isNullOrBlank()) {
                            relIds.add(rId)
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val local = parser.name?.substringAfter(':') ?: ""
                    if (local == "sldIdLst") inSlideList = false
                }
            }
            event = parser.next()
        }
        return relIds
    }

    internal fun parseNotesSlideXml(xmlBytes: ByteArray): SpeakerNotesResult {
        val parser = SecureXmlFactory.createPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        val paragraphs = mutableListOf<NoteParagraph>()
        var insideShape = false
        var shapeIsNotesBody = false
        var shapePlaceholderChecked = false
        var insideTxBody = false

        var currentRuns: MutableList<NoteTextRun>? = null
        var currentParagraphBullet = false
        var currentParagraphBulletChar = "• "
        var currentParagraphRtl = false
        var autoNumberCounter = 0

        var inRun = false
        var runBold = false
        var runItalic = false
        var inTextElement = false
        val textBuffer = StringBuilder()

        var anyRtl = false
        var fallbackDepth = 0
        var nodes = 0
        var event = parser.eventType

        while (event != XmlPullParser.END_DOCUMENT) {
            if (++nodes > SecurityLimits.MAX_XML_NODES) {
                return SpeakerNotesResult.Error("Notes XML exceeds node limit")
            }
            when (event) {
                XmlPullParser.START_TAG -> {
                    val local = parser.name?.substringAfter(':') ?: ""
                    if (local == "Fallback") {
                        fallbackDepth++
                        event = parser.next()
                        continue
                    }
                    if (fallbackDepth > 0) {
                        event = parser.next()
                        continue
                    }
                    when (local) {
                        "sp" -> {
                            insideShape = true
                            shapeIsNotesBody = false
                            shapePlaceholderChecked = false
                            insideTxBody = false
                        }
                        "ph" -> if (insideShape) {
                            shapePlaceholderChecked = true
                            val type = parser.getAttributeValue(null, "type")?.lowercase()
                            val idxAttr = parser.getAttributeValue(null, "idx")
                            // Only accept notes body placeholder (or idx=1 body when type omitted); reject sldImg, sldNum, hdr, ftr, dt
                            shapeIsNotesBody = type == "body" || (type == null && idxAttr == "1")
                        }
                        "txBody" -> if (insideShape && shapeIsNotesBody) {
                            insideTxBody = true
                            autoNumberCounter = 0
                        }
                        "p" -> if (insideTxBody) {
                            currentRuns = mutableListOf()
                            currentParagraphBullet = false
                            currentParagraphBulletChar = "• "
                            currentParagraphRtl = false
                        }
                        "pPr" -> if (currentRuns != null) {
                            val rtl = parser.getAttributeValue(null, "rtl")
                            if (rtl == "1" || rtl.equals("true", ignoreCase = true)) {
                                currentParagraphRtl = true
                                anyRtl = true
                            }
                        }
                        "buChar" -> if (currentRuns != null) {
                            currentParagraphBullet = true
                            val ch = parser.getAttributeValue(null, "char")
                            if (!ch.isNullOrEmpty()) currentParagraphBulletChar = "$ch "
                        }
                        "buAutoNum" -> if (currentRuns != null) {
                            currentParagraphBullet = true
                            autoNumberCounter++
                            currentParagraphBulletChar = "$autoNumberCounter. "
                        }
                        "buNone" -> if (currentRuns != null) {
                            currentParagraphBullet = false
                        }
                        "r" -> if (currentRuns != null) {
                            inRun = true
                            runBold = false
                            runItalic = false
                        }
                        "rPr" -> if (inRun) {
                            val b = parser.getAttributeValue(null, "b")
                            val i = parser.getAttributeValue(null, "i")
                            runBold = b == "1" || b.equals("true", ignoreCase = true)
                            runItalic = i == "1" || i.equals("true", ignoreCase = true)
                        }
                        "t" -> if (inRun || currentRuns != null) {
                            inTextElement = true
                            textBuffer.setLength(0)
                        }
                        "br" -> if (currentRuns != null) {
                            currentRuns.add(NoteTextRun("\n", isBold = false, isItalic = false))
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (fallbackDepth == 0 && inTextElement) {
                        textBuffer.append(parser.text.orEmpty())
                    }
                }
                XmlPullParser.END_TAG -> {
                    val local = parser.name?.substringAfter(':') ?: ""
                    if (local == "Fallback") {
                        if (fallbackDepth > 0) fallbackDepth--
                        event = parser.next()
                        continue
                    }
                    if (fallbackDepth > 0) {
                        event = parser.next()
                        continue
                    }
                    when (local) {
                        "t" -> if (inTextElement) {
                            val content = textBuffer.toString()
                            if (content.isNotEmpty() && currentRuns != null) {
                                currentRuns.add(NoteTextRun(content, isBold = runBold, isItalic = runItalic))
                            }
                            inTextElement = false
                            textBuffer.setLength(0)
                        }
                        "r" -> {
                            inRun = false
                            runBold = false
                            runItalic = false
                        }
                        "p" -> if (currentRuns != null) {
                            val para = NoteParagraph(
                                runs = currentRuns.toList(),
                                isBullet = currentParagraphBullet,
                                bulletPrefix = currentParagraphBulletChar,
                                isRtl = currentParagraphRtl
                            )
                            paragraphs.add(para)
                            currentRuns = null
                        }
                        "txBody" -> insideTxBody = false
                        "sp" -> {
                            insideShape = false
                            shapeIsNotesBody = false
                            shapePlaceholderChecked = false
                            insideTxBody = false
                        }
                    }
                }
            }
            event = parser.next()
        }

        // Trim leading/trailing completely empty paragraphs while preserving internal paragraph breaks
        val hasAnyVisibleText = paragraphs.any { p -> p.runs.any { it.text.isNotBlank() } }
        if (!hasAnyVisibleText) {
            return SpeakerNotesResult.Empty
        }

        val plainText = paragraphs.joinToString("\n") { p ->
            val prefix = if (p.isBullet) p.bulletPrefix else ""
            prefix + p.runs.joinToString("") { it.text }
        }.trim()

        return SpeakerNotesResult.Available(
            paragraphs = paragraphs,
            plainText = plainText,
            isRtl = anyRtl
        )
    }
}
