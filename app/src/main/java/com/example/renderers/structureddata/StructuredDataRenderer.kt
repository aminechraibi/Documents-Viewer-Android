package com.example.renderers.structureddata

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.RendererCapabilities
import com.example.core.model.UserPreferences
import com.example.core.rendering.DocumentRenderer
import com.example.core.rendering.DocumentSession
import com.example.core.rendering.StructuredDataDocumentSession
import com.example.core.rendering.StructuredTreeNode
import com.example.core.security.SafeZipInspector
import com.example.core.security.SecureXmlFactory
import com.example.core.security.SecurityLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

class StructuredDataRenderer(
    private val context: Context
) : DocumentRenderer {
    override val rendererId: String = "structured_data"
    override val displayName: String = "JSON, XML, YAML & TOML Viewer"
    override val supportedFormats: Set<DocumentFormat> = setOf(
        DocumentFormat.JSON,
        DocumentFormat.JSONL,
        DocumentFormat.XML,
        DocumentFormat.YAML,
        DocumentFormat.TOML
    )

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    override suspend fun openSession(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        initialPosition: ReadingPosition,
        preferences: UserPreferences
    ): DocumentSession = withContext(Dispatchers.IO) {
        val thresholdBytes = (preferences.largeFileThresholdMb.coerceAtLeast(1)) * 1024L * 1024L
        val isLargeFile = source.sizeBytes > thresholdBytes
        val maxRead = thresholdBytes.coerceAtMost(4L * 1024L * 1024L)
        val uri = Uri.parse(source.uriString)

        val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val buf = ByteArray(maxRead.toInt())
            var offset = 0
            while (offset < buf.size) {
                val read = stream.read(buf, offset, buf.size - offset)
                if (read <= 0) break
                offset += read
            }
            buf.copyOf(offset)
        } ?: ByteArray(0)
        val rawSource = decodeTextWithBom(rawBytes)

        if (isLargeFile) {
            return@withContext StructuredSessionImpl(
                source = source,
                format = format,
                detectionReason = detectionReason,
                rawSource = rawSource,
                prettySource = null,
                rootNodes = emptyList(),
                isLargeFileMode = true,
                parseError = "File exceeds ${preferences.largeFileThresholdMb} MiB; showing bounded raw preview."
            )
        }

        when (format) {
            DocumentFormat.JSON -> parseJsonDocument(source, format, detectionReason, rawSource)
            DocumentFormat.JSONL -> parseJsonLinesDocument(source, format, detectionReason, rawSource)
            DocumentFormat.XML -> parseXmlDocument(source, format, detectionReason, rawSource)
            DocumentFormat.YAML, DocumentFormat.TOML -> parseKeyValueOutline(source, format, detectionReason, rawSource)
            else -> StructuredSessionImpl(source, format, detectionReason, rawSource, null, emptyList(), false, null)
        }
    }

    private fun parseJsonDocument(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        rawSource: String
    ): StructuredDataDocumentSession {
        var parseError: String? = null
        val nodes = mutableListOf<StructuredTreeNode>()
        var nodeCount = 0

        try {
            JsonReader(StringReader(rawSource)).use { reader ->
                reader.isLenient = false
                fun readNode(key: String, depth: Int): StructuredTreeNode {
                    nodeCount++
                    if (nodeCount > SecurityLimits.MAX_JSON_NODES) {
                        return StructuredTreeNode(key, "… (node limit reached)", "Truncated")
                    }
                    if (depth > SecurityLimits.MAX_TREE_DEPTH) {
                        reader.skipValue()
                        return StructuredTreeNode(key, "… (max depth ${SecurityLimits.MAX_TREE_DEPTH})", "Truncated")
                    }
                    return when (reader.peek()) {
                        JsonToken.BEGIN_OBJECT -> {
                            reader.beginObject()
                            val children = mutableListOf<StructuredTreeNode>()
                            while (reader.hasNext() && nodeCount <= SecurityLimits.MAX_JSON_NODES) {
                                val childName = reader.nextName()
                                children.add(readNode(childName, depth + 1))
                            }
                            if (reader.hasNext()) {
                                while (reader.hasNext()) {
                                    reader.nextName()
                                    reader.skipValue()
                                }
                            }
                            reader.endObject()
                            StructuredTreeNode(key, "{${children.size} keys}", "Object", children)
                        }
                        JsonToken.BEGIN_ARRAY -> {
                            reader.beginArray()
                            val children = mutableListOf<StructuredTreeNode>()
                            var idx = 0
                            while (reader.hasNext() && nodeCount <= SecurityLimits.MAX_JSON_NODES) {
                                children.add(readNode("[$idx]", depth + 1))
                                idx++
                            }
                            while (reader.hasNext()) reader.skipValue()
                            reader.endArray()
                            StructuredTreeNode(key, "[${children.size} items]", "Array", children)
                        }
                        JsonToken.STRING -> StructuredTreeNode(key, "\"${reader.nextString().take(160)}\"", "String")
                        JsonToken.NUMBER -> StructuredTreeNode(key, reader.nextString(), "Number")
                        JsonToken.BOOLEAN -> StructuredTreeNode(key, reader.nextBoolean().toString(), "Boolean")
                        JsonToken.NULL -> {
                            reader.nextNull()
                            StructuredTreeNode(key, "null", "Null")
                        }
                        else -> {
                            reader.skipValue()
                            StructuredTreeNode(key, "", "Unknown")
                        }
                    }
                }
                if (rawSource.isNotBlank()) {
                    nodes.add(readNode("root", 0))
                }
            }
        } catch (e: Exception) {
            parseError = "JSON parse error: ${e.message}"
        }

        val pretty = if (parseError == null && rawSource.length <= 512_000) {
            runCatching {
                val elem: JsonElement = Json.parseToJsonElement(rawSource)
                prettyJson.encodeToString(JsonElement.serializer(), elem)
            }.getOrNull()
        } else null

        return StructuredSessionImpl(source, format, detectionReason, rawSource, pretty, nodes, false, parseError)
    }

    private fun parseJsonLinesDocument(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        rawSource: String
    ): StructuredDataDocumentSession {
        val nodes = mutableListOf<StructuredTreeNode>()
        var error: String? = null
        rawSource.lineSequence().take(500).forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.isNotEmpty()) {
                val valid = runCatching {
                    JsonReader(StringReader(trimmed)).use { reader ->
                        reader.isLenient = false
                        reader.skipValue()
                        reader.peek() == JsonToken.END_DOCUMENT
                    }
                }.getOrDefault(false)
                if (!valid && error == null) {
                    error = "Line ${idx + 1} is not valid JSON"
                }
                nodes.add(
                    StructuredTreeNode(
                        key = "Line ${idx + 1}",
                        valuePreview = trimmed.take(120),
                        typeLabel = if (valid) "JSON" else "Invalid"
                    )
                )
            }
        }
        return StructuredSessionImpl(source, format, detectionReason, rawSource, null, nodes, false, error)
    }

    private fun parseXmlDocument(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        rawSource: String
    ): StructuredDataDocumentSession {
        val rootChildren = mutableListOf<StructuredTreeNode>()
        var parseError: String? = null

        try {
            val parser = SecureXmlFactory.createPullParser()
            parser.setInput(StringReader(rawSource))
            val stack = ArrayDeque<MutableNodeBuilder>()
            var nodesSeen = 0
            var event = parser.eventType

            while (event != XmlPullParser.END_DOCUMENT) {
                if (nodesSeen > SecurityLimits.MAX_XML_NODES) {
                    parseError = "XML node limit reached (${SecurityLimits.MAX_XML_NODES})"
                    break
                }
                when (event) {
                    XmlPullParser.START_TAG -> {
                        nodesSeen++
                        if (stack.size >= SecurityLimits.MAX_TREE_DEPTH) {
                            parseError = "XML nesting exceeds depth limit (${SecurityLimits.MAX_TREE_DEPTH})"
                            break
                        }
                        val attrs = (0 until parser.attributeCount).joinToString(" ") { i ->
                            "${parser.getAttributeName(i)}=\"${parser.getAttributeValue(i)}\""
                        }
                        stack.addLast(MutableNodeBuilder(parser.name ?: "element", attrs))
                    }
                    XmlPullParser.TEXT -> {
                        val txt = parser.text?.trim().orEmpty()
                        if (txt.isNotEmpty() && stack.isNotEmpty()) {
                            stack.last().text.append(txt).append(' ')
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val completed = stack.removeLastOrNull()
                        if (completed != null) {
                            val built = completed.build()
                            if (stack.isNotEmpty()) {
                                stack.last().children.add(built)
                            } else {
                                rootChildren.add(built)
                            }
                        }
                    }
                }
                event = parser.next()
            }
        } catch (e: Exception) {
            parseError = "XML parse error: ${e.message}"
        }

        return StructuredSessionImpl(source, format, detectionReason, rawSource, null, rootChildren, false, parseError)
    }

    private fun parseKeyValueOutline(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        rawSource: String
    ): StructuredDataDocumentSession {
        // Safe line-based outline without invoking any YAML constructor/deserializer
        val nodes = mutableListOf<StructuredTreeNode>()
        rawSource.lineSequence().take(1000).forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                val colonIdx = trimmed.indexOf(':')
                val eqIdx = trimmed.indexOf('=')
                val sep = when {
                    colonIdx > 0 -> colonIdx
                    eqIdx > 0 -> eqIdx
                    else -> -1
                }
                if (sep > 0) {
                    val k = trimmed.substring(0, sep).trim()
                    val v = trimmed.substring(sep + 1).trim()
                    nodes.add(StructuredTreeNode(k, v.ifEmpty { "(section)" }, "L${idx + 1}"))
                }
            }
        }
        return StructuredSessionImpl(source, format, detectionReason, rawSource, null, nodes, false, null)
    }

    private fun decodeTextWithBom(bytes: ByteArray): String {
        return when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            else -> bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        }
    }

    private class MutableNodeBuilder(
        val name: String,
        val attrs: String
    ) {
        val text = StringBuilder()
        val children = mutableListOf<StructuredTreeNode>()

        fun build(): StructuredTreeNode {
            val preview = buildString {
                if (attrs.isNotBlank()) append(attrs.take(80))
                val txt = text.toString().trim()
                if (txt.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(txt.take(100))
                }
            }.ifEmpty { if (children.isNotEmpty()) "${children.size} child node(s)" else "(empty)" }
            return StructuredTreeNode(
                key = "<$name>",
                valuePreview = preview,
                typeLabel = if (children.isEmpty()) "Element" else "${children.size} children",
                children = children
            )
        }
    }
}

