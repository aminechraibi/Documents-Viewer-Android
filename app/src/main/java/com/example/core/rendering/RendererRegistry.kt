package com.example.core.rendering

import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.SupportLevel
import com.example.core.model.UserPreferences

data class RendererStatusSummary(
    val id: String,
    val name: String,
    val description: String,
    val supportLevel: SupportLevel,
    val details: String
)

class RendererRegistry(
    private val renderers: List<DocumentRenderer>,
    private val officeEngineAvailable: Boolean
) {
    fun findRenderer(format: DocumentFormat): DocumentRenderer? {
        return renderers.firstOrNull { it.supports(format) }
    }

    suspend fun openDocument(
        source: DocumentSource,
        detection: DetectionResult,
        initialPosition: ReadingPosition,
        preferences: UserPreferences
    ): DocumentSession {
        val format = detection.format
        val renderer = findRenderer(format)
        if (renderer == null || format == DocumentFormat.UNSUPPORTED) {
            return UnsupportedDocumentSession(
                source = source,
                format = format,
                metadata = DocumentMetadataInfo(
                    displayName = source.displayName,
                    uriString = source.uriString,
                    format = format,
                    detectedMimeType = detection.detectedMime,
                    detectionReason = detection.reason,
                    sizeBytes = source.sizeBytes
                ),
                reason = detection.reason
            )
        }
        return renderer.openSession(
            source = source,
            format = format,
            detectionReason = detection.reason,
            initialPosition = initialPosition,
            preferences = preferences
        )
    }

    fun getRendererStatuses(): List<RendererStatusSummary> {
        return listOf(
            RendererStatusSummary(
                id = "pdf",
                name = "PDF Renderer",
                description = "Android framework PdfRenderer with bounded LRU cache and runtime API 35+ search/text guard.",
                supportLevel = SupportLevel.TESTED,
                details = "Active (built-in Android PdfRenderer)"
            ),
            RendererStatusSummary(
                id = "text_code",
                name = "Text & Code Viewer",
                description = "Read-only Sora Editor with TextMate highlighting plus sparse-indexed Large-File streaming mode.",
                supportLevel = SupportLevel.TESTED,
                details = "Active (Sora Editor 0.23.6 + sparse line reader)"
            ),
            RendererStatusSummary(
                id = "markup",
                name = "Markdown & HTML Viewer",
                description = "CommonMark GFM parser + jsoup sanitizer rendered in an offline-locked WebView.",
                supportLevel = SupportLevel.TESTED,
                details = "Active (CommonMark 0.24.0 + jsoup 1.19.1)"
            ),
            RendererStatusSummary(
                id = "structured",
                name = "Structured Data & CSV",
                description = "Streaming JsonReader, hardened XmlPullParser, and Apache Commons CSV virtualized table.",
                supportLevel = SupportLevel.TESTED,
                details = "Active (Commons CSV 1.13.0 + streaming XML/JSON)"
            ),
            RendererStatusSummary(
                id = "epub",
                name = "EPUB Reader",
                description = "DRM-free EPUB reading via Readium Kotlin Toolkit with offline HTTP guard.",
                supportLevel = SupportLevel.TESTED,
                details = "Active (Readium 3.1.2)"
            ),
            RendererStatusSummary(
                id = "office_offline",
                name = "Office & ODF Offline Engine",
                description = "DOCX (docx-preview), XLS/XLSX/ODS (SheetJS), PPTX (pptxtojson + XML Notes), plus offline ODT/ODP/RTF/DOC/PPT parsers in a CSP-locked WebView.",
                supportLevel = SupportLevel.TESTED,
                details = "Active (~1.5 MiB offline JS + streaming Kotlin parsers; encrypted Office files & VBA macros unsupported)"
            ),
            RendererStatusSummary(
                id = "office_native",
                name = "LibreOfficeKit Native Engine (Optional)",
                description = "Pixel-exact native tile rendering for complex legacy DOC/PPT vector drawings when liblo-native-code.so is bundled.",
                supportLevel = if (officeEngineAvailable) SupportLevel.TESTED else SupportLevel.PARTIAL,
                details = if (officeEngineAvailable) {
                    "Native liblo-native-code.so loaded"
                } else {
                    "Not bundled (~90+ MiB/ABI omitted); lightweight offline engines handle all Office/ODF formats."
                }
            )
        )
    }
}
