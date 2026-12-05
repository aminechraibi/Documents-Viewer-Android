package com.example.core.storage

import android.content.Context
import android.net.Uri
import com.example.core.model.DocumentFormat
import com.example.core.rendering.DocumentTypeDetector
import com.example.core.security.UriSecurityValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class BundledSampleDocument(
    val uriString: String,
    val displayName: String,
    val mimeType: String?,
    val format: DocumentFormat,
    val sizeBytes: Long,
    val description: String,
    val isFavorite: Boolean = false
)

class BundledSampleRepository(
    private val context: Context,
    private val typeDetector: DocumentTypeDetector
) {
    private data class SampleSpec(
        val fileName: String,
        val description: String
    )

    private val curatedSamples = listOf(
        SampleSpec("viewer_guide.md", "Markdown guide with tables, checklist & code"),
        SampleSpec("sample_pdf.pdf", "Multi-page PDF with thumbnails & zoom"),
        SampleSpec("sample_presentation.pptx", "PowerPoint slides with Speaker Notes"),
        SampleSpec("sample_deck.odp", "OpenDocument slides with Speaker Notes"),
        SampleSpec("sample_epub.epub", "EPUB e-book with chapter navigation"),
        SampleSpec("service_metrics.csv", "Spreadsheet table with search & delimiter toggle"),
        SampleSpec("architecture_brief.html", "Sanitized offline HTML preview & source toggle"),
        SampleSpec("app_manifest.json", "Nested JSON tree & pretty-print viewer"),
        SampleSpec("renderer_catalog.xml", "Structured XML tree & raw source"),
        SampleSpec("ci_pipeline.yaml", "YAML workflow outline & raw source"),
        SampleSpec("DocumentPipeline.kt", "Kotlin source with syntax highlighting & line numbers"),
        SampleSpec("sample_document.docx", "Word document rendered offline via docx-preview"),
        SampleSpec("sample_workbook.xlsx", "Excel workbook with interactive sheet tabs & search")
    )

    suspend fun getOrMaterializeSamples(): List<BundledSampleDocument> = withContext(Dispatchers.IO) {
        val samplesDir = File(context.filesDir, "samples").apply { mkdirs() }
        val availableAssets = runCatching { context.assets.list("samples")?.toSet() ?: emptySet() }
            .getOrDefault(emptySet())

        val result = mutableListOf<BundledSampleDocument>()
        for (spec in curatedSamples) {
            if (spec.fileName !in availableAssets) continue
            val targetFile = File(samplesDir, spec.fileName)
            if (!UriSecurityValidator.isSafeCacheChild(samplesDir, targetFile)) continue

            ensureAssetCopied(spec.fileName, targetFile)
            if (!targetFile.exists() || targetFile.length() <= 0L) continue

            val format = typeDetector.detectQuick(spec.fileName, null)
            val mimeType = format.mimeTypes.firstOrNull()
            result.add(
                BundledSampleDocument(
                    uriString = Uri.fromFile(targetFile).toString(),
                    displayName = spec.fileName,
                    mimeType = mimeType,
                    format = format,
                    sizeBytes = targetFile.length(),
                    description = spec.description
                )
            )
        }
        result
    }

    private fun ensureAssetCopied(fileName: String, targetFile: File) {
        if (targetFile.exists() && targetFile.length() > 0L) return
        val tempOut = File(targetFile.parentFile, "${targetFile.name}.tmp")
        try {
            context.assets.open("samples/$fileName").use { input ->
                tempOut.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tempOut.renameTo(targetFile)) {
                tempOut.copyTo(targetFile, overwrite = true)
                tempOut.delete()
            }
        } catch (_: IOException) {
            tempOut.delete()
        }
    }
}
