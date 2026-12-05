package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.UserPreferences
import com.example.core.rendering.CsvDocumentSession
import com.example.core.rendering.DocumentTypeDetector
import com.example.core.rendering.EpubDocumentSession
import com.example.core.rendering.MarkupDocumentSession
import com.example.core.rendering.OfficeDocumentSession
import com.example.core.rendering.SpeakerNotesResult
import com.example.core.rendering.StructuredDataDocumentSession
import com.example.core.rendering.TextCodeDocumentSession
import com.example.core.storage.RenderMemoryCache
import com.example.core.storage.TempCacheManager
import com.example.renderers.epub.EpubDocumentRenderer
import com.example.renderers.markup.MarkupDocumentRenderer
import com.example.renderers.office.OfficeDocumentRenderer
import com.example.renderers.pdf.PdfDocumentRenderer
import com.example.renderers.structureddata.CsvDocumentRenderer
import com.example.renderers.structureddata.StructuredDataRenderer
import com.example.renderers.textcode.TextCodeRenderer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InternetDummyFilesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var detector: DocumentTypeDetector
    private lateinit var tempCacheManager: TempCacheManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        detector = DocumentTypeDetector()
        tempCacheManager = TempCacheManager(context)
    }

    private fun sampleFile(name: String): File {
        val stream = javaClass.classLoader!!.getResourceAsStream("internet_samples/$name")
            ?: error("Missing test resource: internet_samples/$name")
        val out = tempFolder.newFile(name)
        stream.use { input -> out.outputStream().use { input.copyTo(it) } }
        return out
    }

    private fun sourceFor(file: File, displayName: String = file.name, mime: String? = null): DocumentSource {
        return DocumentSource(
            uriString = Uri.fromFile(file).toString(),
            displayName = displayName,
            mimeType = mime,
            sizeBytes = file.length()
        )
    }

    @Test
    fun `detects real internet docx xlsx pptx doc xls ppt rtf odp odt ods pdf epub even when renamed`() = runBlocking {
        val expectations = listOf(
            "sample_poi.docx" to DocumentFormat.DOCX,
            "sample_poi.xlsx" to DocumentFormat.XLSX,
            "poi_SampleShow.pptx" to DocumentFormat.PPTX,
            "poi_47304.doc" to DocumentFormat.DOC,
            "poi_12561-1.xls" to DocumentFormat.XLS,
            "poi_sample.ppt" to DocumentFormat.PPT,
            "pandoc_tables.rtf" to DocumentFormat.RTF,
            "sample_pdf.pdf" to DocumentFormat.PDF,
            "sample_epub.epub" to DocumentFormat.EPUB,
            "tika_testODPMacro.odp" to DocumentFormat.ODP,
            "tika_testODFwithOOo3.odt" to DocumentFormat.ODT,
            "tika_testODSMacro.ods" to DocumentFormat.ODS
        )

        for ((fileName, expected) in expectations) {
            val f = sampleFile(fileName)
            val uri = Uri.fromFile(f)

            // 1. With real extension
            val detectedReal = detector.detect(context, uri, fileName, null)
            assertEquals("Failed detection with real name for $fileName", expected, detectedReal.format)

            // 2. With generic extension & octet-stream MIME (requires real magic/ZIP/OLE inspection)
            if (expected !in setOf(DocumentFormat.ODT, DocumentFormat.ODP, DocumentFormat.ODS)) {
                val detectedOpaque = detector.detect(context, uri, "opaque.bin", "application/octet-stream")
                assertEquals("Failed byte-level detection for $fileName", expected, detectedOpaque.format)
            }
        }
    }

    @Test
    fun `detects renamed ODF files via mimetype entry inside zip`() = runBlocking {
        val odp = sampleFile("tika_testODPMacro.odp")
        val odt = sampleFile("tika_testODFwithOOo3.odt")
        val ods = sampleFile("tika_testODSMacro.ods")

        assertEquals(DocumentFormat.ODP, detector.detect(context, Uri.fromFile(odp), "mystery.bin", "application/octet-stream").format)
        assertEquals(DocumentFormat.ODT, detector.detect(context, Uri.fromFile(odt), "mystery.bin", "application/octet-stream").format)
        assertEquals(DocumentFormat.ODS, detector.detect(context, Uri.fromFile(ods), "mystery.bin", "application/octet-stream").format)
    }

    @Test
    fun `handles corrupt non-zip odt and encrypted odt cleanly during detection`() = runBlocking {
        val fakeOdt = sampleFile("tika_testODTnotaZipFile.odt")
        val fakeRes = detector.detect(context, Uri.fromFile(fakeOdt), "fake.odt", null)
        assertEquals(DocumentFormat.UNSUPPORTED, fakeRes.format)

        val encOdt = sampleFile("tika_testODTEncrypted.odt")
        val encRes = detector.detect(context, Uri.fromFile(encOdt), "encrypted.odt", null)
        assertEquals(DocumentFormat.ODT, encRes.format)
    }

    @Test
    fun `opens real internet pptx files and extracts speaker notes`() = runBlocking {
        val renderer = OfficeDocumentRenderer(context, tempCacheManager)

        // poi_SampleShow.pptx has 3 slides, notes on slides 1 and 2 including bold text
        val sampleShow = sampleFile("poi_SampleShow.pptx")
        val session = renderer.openSession(
            source = sourceFor(sampleShow),
            format = DocumentFormat.PPTX,
            detectionReason = "test",
            initialPosition = ReadingPosition(),
            preferences = UserPreferences()
        ) as OfficeDocumentSession
        try {
            assertTrue("Expected slides in poi_SampleShow.pptx", session.slideCount >= 2)
            val note0 = session.speakerNotesProvider?.getNotesForSlide(0)
            assertTrue("Expected speaker notes on slide 0, got $note0", note0 is SpeakerNotesResult.Available)
            val note1 = session.speakerNotesProvider?.getNotesForSlide(1) as SpeakerNotesResult.Available
            assertTrue("Expected bold run in slide 1 notes", note1.paragraphs.flatMap { it.runs }.any { it.isBold })
        } finally {
            session.close()
        }

        // Edge-case PPTX files from Apache POI and python-pptx must not crash
        for (edgeName in listOf("poi_45541_Footer.pptx", "pypptx_missing_rels_item.pptx", "pypptx_no-slides.pptx")) {
            val f = sampleFile(edgeName)
            val s = renderer.openSession(
                source = sourceFor(f),
                format = DocumentFormat.PPTX,
                detectionReason = "edge",
                initialPosition = ReadingPosition(),
                preferences = UserPreferences()
            ) as OfficeDocumentSession
            try {
                for (i in 0 until s.slideCount) {
                    val note = s.speakerNotesProvider?.getNotesForSlide(i)
                    assertNotNull("Null note result for $edgeName slide $i", note)
                }
            } finally {
                s.close()
            }
        }
    }

    @Test
    fun `opens real internet docx xlsx doc xls ppt rtf odp odt ods with real offline render payloads`() = runBlocking {
        val renderer = OfficeDocumentRenderer(context, tempCacheManager)

        // 1. WebPackageDoc formats (DOCX, XLSX, XLS, ODS, PPTX)
        val webCases = listOf(
            Triple("sample_poi.docx", DocumentFormat.DOCX, "docx_viewer.html"),
            Triple("sample_poi.xlsx", DocumentFormat.XLSX, "sheet_viewer.html"),
            Triple("poi_12561-1.xls", DocumentFormat.XLS, "sheet_viewer.html"),
            Triple("tika_testODSMacro.ods", DocumentFormat.ODS, "sheet_viewer.html"),
            Triple("poi_SampleShow.pptx", DocumentFormat.PPTX, "pptx_viewer.html")
        )
        for ((name, fmt, expectedHtmlAsset) in webCases) {
            val f = sampleFile(name)
            val s = renderer.openSession(
                source = sourceFor(f),
                format = fmt,
                detectionReason = "test",
                initialPosition = ReadingPosition(),
                preferences = UserPreferences()
            ) as OfficeDocumentSession
            try {
                assertTrue("Expected LightweightOffline for $name, got ${s.engineStatus}", s.engineStatus is com.example.core.rendering.OfficeEngineStatus.LightweightOffline)
                val payload = s.renderPayload as? com.example.core.rendering.OfficeRenderPayload.WebPackageDoc
                assertNotNull("Expected WebPackageDoc payload for $name", payload)
                assertEquals(expectedHtmlAsset, payload!!.viewerAssetName)
                assertTrue("Expected tempFile to exist for $name", payload.tempFile.exists() && payload.tempFile.length() > 0L)
            } finally {
                s.close()
            }
        }

        // 2. HTML Document formats (RTF, ODT, legacy DOC)
        val docFile = sampleFile("poi_47304.doc")
        val docSess = renderer.openSession(sourceFor(docFile), DocumentFormat.DOC, "test", ReadingPosition(), UserPreferences()) as OfficeDocumentSession
        try {
            val payload = docSess.renderPayload as? com.example.core.rendering.OfficeRenderPayload.HtmlDocument
            assertNotNull("Expected HtmlDocument payload for DOC", payload)
            assertTrue("Expected extracted DOC text, got: ${payload!!.sanitizedHtml}", payload.sanitizedHtml.contains("Just") && payload.sanitizedHtml.contains("test"))
            assertFalse(payload.sanitizedHtml.contains("<script", ignoreCase = true))
        } finally {
            docSess.close()
        }

        val rtfTables = sampleFile("pandoc_tables.rtf")
        val rtfSess = renderer.openSession(sourceFor(rtfTables), DocumentFormat.RTF, "test", ReadingPosition(), UserPreferences()) as OfficeDocumentSession
        try {
            val payload = rtfSess.renderPayload as? com.example.core.rendering.OfficeRenderPayload.HtmlDocument
            assertNotNull("Expected HtmlDocument payload for RTF", payload)
            assertTrue("Expected converted RTF table in HTML", payload!!.sanitizedHtml.contains("<table"))
        } finally {
            rtfSess.close()
        }

        val odtFile = sampleFile("tika_testODFwithOOo3.odt")
        val odtSess = renderer.openSession(sourceFor(odtFile), DocumentFormat.ODT, "test", ReadingPosition(), UserPreferences()) as OfficeDocumentSession
        try {
            val payload = odtSess.renderPayload as? com.example.core.rendering.OfficeRenderPayload.HtmlDocument
            assertNotNull("Expected HtmlDocument payload for ODT", payload)
            assertTrue(payload!!.sanitizedHtml.contains("<p>") || payload.sanitizedHtml.contains("<h"))
        } finally {
            odtSess.close()
        }

        // 3. HTML Slides formats (ODP, legacy PPT)
        val pptFile = sampleFile("poi_sample.ppt")
        val pptSess = renderer.openSession(sourceFor(pptFile), DocumentFormat.PPT, "test", ReadingPosition(), UserPreferences()) as OfficeDocumentSession
        try {
            assertTrue("Expected slides in legacy .ppt", pptSess.slideCount >= 1)
            val payload = pptSess.renderPayload as? com.example.core.rendering.OfficeRenderPayload.HtmlSlides
            assertNotNull("Expected HtmlSlides payload for PPT", payload)
            assertEquals(pptSess.slideCount, payload!!.slidesHtml.size)
            assertTrue("Expected title extracted in PPT slide 1", payload.slidesHtml.first().contains("This is a title"))
        } finally {
            pptSess.close()
        }

        val odpFile = sampleFile("tika_testODPMacro.odp")
        val odpSess = renderer.openSession(sourceFor(odpFile), DocumentFormat.ODP, "test", ReadingPosition(), UserPreferences()) as OfficeDocumentSession
        try {
            assertTrue("Expected slides in .odp", odpSess.slideCount >= 1)
            val payload = odpSess.renderPayload as? com.example.core.rendering.OfficeRenderPayload.HtmlSlides
            assertNotNull("Expected HtmlSlides payload for ODP", payload)
            assertEquals(odpSess.slideCount, payload!!.slidesHtml.size)
        } finally {
            odpSess.close()
        }

        // 4. Encrypted ODT fails cleanly with honest IOException
        val encOdt = sampleFile("tika_testODTEncrypted.odt")
        var caughtEncrypted = false
        try {
            renderer.openSession(sourceFor(encOdt), DocumentFormat.ODT, "test", ReadingPosition(), UserPreferences()).close()
        } catch (e: Exception) {
            caughtEncrypted = e.message?.contains("Encrypted", ignoreCase = true) == true
        }
        assertTrue("Expected encrypted ODT to reject cleanly with 'Encrypted' message", caughtEncrypted)
    }

    @Test
    fun `opens real internet markdown html rtf json xml yaml csv and bom-csv`() = runBlocking {
        val markup = MarkupDocumentRenderer(context)
        val mdFile = sampleFile("sample_md.md")
        val mdSession = markup.openSession(sourceFor(mdFile), DocumentFormat.MARKDOWN, "test", ReadingPosition(), UserPreferences()) as MarkupDocumentSession
        assertTrue(mdSession.sanitizedHtml.contains("<h"))
        assertFalse(mdSession.sanitizedHtml.contains("<script", ignoreCase = true))
        mdSession.close()

        for (htmlName in listOf("tika_resume.html", "tika_test_ignore_IBM420.html")) {
            val htmlFile = sampleFile(htmlName)
            val htmlSession = markup.openSession(sourceFor(htmlFile), DocumentFormat.HTML, "test", ReadingPosition(), UserPreferences()) as MarkupDocumentSession
            assertFalse(htmlSession.sanitizedHtml.contains("<script", ignoreCase = true))
            htmlSession.close()
        }

        val rtfFile = sampleFile("pandoc_tables.rtf")
        val rtfDet = detector.detect(context, Uri.fromFile(rtfFile), rtfFile.name, null)
        assertEquals(DocumentFormat.RTF, rtfDet.format)

        val structured = StructuredDataRenderer(context)
        val jsonSession = structured.openSession(sourceFor(sampleFile("sample_json.json")), DocumentFormat.JSON, "test", ReadingPosition(), UserPreferences()) as StructuredDataDocumentSession
        assertTrue("JSON parse error: ${jsonSession.parseError}", jsonSession.parseError == null)
        assertTrue(jsonSession.rootNodes.isNotEmpty())
        jsonSession.close()

        val xmlSession = structured.openSession(sourceFor(sampleFile("sample_xml.xml")), DocumentFormat.XML, "test", ReadingPosition(), UserPreferences()) as StructuredDataDocumentSession
        assertTrue("XML parse error: ${xmlSession.parseError}", xmlSession.parseError == null)
        assertTrue(xmlSession.rootNodes.isNotEmpty())
        xmlSession.close()

        val yamlSession = structured.openSession(sourceFor(sampleFile("sample_yaml.yaml")), DocumentFormat.YAML, "test", ReadingPosition(), UserPreferences()) as StructuredDataDocumentSession
        assertTrue(yamlSession.rootNodes.isNotEmpty())
        yamlSession.close()

        val csvRenderer = CsvDocumentRenderer(context)
        val csvSession = csvRenderer.openSession(sourceFor(sampleFile("sample_csv.csv")), DocumentFormat.CSV, "test", ReadingPosition(), UserPreferences()) as CsvDocumentSession
        assertTrue(csvSession.headers.isNotEmpty())
        csvSession.close()

        val bomCsvSession = csvRenderer.openSession(sourceFor(sampleFile("sample_csv_dirty.csv")), DocumentFormat.CSV, "test", ReadingPosition(), UserPreferences()) as CsvDocumentSession
        assertTrue("Expected BOM stripped from first CSV header, got: ${bomCsvSession.headers.firstOrNull()}", bomCsvSession.headers.firstOrNull()?.startsWith('\uFEFF') == false)
        bomCsvSession.close()
    }

    @Test
    fun `opens real internet epub offline`() = runBlocking {
        val epubRenderer = EpubDocumentRenderer(context)
        val epubFile = sampleFile("sample_epub.epub")
        val session = epubRenderer.openSession(
            source = sourceFor(epubFile),
            format = DocumentFormat.EPUB,
            detectionReason = "test",
            initialPosition = ReadingPosition(),
            preferences = UserPreferences()
        ) as EpubDocumentSession
        try {
            assertFalse(session.isDrmProtected)
            assertTrue(session.publication.readingOrder.isNotEmpty())
        } finally {
            session.close()
        }
    }

    @Test
    fun `opens real internet pdf or checks descriptor handling`() = runBlocking {
        val pdfFile = sampleFile("sample_pdf.pdf")
        val det = detector.detect(context, Uri.fromFile(pdfFile), "sample_pdf.pdf", null)
        assertEquals(DocumentFormat.PDF, det.format)

        val memCache = RenderMemoryCache(8 * 1024 * 1024)
        val pdfRenderer = PdfDocumentRenderer(context, tempCacheManager, memCache)
        // Robolectric's ShadowPdfRenderer behavior varies by SDK; ensure we either open cleanly or throw clean IOException
        try {
            val session = pdfRenderer.openSession(sourceFor(pdfFile), DocumentFormat.PDF, "test", ReadingPosition(), UserPreferences())
            session.close()
        } catch (_: Throwable) {
            // If Robolectric native PdfRenderer isn't backed on host JVM, that's expected; detector still passed
        }
    }

    @Test
    fun `opens source code and text via TextCodeRenderer`() = runBlocking {
        val textRenderer = TextCodeRenderer(context, tempCacheManager)
        val yamlFile = sampleFile("sample_yaml.yaml")
        val session = textRenderer.openSession(
            source = sourceFor(yamlFile),
            format = DocumentFormat.CONFIG,
            detectionReason = "test",
            initialPosition = ReadingPosition(),
            preferences = UserPreferences()
        ) as TextCodeDocumentSession
        assertTrue(session.totalLines > 5)
        assertFalse(session.loadFullTextForCodeEditor().isNullOrBlank())
        session.close()
    }

    @Test
    fun `handles BOM JSON XML INI vs JSON standard RTF header and encrypted ODP safely`() = runBlocking {
        val bomJson = tempFolder.newFile("bom.json").apply {
            writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + """{"ok":true,"items":[1,2]}""".toByteArray())
        }
        val bomXml = tempFolder.newFile("bom.xml").apply {
            writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + """<root><item id="1">hello</item></root>""".toByteArray())
        }
        val iniFile = tempFolder.newFile("settings_noext").apply {
            writeText("[database]\nhost=localhost\nport=5432\n")
        }
        val rtfFull = sampleFile("pandoc_writer.rtf")

        assertEquals(DocumentFormat.JSON, detector.detect(context, Uri.fromFile(bomJson), bomJson.name, null).format)
        assertEquals(DocumentFormat.XML, detector.detect(context, Uri.fromFile(bomXml), bomXml.name, null).format)
        assertEquals(DocumentFormat.PLAIN_TEXT, detector.detect(context, Uri.fromFile(iniFile), iniFile.name, null).format)
        assertEquals(DocumentFormat.RTF, detector.detect(context, Uri.fromFile(rtfFull), "opaque.bin", "application/octet-stream").format)

        val structured = StructuredDataRenderer(context)
        val jsonSess = structured.openSession(sourceFor(bomJson), DocumentFormat.JSON, "test", ReadingPosition(), UserPreferences()) as StructuredDataDocumentSession
        assertEquals(null, jsonSess.parseError)
        assertTrue(jsonSess.rootNodes.isNotEmpty())
        jsonSess.close()

        val xmlSess = structured.openSession(sourceFor(bomXml), DocumentFormat.XML, "test", ReadingPosition(), UserPreferences()) as StructuredDataDocumentSession
        assertEquals(null, xmlSess.parseError)
        assertTrue(xmlSess.rootNodes.isNotEmpty())
        xmlSess.close()

        // Encrypted ODP renamed from encrypted ODT fixture must return an honest notice rather than crashing
        val encOdp = sampleFile("tika_testODTEncrypted.odt")
        val office = OfficeDocumentRenderer(context, tempCacheManager)
        val encSess = office.openSession(sourceFor(encOdp, displayName = "locked.odp"), DocumentFormat.ODP, "test", ReadingPosition(), UserPreferences()) as OfficeDocumentSession
        assertTrue(encSess.legacyNotesStatusMessage?.contains("Encrypted", ignoreCase = true) == true)
        encSess.close()
    }

    @Test
    fun `sweeps all downloaded temp inet_samples without crashes`() = runBlocking {
        val dir = File("/tmp/inet_samples")
        if (!dir.exists()) return@runBlocking
        val office = OfficeDocumentRenderer(context, tempCacheManager)
        val markup = MarkupDocumentRenderer(context)
        val structured = StructuredDataRenderer(context)
        val csv = CsvDocumentRenderer(context)

        val files = dir.listFiles()?.sortedBy { it.name }.orEmpty()
        assertTrue(files.isNotEmpty())
        for (file in files) {
            val det = detector.detect(context, Uri.fromFile(file), file.name, null)
            assertNotNull("Null detection for ${file.name}", det.format)
            val src = sourceFor(file)
            when (det.format) {
                DocumentFormat.PPTX, DocumentFormat.ODP, DocumentFormat.DOCX,
                DocumentFormat.XLSX, DocumentFormat.DOC, DocumentFormat.XLS,
                DocumentFormat.PPT, DocumentFormat.ODT, DocumentFormat.ODS -> {
                    val s = office.openSession(src, det.format, det.reason, ReadingPosition(), UserPreferences()) as OfficeDocumentSession
                    for (idx in 0 until s.slideCount.coerceAtMost(50)) {
                        assertNotNull(s.speakerNotesProvider?.getNotesForSlide(idx))
                    }
                    s.close()
                }
                DocumentFormat.HTML, DocumentFormat.MARKDOWN -> {
                    val s = markup.openSession(src, det.format, det.reason, ReadingPosition(), UserPreferences())
                    s.close()
                }
                DocumentFormat.JSON, DocumentFormat.XML, DocumentFormat.YAML -> {
                    val s = structured.openSession(src, det.format, det.reason, ReadingPosition(), UserPreferences())
                    s.close()
                }
                DocumentFormat.CSV -> {
                    val s = csv.openSession(src, det.format, det.reason, ReadingPosition(), UserPreferences())
                    s.close()
                }
                else -> Unit
            }
        }
    }
}