private class StructuredSessionImpl(
    override val source: DocumentSource,
    override val format: DocumentFormat,
    detectionReason: String,
    override val rawSource: String,
    override val prettySource: String?,
    override val rootNodes: List<StructuredTreeNode>,
    override val isLargeFileMode: Boolean,
    override val parseError: String?
) : StructuredDataDocumentSession {
    override val capabilities: RendererCapabilities = RendererCapabilities(
        supportsContinuousScroll = true,
        supportsSearch = true,
        supportsTextSelection = true,
        supportsTreeView = rootNodes.isNotEmpty(),
        supportsSourceToggle = true,
        supportsWordWrap = true
    )

    override val metadata: DocumentMetadataInfo = DocumentMetadataInfo(
        displayName = source.displayName,
        uriString = source.uriString,
        format = format,
        detectedMimeType = format.mimeTypes.firstOrNull(),
        detectionReason = detectionReason,
        sizeBytes = source.sizeBytes,
        isLargeFileMode = isLargeFileMode,
        extraDetails = buildMap {
            put("Parser", when (format) {
                DocumentFormat.JSON, DocumentFormat.JSONL -> "Android streaming JsonReader"
                DocumentFormat.XML -> "Hardened XmlPullParser (DTD/entities disabled)"
                else -> "Safe read-only structural outline (no code/object execution)"
            })
            if (parseError != null) put("Parser Notice", parseError)
        }
    )

    override fun close() = Unit
}
