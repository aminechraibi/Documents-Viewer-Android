package com.example.samples

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sample Kotlin source file bundled for testing syntax highlighting,
 * line numbers, word wrap, and line-level search inside the viewer.
 */
data class InspectionSummary(
    val fileName: String,
    val formatBadge: String,
    val byteCount: Long,
    val pageCount: Int? = null
)

class DocumentPipeline {
    private val supportedBadges = listOf("PDF", "DOCX", "PPTX", "ODP", "CSV", "JSON", "EPUB")

    suspend fun inspectBatch(items: List<InspectionSummary>): Map<String, Int> =
        withContext(Dispatchers.Default) {
            items
                .filter { it.formatBadge in supportedBadges && it.byteCount >= 0L }
                .groupingBy { it.formatBadge }
                .eachCount()
        }

    fun formatByteSummary(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KiB"
            else -> String.format("%.1f MiB", bytes / (1024.0 * 1024.0))
        }
    }
}
