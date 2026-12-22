package com.example.renderers.office

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.util.LruCache
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.RendererCapabilities
import com.example.core.model.ThemeMode
import com.example.core.model.UserPreferences
import com.example.core.rendering.DocumentRenderer
import com.example.core.rendering.DocumentSession
import com.example.core.rendering.OfficeDocumentSession
import com.example.core.rendering.OfficeEngineStatus
import com.example.core.rendering.OfficeRenderPayload
import com.example.core.rendering.PagedDocumentSession
import com.example.core.rendering.SpeakerNotesProvider
import com.example.core.rendering.SpeakerNotesResult
import com.example.core.security.SafeZipInspector
import com.example.core.storage.TempCacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

class OfficeDocumentRenderer(
    private val context: Context,
    private val tempCacheManager: TempCacheManager
) : DocumentRenderer {
    override val rendererId: String = "office_odf"
    override val displayName: String = "Office & ODF Viewer"
    override val supportedFormats: Set<DocumentFormat> = setOf(
        DocumentFormat.DOC,
        DocumentFormat.DOCX,
        DocumentFormat.RTF,
        DocumentFormat.XLS,
        DocumentFormat.XLSX,
        DocumentFormat.PPT,
        DocumentFormat.PPTX,
        DocumentFormat.ODT,
        DocumentFormat.ODS,
        DocumentFormat.ODP
    )

    override suspend fun openSession(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        initialPosition: ReadingPosition,
        preferences: UserPreferences
    ): DocumentSession = withContext(Dispatchers.IO) {
        val nativeAvailable = LibreOfficeKitBridge.isAvailable
        val darkTheme = when (preferences.themeMode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }

        val uri = Uri.parse(source.uriString)
        var tempFile: File? = null
        var slideCount = 0
        var slideNames: List<String> = emptyList()
        var notesProvider: SpeakerNotesProvider? = null
        var legacyNotesMsg: String? = null
        var renderPayload: OfficeRenderPayload? = null
        var engineStatus: OfficeEngineStatus = if (nativeAvailable) {
            OfficeEngineStatus.Available
        } else {
            OfficeEngineStatus.LightweightOffline("Offline Office Engine")
        }

        try {
            when (format) {
                DocumentFormat.DOCX -> {
                    tempFile = tempCacheManager.copyUriToPrivateTempFile(uri, "docx", source.sizeBytes)
                    verifyNotOleEncryptedPackage(tempFile, "Word (.docx)")
                    ZipFile(tempFile).use { zip ->
                        SafeZipInspector.validateArchiveBounds(zip)
                        if (zip.getEntry("word/document.xml") == null) {
                            throw IOException("Missing word/document.xml in DOCX package.")
                        }
                    }
                    if (!nativeAvailable) {
                        engineStatus = OfficeEngineStatus.LightweightOffline("docx-preview 0.4.1 (Offline WebView)")
                        renderPayload = OfficeRenderPayload.WebPackageDoc(
                            tempFile = tempFile,
                            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            viewerAssetName = "docx_viewer.html"
                        )
                    }
                }

                DocumentFormat.XLSX -> {
                    tempFile = tempCacheManager.copyUriToPrivateTempFile(uri, "xlsx", source.sizeBytes)
                    verifyNotOleEncryptedPackage(tempFile, "Excel (.xlsx)")
                    ZipFile(tempFile).use { zip ->
                        SafeZipInspector.validateArchiveBounds(zip)
                        if (zip.getEntry("xl/workbook.xml") == null) {
                            throw IOException("Missing xl/workbook.xml in XLSX package.")
                        }
                    }
                    if (!nativeAvailable) {
                        engineStatus = OfficeEngineStatus.LightweightOffline("SheetJS 0.18.5 (Offline WebView)")
                        renderPayload = OfficeRenderPayload.WebPackageDoc(
                            tempFile = tempFile,
                            mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            viewerAssetName = "sheet_viewer.html"
                        )
                    }
                }

                DocumentFormat.XLS -> {
                    tempFile = tempCacheManager.copyUriToPrivateTempFile(uri, "xls", source.sizeBytes)
                    val prefix = tempFile.inputStream().use { readUpToBytes(it, 512) }
                    if (prefix.size >= 8 && isOleHeader(prefix)) {
                        val fullBytes = tempFile.readBytes()
                        val cfb = CompoundFileReader.open(fullBytes)
                        if (cfb.hasStream("EncryptedPackage")) {
                            throw IOException("Password-protected .xls workbooks are not supported.")
                        }
                    }
                    if (!nativeAvailable) {
                        engineStatus = OfficeEngineStatus.LightweightOffline("SheetJS 0.18.5 (Offline WebView)")
                        renderPayload = OfficeRenderPayload.WebPackageDoc(
                            tempFile = tempFile,
                            mimeType = "application/vnd.ms-excel",
                            viewerAssetName = "sheet_viewer.html"
                        )
                    }
                }

                DocumentFormat.ODS -> {
                    tempFile = tempCacheManager.copyUriToPrivateTempFile(uri, "ods", source.sizeBytes)
                    ZipFile(tempFile).use { zip ->
                        SafeZipInspector.validateArchiveBounds(zip)
                        val manifest = zip.getEntry("META-INF/manifest.xml")
                        if (manifest != null && manifest.size <= 512 * 1024L) {
                            val manifestStr = SafeZipInspector.readEntryBytesBounded(zip, "META-INF/manifest.xml", 512 * 1024L)
                                .toString(Charsets.UTF_8)
                            if (manifestStr.contains("encryption-data", ignoreCase = true)) {
                                throw IOException("Encrypted OpenDocument spreadsheets are not supported.")
                            }
                        }
                        if (zip.getEntry("content.xml") == null) {
                            throw IOException("Missing content.xml in ODS spreadsheet.")
                        }
                    }
                    if (!nativeAvailable) {
                        engineStatus = OfficeEngineStatus.LightweightOffline("SheetJS 0.18.5 (Offline WebView)")
                        renderPayload = OfficeRenderPayload.WebPackageDoc(
                            tempFile = tempFile,
                            mimeType = "application/vnd.oasis.opendocument.spreadsheet",
                            viewerAssetName = "sheet_viewer.html"
                        )
                    }
                }

                DocumentFormat.PPTX -> {
                    tempFile = tempCacheManager.copyUriToPrivateTempFile(uri, "pptx", source.sizeBytes)
                    verifyNotOleEncryptedPackage(tempFile, "PowerPoint (.pptx)")
                    val deck = ZipFile(tempFile).use { zip ->
                        PptxPackageParser.parseDeckStructure(zip)
                    }
                    slideCount = deck.slides.size
                    slideNames = deck.slides.mapIndexed { idx, _ -> "Slide ${idx + 1}" }
                    notesProvider = PptxSpeakerNotesProvider(tempFile, deck)
                    if (!nativeAvailable) {
                        engineStatus = OfficeEngineStatus.LightweightOffline("pptxtojson 3.0.2 + Streaming XML Notes")
                        renderPayload = OfficeRenderPayload.WebPackageDoc(
                            tempFile = tempFile,
                            mimeType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                            viewerAssetName = "pptx_viewer.html"
                        )
                    }
                }

                DocumentFormat.ODP -> {
                    tempFile = tempCacheManager.copyUriToPrivateTempFile(uri, "odp", source.sizeBytes)
                    val odpSummary = ZipFile(tempFile).use { zip ->
                        OdpPackageParser.parseDeckAndNotes(zip)
                    }
                    slideCount = odpSummary.slideNames.size
                    slideNames = odpSummary.slideNames
                    legacyNotesMsg = odpSummary.errorMessage
                    notesProvider = OdpSpeakerNotesProvider(odpSummary)

                    if (!nativeAvailable) {
                        if (odpSummary.errorMessage != null) {
                            engineStatus = OfficeEngineStatus.Blocked(
                                reason = odpSummary.errorMessage,
                                buildGuidance = "Remove password protection before opening this ODP presentation."
                            )
                        } else {
                            val slidesHtml = ZipFile(tempFile).use { zip ->
                                OdfDocumentConverter.odpToSanitizedSlidesHtml(zip, darkTheme)
                            }
                            val note = "Structured offline ODF presentation view (master themes & vector animations simplified)."
                            engineStatus = OfficeEngineStatus.LightweightOffline(
                                engineName = "Streaming ODF XML + HtmlSanitizer",
                                fidelityNote = note
                            )
                            renderPayload = OfficeRenderPayload.HtmlSlides(slidesHtml, note)
                        }
                    }
                    // Converted to in-memory HTML slides; tempFile no longer needed for WebView fetch
                    tempCacheManager.releaseFile(tempFile)
                    tempFile = null
                }

                DocumentFormat.ODT -> {
                    tempFile = tempCacheManager.copyUriToPrivateTempFile(uri, "odt", source.sizeBytes)
                    val html = ZipFile(tempFile).use { zip ->
                        OdfDocumentConverter.odtToSanitizedHtml(zip, darkTheme)
                    }
                    tempCacheManager.releaseFile(tempFile)
                    tempFile = null
                    if (!nativeAvailable) {
                        val note = "Structured offline OpenDocument text view."
                        engineStatus = OfficeEngineStatus.LightweightOffline(
                            engineName = "Streaming ODF XML + HtmlSanitizer",
                            fidelityNote = note
                        )
                        renderPayload = OfficeRenderPayload.HtmlDocument(html, note)
                    }
                }

                DocumentFormat.RTF -> {
                    val bytes = readSourceBytesBounded(uri, maxBytes = 8 * 1024 * 1024)
                    val html = RtfHtmlConverter.convertToSanitizedHtml(bytes, darkTheme)
                    if (!nativeAvailable) {
                        engineStatus = OfficeEngineStatus.LightweightOffline(
                            engineName = "Streaming RTF Parser + HtmlSanitizer"
                        )
                        renderPayload = OfficeRenderPayload.HtmlDocument(html)
                    }
                }

                DocumentFormat.DOC -> {
                    val bytes = readSourceBytesBounded(uri, maxBytes = 24 * 1024 * 1024)
                    val html = LegacyOfficeParser.extractDocToSanitizedHtml(bytes, darkTheme)
                    val note = "Structured Word 97–2003 text & table view (floating graphics require LibreOfficeKit)."
                    if (!nativeAvailable) {
                        engineStatus = OfficeEngineStatus.LightweightOffline(
                            engineName = "Offline OLE2 Word 97–2003 Parser",
                            fidelityNote = note
                        )
                        renderPayload = OfficeRenderPayload.HtmlDocument(html, note)
                    }
                }

                DocumentFormat.PPT -> {
                    val bytes = readSourceBytesBounded(uri, maxBytes = 24 * 1024 * 1024)
                    val deck = LegacyOfficeParser.parsePptDeck(bytes, darkTheme)
                    slideCount = deck.slideNames.size
                    slideNames = deck.slideNames
                    notesProvider = deck.toNotesProvider()
                    val note = "Structured PowerPoint 97–2003 text & notes view (vector shapes/drawings require LibreOfficeKit)."
                    if (!nativeAvailable) {
                        engineStatus = OfficeEngineStatus.LightweightOffline(
                            engineName = "Offline OLE2 PowerPoint 97–2003 Parser",
                            fidelityNote = note
                        )
                        renderPayload = OfficeRenderPayload.HtmlSlides(deck.slidesHtml, note)
                    }
                }

                else -> throw IOException("Unsupported Office format: ${format.displayName}")
            }
        } catch (e: Exception) {
            tempCacheManager.releaseFile(tempFile)
            throw e
        }

        OfficeSessionImpl(
            source = source,
            format = format,
            detectionReason = detectionReason,
            engineStatus = engineStatus,
            slideCount = slideCount,
            slideNames = slideNames,
            speakerNotesProvider = notesProvider,
            legacyNotesStatusMessage = legacyNotesMsg,
            renderPayload = renderPayload,
            tempFile = tempFile,
            tempCacheManager = tempCacheManager
        )
    }

    private fun verifyNotOleEncryptedPackage(file: File, label: String) {
        val header = file.inputStream().use { readUpToBytes(it, 16) }
        if (isOleHeader(header)) {
            throw IOException("Password-protected or encrypted $label files are not supported.")
        }
    }

    private fun isOleHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val oleSig = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        )
        return oleSig.indices.all { bytes[it] == oleSig[it] }
    }

    private fun readSourceBytesBounded(uri: Uri, maxBytes: Int): ByteArray {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open document stream.")
        return stream.use { input ->
            val chunk = readUpToBytes(input, maxBytes + 1)
            if (chunk.size > maxBytes) {
                throw IOException("Document exceeds ${maxBytes / (1024 * 1024)} MiB offline parser limit.")
            }
            chunk
        }
    }

    private fun readUpToBytes(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buffer = ByteArray(8192)
        var remaining = maxBytes
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read <= 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }
}

