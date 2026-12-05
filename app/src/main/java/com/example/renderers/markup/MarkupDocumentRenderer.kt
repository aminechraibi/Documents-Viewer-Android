package com.example.renderers.markup

import android.content.Context
import android.net.Uri
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.RendererCapabilities
import com.example.core.model.ThemeMode
import com.example.core.model.UserPreferences
import com.example.core.rendering.DocumentRenderer
import com.example.core.rendering.DocumentSession
import com.example.core.rendering.MarkupDocumentSession
import com.example.core.rendering.TocItem
import com.example.core.security.HtmlSanitizer
import com.example.core.security.SafeZipInspector
import com.example.core.security.SecurityLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.Heading
import org.commonmark.node.Text
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.jsoup.Jsoup

class MarkupDocumentRenderer(
    private val context: Context
) : DocumentRenderer {
    override val rendererId: String = "markup"
    override val displayName: String = "Markdown & HTML Viewer"
    override val supportedFormats: Set<DocumentFormat> = setOf(
        DocumentFormat.MARKDOWN,
        DocumentFormat.HTML
    )

    private val markdownParser: Parser by lazy {
        Parser.builder()
            .extensions(listOf(TablesExtension.create(), StrikethroughExtension.create()))
            .build()
    }

    private val markdownHtmlRenderer: HtmlRenderer by lazy {
        HtmlRenderer.builder()
            .extensions(listOf(TablesExtension.create(), StrikethroughExtension.create()))
            .escapeHtml(true)
            .sanitizeUrls(true)
            .build()
    }

    override suspend fun openSession(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        initialPosition: ReadingPosition,
        preferences: UserPreferences
    ): DocumentSession = withContext(Dispatchers.IO) {
        val uri = Uri.parse(source.uriString)
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            SafeZipInspector.readStreamBounded(stream, SecurityLimits.MAX_HTML_INPUT_BYTES.toLong())
        } ?: ByteArray(0)
        val rawText = when {
            rawBytes.size >= 3 && rawBytes[0] == 0xEF.toByte() && rawBytes[1] == 0xBB.toByte() && rawBytes[2] == 0xBF.toByte() ->
                String(rawBytes, 3, rawBytes.size - 3, Charsets.UTF_8)
            rawBytes.size >= 2 && rawBytes[0] == 0xFF.toByte() && rawBytes[1] == 0xFE.toByte() ->
                String(rawBytes, 2, rawBytes.size - 2, Charsets.UTF_16LE)
            rawBytes.size >= 2 && rawBytes[0] == 0xFE.toByte() && rawBytes[1] == 0xFF.toByte() ->
                String(rawBytes, 2, rawBytes.size - 2, Charsets.UTF_16BE)
            else -> rawBytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        }
        val isDark = preferences.themeMode == ThemeMode.DARK

        if (format == DocumentFormat.MARKDOWN) {
            val documentNode = markdownParser.parse(rawText)
            val headings = mutableListOf<TocItem>()
            documentNode.accept(object : AbstractVisitor() {
                override fun visit(heading: Heading) {
                    val textBuilder = StringBuilder()
                    heading.accept(object : AbstractVisitor() {
                        override fun visit(text: Text) {
                            textBuilder.append(text.literal)
                        }
                    })
                    val title = textBuilder.toString().trim()
                    if (title.isNotEmpty()) {
                        headings.add(TocItem(title = title, level = heading.level, targetId = "h-${headings.size}"))
                    }
                }
            })
            val renderedHtml = markdownHtmlRenderer.render(documentNode)
            val sanitized = HtmlSanitizer.sanitizeToOfflineDocument(renderedHtml, darkTheme = isDark)
            MarkupSessionImpl(
                source = source,
                format = format,
                detectionReason = detectionReason,
                rawSource = rawText,
                sanitizedHtml = sanitized,
                headings = headings,
                isHtmlDocument = false
            )
        } else {
            val sanitized = HtmlSanitizer.sanitizeToOfflineDocument(rawText, darkTheme = isDark)
            val doc = Jsoup.parseBodyFragment(sanitized)
            val headings = doc.select("h1, h2, h3, h4").mapIndexed { idx, el ->
                TocItem(
                    title = el.text().trim(),
                    level = el.tagName().drop(1).toIntOrNull() ?: 1,
                    targetId = "h-$idx"
                )
            }.filter { it.title.isNotBlank() }
            MarkupSessionImpl(
                source = source,
                format = format,
                detectionReason = detectionReason,
                rawSource = rawText,
                sanitizedHtml = sanitized,
                headings = headings,
                isHtmlDocument = true
            )
        }
    }
}

private class MarkupSessionImpl(
    override val source: DocumentSource,
    override val format: DocumentFormat,
    detectionReason: String,
    override val rawSource: String,
    override val sanitizedHtml: String,
    override val headings: List<TocItem>,
    override val isHtmlDocument: Boolean
) : MarkupDocumentSession {
    override val capabilities: RendererCapabilities = RendererCapabilities(
        supportsContinuousScroll = true,
        supportsZoom = true,
        supportsSearch = true,
        supportsTextSelection = true,
        supportsSourceToggle = true,
        supportsTableOfContents = headings.isNotEmpty(),
        supportsPrint = true
    )

    override val metadata: DocumentMetadataInfo = DocumentMetadataInfo(
        displayName = source.displayName,
        uriString = source.uriString,
        format = format,
        detectedMimeType = format.mimeTypes.firstOrNull(),
        detectionReason = detectionReason,
        sizeBytes = source.sizeBytes,
        extraDetails = mapOf(
            "Renderer" to if (isHtmlDocument) "Sanitized Offline WebView (jsoup)" else "CommonMark GFM + Sanitized WebView",
            "JavaScript & Remote Loads" to "Strictly disabled offline",
            "Headings" to headings.size.toString()
        )
    )

    override fun close() = Unit
}
