package com.example.core.rendering

import android.graphics.Bitmap
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.RendererCapabilities
import com.example.core.model.UserPreferences
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import java.io.Closeable
import java.io.File

interface DocumentRenderer {
    val rendererId: String
    val displayName: String
    val supportedFormats: Set<DocumentFormat>

    fun supports(format: DocumentFormat): Boolean = format in supportedFormats

    suspend fun openSession(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        initialPosition: ReadingPosition,
        preferences: UserPreferences
    ): DocumentSession
}

sealed interface DocumentSession : Closeable {
    val source: DocumentSource
    val format: DocumentFormat
    val capabilities: RendererCapabilities
    val metadata: DocumentMetadataInfo
}

data class PageSearchMatch(
    val pageIndex: Int,
    val matchCountOnPage: Int,
    val preview: String
)

interface PagedDocumentSession : DocumentSession {
    val pageCount: Int
    val supportsNativeSearch: Boolean
    val supportsNativeTextCopy: Boolean

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int, zoomFactor: Float = 1f): Bitmap?
    suspend fun renderThumbnail(pageIndex: Int, targetWidthPx: Int): Bitmap?
    suspend fun searchText(query: String): List<PageSearchMatch>
    suspend fun extractPageText(pageIndex: Int): String?
}

data class IndexedTextLine(
    val lineNumber: Int,
    val content: String
)

data class LineSearchMatch(
    val lineNumber: Int,
    val preview: String
)

interface TextCodeDocumentSession : DocumentSession {
    val totalLines: Int
    val isLargeFileMode: Boolean
    val currentEncoding: String
    val availableEncodings: List<String>

    suspend fun loadFullTextForCodeEditor(): String?
    suspend fun readLineWindow(startLine: Int, count: Int): List<IndexedTextLine>
    suspend fun searchLines(query: String, maxMatches: Int = 200): List<LineSearchMatch>
    suspend fun reopenWithEncoding(charsetName: String): TextCodeDocumentSession
}

data class TocItem(
    val title: String,
    val level: Int,
    val targetId: String
)

interface MarkupDocumentSession : DocumentSession {
    val rawSource: String
    val sanitizedHtml: String
    val headings: List<TocItem>
    val isHtmlDocument: Boolean
}

data class StructuredTreeNode(
    val key: String,
    val valuePreview: String,
    val typeLabel: String,
    val children: List<StructuredTreeNode> = emptyList()
)

interface StructuredDataDocumentSession : DocumentSession {
    val rawSource: String
    val prettySource: String?
    val rootNodes: List<StructuredTreeNode>
    val isLargeFileMode: Boolean
    val parseError: String?
}

data class CsvSearchMatch(
    val rowIndex: Int,
    val columnIndex: Int,
    val preview: String
)

interface CsvDocumentSession : DocumentSession {
    val delimiter: Char
    val headers: List<String>
    val totalRows: Int
    val columnCount: Int
    val isTruncatedPreview: Boolean

    suspend fun loadRows(startRow: Int, count: Int): List<List<String>>
    suspend fun search(query: String, maxMatches: Int = 200): List<CsvSearchMatch>
    suspend fun reopenWithDelimiter(newDelimiter: Char): CsvDocumentSession
}

data class NoteTextRun(
    val text: String,
    val isBold: Boolean = false,
    val isItalic: Boolean = false
)

data class NoteParagraph(
    val runs: List<NoteTextRun>,
    val isBullet: Boolean = false,
    val bulletPrefix: String = "• ",
    val isRtl: Boolean = false
)

sealed interface SpeakerNotesResult {
    data class Available(
        val paragraphs: List<NoteParagraph>,
        val plainText: String,
        val isRtl: Boolean
    ) : SpeakerNotesResult

    data object Empty : SpeakerNotesResult

    data class Unsupported(val reason: String) : SpeakerNotesResult

    data class Error(val message: String) : SpeakerNotesResult
}

interface SpeakerNotesProvider {
    suspend fun getNotesForSlide(slideIndex: Int): SpeakerNotesResult
}

sealed interface OfficeEngineStatus {
    data object Available : OfficeEngineStatus
    data class LightweightOffline(
        val engineName: String,
        val fidelityNote: String? = null
    ) : OfficeEngineStatus
    data class Blocked(val reason: String, val buildGuidance: String) : OfficeEngineStatus
}

sealed interface OfficeRenderPayload {
    data class WebPackageDoc(
        val tempFile: File,
        val mimeType: String,
        val viewerAssetName: String,
        val fidelityNote: String? = null
    ) : OfficeRenderPayload

    data class HtmlDocument(
        val sanitizedHtml: String,
        val fidelityNote: String? = null
    ) : OfficeRenderPayload

    data class HtmlSlides(
        val slidesHtml: List<String>,
        val fidelityNote: String? = null
    ) : OfficeRenderPayload
}

interface OfficeDocumentSession : DocumentSession {
    val engineStatus: OfficeEngineStatus
    val slideCount: Int
    val slideNames: List<String>
    val speakerNotesProvider: SpeakerNotesProvider?
    val pagedRenderDelegate: PagedDocumentSession?
    val legacyNotesStatusMessage: String?
    val renderPayload: OfficeRenderPayload? get() = null
}

interface EpubDocumentSession : DocumentSession {
    val publication: Publication
    val tableOfContents: List<TocItem>
    val initialLocator: Locator?
    val isDrmProtected: Boolean
}

data class UnsupportedDocumentSession(
    override val source: DocumentSource,
    override val format: DocumentFormat,
    override val metadata: DocumentMetadataInfo,
    val reason: String
) : DocumentSession {
    override val capabilities: RendererCapabilities = RendererCapabilities()
    override fun close() = Unit
}