private class PptxSpeakerNotesProvider(
    private val pptxFile: File,
    private val deck: PptxDeckSummary
) : SpeakerNotesProvider {
    private val mutex = Mutex()
    private val notesCache = LruCache<Int, SpeakerNotesResult>(20)

    override suspend fun getNotesForSlide(slideIndex: Int): SpeakerNotesResult {
        if (slideIndex !in deck.slides.indices) {
            return SpeakerNotesResult.Empty
        }
        notesCache.get(slideIndex)?.let { return it }
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                notesCache.get(slideIndex)?.let { return@withLock it }
                val result = PptxPackageParser.extractNotesForSlide(pptxFile, deck.slides[slideIndex])
                notesCache.put(slideIndex, result)
                result
            }
        }
    }
}

private class OdpSpeakerNotesProvider(
    private val summary: OdpDeckSummary
) : SpeakerNotesProvider {
    override suspend fun getNotesForSlide(slideIndex: Int): SpeakerNotesResult {
        return summary.notesBySlideIndex[slideIndex] ?: SpeakerNotesResult.Empty
    }
}

private class OfficeSessionImpl(
    override val source: DocumentSource,
    override val format: DocumentFormat,
    detectionReason: String,
    override val engineStatus: OfficeEngineStatus,
    override val slideCount: Int,
    override val slideNames: List<String>,
    override val speakerNotesProvider: SpeakerNotesProvider?,
    override val legacyNotesStatusMessage: String?,
    override val renderPayload: OfficeRenderPayload?,
    private val tempFile: File?,
    private val tempCacheManager: TempCacheManager
) : OfficeDocumentSession {
    override val pagedRenderDelegate: PagedDocumentSession? = null

    override val capabilities: RendererCapabilities = RendererCapabilities(
        supportsPageNavigation = slideCount > 0,
        supportsSpeakerNotes = format in setOf(DocumentFormat.PPTX, DocumentFormat.ODP, DocumentFormat.PPT),
        supportsZoom = renderPayload != null || engineStatus is OfficeEngineStatus.Available,
        supportsSearch = format in setOf(
            DocumentFormat.XLS,
            DocumentFormat.XLSX,
            DocumentFormat.ODS,
            DocumentFormat.DOC,
            DocumentFormat.RTF,
            DocumentFormat.ODT,
            DocumentFormat.ODP,
            DocumentFormat.PPT
        ),
        supportsSheetTabs = format in setOf(DocumentFormat.XLS, DocumentFormat.XLSX, DocumentFormat.ODS)
    )

    override val metadata: DocumentMetadataInfo = DocumentMetadataInfo(
        displayName = source.displayName,
        uriString = source.uriString,
        format = format,
        detectedMimeType = format.mimeTypes.firstOrNull(),
        detectionReason = detectionReason,
        sizeBytes = source.sizeBytes,
        pageCount = slideCount.takeIf { it > 0 },
        extraDetails = buildMap {
            put(
                "Render Engine",
                when (val st = engineStatus) {
                    is OfficeEngineStatus.Available -> "LibreOfficeKit Native"
                    is OfficeEngineStatus.LightweightOffline -> st.engineName
                    is OfficeEngineStatus.Blocked -> "Blocked (${st.reason})"
                }
            )
            if (slideCount > 0) put("Slides Detected", slideCount.toString())
            when (format) {
                DocumentFormat.PPTX, DocumentFormat.ODP -> put("Speaker Notes Parser", "Active (hardened streaming XML)")
                DocumentFormat.PPT -> put("Speaker Notes Parser", "Active (OLE2 PowerPoint binary stream)")
                else -> Unit
            }
        }
    )

    override fun close() {
        tempCacheManager.releaseFile(tempFile)
    }
}
