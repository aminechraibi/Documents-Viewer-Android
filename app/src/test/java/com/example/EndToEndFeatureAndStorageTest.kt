package com.example

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.AppLanguage
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.ThemeMode
import com.example.core.model.UserPreferences
import com.example.core.rendering.CsvDocumentSession
import com.example.core.rendering.SpeakerNotesResult
import com.example.core.rendering.StructuredDataDocumentSession
import com.example.core.storage.TempCacheManager
import com.example.features.viewer.ViewerContentState
import com.example.features.viewer.ViewerViewModel
import com.example.renderers.structureddata.CsvDocumentRenderer
import com.example.renderers.structureddata.StructuredDataRenderer
import com.example.renderers.textcode.TextCodeRenderer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EndToEndFeatureAndStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var app: DocumentsViewerApplication
    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext<Application>() as DocumentsViewerApplication
        container = app.container
    }

    @org.junit.After
    fun tearDown() = runBlocking {
        container.libraryRepository.clearHistory()
        container.libraryRepository.clearBookmarks()
    }

    @Test
    fun `Room history favorites bookmarks and reading position persist end to end`() = runBlocking {
        val repo = container.libraryRepository
        repo.clearHistory()
        repo.clearBookmarks()

        val uriStr = "content://com.android.providers.downloads/document/42"
        val source = DocumentSource(
            uriString = uriStr,
            displayName = "deck.pptx",
            mimeType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            sizeBytes = 4096L
        )
        repo.recordOpenedDocument(
            source = source,
            format = DocumentFormat.PPTX,
            saveToHistory = true
        )
        repo.updateReadingPosition(uriStr, ReadingPosition(pageIndex = 3, zoomFactor = 1.5f))

        val recentList = repo.recentDocumentsFlow.first()
        assertTrue(recentList.any { it.uriString == uriStr && it.readingPosition.pageIndex == 3 })

        val nowFav = repo.toggleFavorite(
            source = source,
            format = DocumentFormat.PPTX
        )
        assertTrue(nowFav)
        val favs = repo.favoriteDocumentsFlow.first()
        assertTrue(favs.any { it.uriString == uriStr })

        repo.addBookmark(uriStr, "Slide 4", ReadingPosition(pageIndex = 3))
        val bookmarks = repo.observeBookmarks(uriStr).first()
        assertEquals(1, bookmarks.size)
        assertEquals("Slide 4", bookmarks.first().label)

        repo.removeBookmark(bookmarks.first().id)
        assertTrue(repo.observeBookmarks(uriStr).first().isEmpty())

        repo.removeFavorite(uriStr)
        assertFalse(repo.favoriteDocumentsFlow.first().any { it.uriString == uriStr })

        repo.clearHistory()
        assertTrue(repo.recentDocumentsFlow.first().isEmpty())
    }

    @Test
    fun `DataStore preferences update language theme and speaker notes defaults`() = runBlocking {
        val prefsRepo = container.preferencesRepository
        prefsRepo.update {
            it.copy(
                language = AppLanguage.FRENCH,
                themeMode = ThemeMode.DARK,
                speakerNotesDefaultOn = true,
                speakerNotesFontSizeSp = 18
            )
        }
        val updated = prefsRepo.preferencesFlow.first()
        assertEquals(AppLanguage.FRENCH, updated.language)
        assertEquals(ThemeMode.DARK, updated.themeMode)
        assertTrue(updated.speakerNotesDefaultOn)
        assertEquals(18, updated.speakerNotesFontSizeSp)

        // Restore English default so Activity tests stay predictable
        prefsRepo.update { UserPreferences() }
    }

    @Test
    fun `TextCodeRenderer large-file sparse index streams lines searches and switches encoding`() = runBlocking {
        val logFile = tempFolder.newFile("large_app.log")
        logFile.bufferedWriter(StandardCharsets.UTF_8).use { w ->
            for (i in 1..1500) {
                w.write("2026-12-04T00:00:00Z INFO event_line_$i payload=alpha_beta\n")
            }
        }
        val source = com.example.core.model.DocumentSource(
            uriString = Uri.fromFile(logFile).toString(),
            displayName = logFile.name,
            mimeType = "text/plain",
            sizeBytes = logFile.length()
        )
        val renderer = TextCodeRenderer(app, TempCacheManager(app))
        val session = renderer.openWithEncoding(
            source = source,
            format = DocumentFormat.PLAIN_TEXT,
            detectionReason = "test",
            preferredEncoding = "AUTO",
            largeFileThresholdBytes = 10_000L // force large-file streaming mode
        )
        try {
            assertTrue(session.isLargeFileMode)
            assertTrue(session.totalLines >= 1500)

            val window = session.readLineWindow(startLine = 900, count = 5)
            assertEquals(5, window.size)
            assertEquals(900, window.first().lineNumber)
            assertTrue(window.first().content.contains("event_line_900"))

            val matches = session.searchLines("event_line_1234", maxMatches = 10)
            assertEquals(1, matches.size)
            assertEquals(1234, matches.first().lineNumber)

            val isoSession = session.reopenWithEncoding("ISO-8859-1")
            assertEquals("ISO-8859-1", isoSession.currentEncoding)
            isoSession.close()
        } finally {
            session.close()
        }
    }

    @Test
    fun `CsvDocumentRenderer searches rows and switches delimiter`() = runBlocking {
        val csvFile = tempFolder.newFile("semi.csv").apply {
            writeText("id;name;city\n1;Alice;Paris\n2;Bob;Tokyo\n")
        }
        val renderer = CsvDocumentRenderer(app)
        val src = com.example.core.model.DocumentSource(Uri.fromFile(csvFile).toString(), "semi.csv", "text/csv", csvFile.length())
        val session = renderer.openSession(src, DocumentFormat.CSV, "test", ReadingPosition(), UserPreferences()) as CsvDocumentSession
        assertEquals(';', session.delimiter)
        assertEquals(listOf("id", "name", "city"), session.headers)
        val hits = session.search("Tokyo", 10)
        assertEquals(1, hits.size)
        assertEquals(1, hits.first().rowIndex)

        val commaReopened = session.reopenWithDelimiter(',')
        assertEquals(',', commaReopened.delimiter)
        commaReopened.close()
        session.close()
    }

    @Test
    fun `StructuredDataRenderer handles JSONL and enforces XML max depth guard`() = runBlocking {
        val jsonlFile = tempFolder.newFile("events.jsonl").apply {
            writeText("{\"id\":1}\n{\"id\":2}\nnot-json\n")
        }
        val renderer = StructuredDataRenderer(app)
        val jsonlSrc = com.example.core.model.DocumentSource(Uri.fromFile(jsonlFile).toString(), "events.jsonl", null, jsonlFile.length())
        val jsonlSess = renderer.openSession(jsonlSrc, DocumentFormat.JSONL, "test", ReadingPosition(), UserPreferences()) as StructuredDataDocumentSession
        assertEquals(3, jsonlSess.rootNodes.size)
        assertTrue("Expected Line 3 error, got: ${jsonlSess.parseError}", jsonlSess.parseError?.contains("Line 3") == true)
        jsonlSess.close()

        // Deeply nested XML beyond MAX_TREE_DEPTH (64) must fail gracefully with parseError
        val deepXml = buildString {
            repeat(80) { append("<a>") }
            append("x")
            repeat(80) { append("</a>") }
        }
        val xmlFile = tempFolder.newFile("deep.xml").apply { writeText(deepXml) }
        val xmlSrc = com.example.core.model.DocumentSource(Uri.fromFile(xmlFile).toString(), "deep.xml", null, xmlFile.length())
        val xmlSess = renderer.openSession(xmlSrc, DocumentFormat.XML, "test", ReadingPosition(), UserPreferences()) as StructuredDataDocumentSession
        assertTrue("Expected depth limit error, got: ${xmlSess.parseError}", xmlSess.parseError?.contains("depth limit", ignoreCase = true) == true)
        xmlSess.close()
    }

    @Test
    fun `ViewerViewModel opens real PPTX and loads speaker notes on toggle`() = runBlocking {
        val stream = javaClass.classLoader!!.getResourceAsStream("internet_samples/poi_SampleShow.pptx")!!
        val pptxFile = tempFolder.newFile("SampleShow.pptx")
        stream.use { input -> pptxFile.outputStream().use { input.copyTo(it) } }

        val vm = ViewerViewModel.Factory(app, container).create(ViewerViewModel::class.java)
        val collector = launch { vm.uiState.collect {} }
        try {
            vm.openUri(Uri.fromFile(pptxFile).toString(), 0)

            val deadlineReady = System.currentTimeMillis() + 5_000
            while (vm.uiState.value.contentState is ViewerContentState.Loading && System.currentTimeMillis() < deadlineReady) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                kotlinx.coroutines.delay(25)
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val contentState = vm.uiState.value.contentState
            assertTrue("Expected Ready state, got $contentState", contentState is ViewerContentState.Ready)
            val ready = contentState as ViewerContentState.Ready
            assertEquals(DocumentFormat.PPTX, ready.session.format)
            assertFalse(vm.uiState.value.speakerNotesEnabled)

            vm.toggleSpeakerNotes()
            val deadlineNotes = System.currentTimeMillis() + 5_000
            while (vm.uiState.value.speakerNotesResult == null && System.currentTimeMillis() < deadlineNotes) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                kotlinx.coroutines.delay(25)
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue("Expected Available speaker notes, got ${vm.uiState.value.speakerNotesResult}", vm.uiState.value.speakerNotesResult is SpeakerNotesResult.Available)
            vm.cancelOpening()
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun `RendererRegistry opens all major document formats cleanly`() = runBlocking {
        val fixtures = listOf(
            "internet_samples/sample_md.md" to DocumentFormat.MARKDOWN,
            "internet_samples/sample_pdf.pdf" to DocumentFormat.PDF,
            "internet_samples/poi_SampleShow.pptx" to DocumentFormat.PPTX,
            "internet_samples/tika_testODPMacro.odp" to DocumentFormat.ODP,
            "internet_samples/sample_epub.epub" to DocumentFormat.EPUB,
            "internet_samples/sample_csv.csv" to DocumentFormat.CSV,
            "internet_samples/tika_resume.html" to DocumentFormat.HTML,
            "internet_samples/sample_json.json" to DocumentFormat.JSON,
            "internet_samples/sample_xml.xml" to DocumentFormat.XML,
            "internet_samples/sample_yaml.yaml" to DocumentFormat.YAML,
            "internet_samples/sample_poi.docx" to DocumentFormat.DOCX,
            "internet_samples/sample_poi.xlsx" to DocumentFormat.XLSX
        )

        for ((resourcePath, expectedFormat) in fixtures) {
            val fileName = resourcePath.substringAfterLast('/')
            val tempFile = tempFolder.newFile(fileName)
            javaClass.classLoader!!.getResourceAsStream(resourcePath)!!.use { input ->
                tempFile.outputStream().use { input.copyTo(it) }
            }
            val uri = Uri.fromFile(tempFile)
            val source = container.safHelper.resolveDocumentSource(uri, 0)
            assertTrue("Expected readable DocumentSource for $fileName", source != null)
            val detection = container.typeDetector.detect(app, uri, source!!.displayName, source.mimeType)
            assertEquals("Format mismatch for $fileName", expectedFormat, detection.format)
            try {
                val session = container.rendererRegistry.openDocument(
                    source = source,
                    detection = detection,
                    initialPosition = ReadingPosition(),
                    preferences = UserPreferences()
                )
                try {
                    assertFalse(
                        "Unexpected UnsupportedDocumentSession for $fileName",
                        session is com.example.core.rendering.UnsupportedDocumentSession
                    )
                } finally {
                    session.close()
                }
            } catch (e: LinkageError) {
                // Robolectric host JVM lacks ART native FileDescriptor.getOwnerId$() used by Android SDK 36 PdfRenderer
                assertEquals(
                    "LinkageError only expected for native PdfRenderer on Robolectric JVM",
                    DocumentFormat.PDF,
                    expectedFormat
                )
            }
        }
    }

    @Test
    fun `ViewerViewModel replaceSession closes previous session and preserves new session`() = runBlocking {
        val f1 = tempFolder.newFile("utf8.txt").apply { writeText("hello") }
        val f2 = tempFolder.newFile("latin1.txt").apply { writeText("hello") }
        val renderer = TextCodeRenderer(app, TempCacheManager(app))
        val s1 = renderer.openWithEncoding(
            source = DocumentSource(Uri.fromFile(f1).toString(), "utf8.txt", "text/plain", f1.length()),
            format = DocumentFormat.PLAIN_TEXT,
            detectionReason = "test",
            preferredEncoding = "UTF-8",
            largeFileThresholdBytes = 1024L * 1024L
        )
        val s2 = renderer.openWithEncoding(
            source = DocumentSource(Uri.fromFile(f2).toString(), "latin1.txt", "text/plain", f2.length()),
            format = DocumentFormat.PLAIN_TEXT,
            detectionReason = "test",
            preferredEncoding = "ISO-8859-1",
            largeFileThresholdBytes = 1024L * 1024L
        )

        var firstClosed = false
        val trackedFirst = object : com.example.core.rendering.TextCodeDocumentSession by s1 {
            override fun close() {
                firstClosed = true
                s1.close()
            }
        }
        val vm = ViewerViewModel.Factory(app, container).create(ViewerViewModel::class.java)
        val collector = launch { vm.uiState.collect {} }
        try {
            vm.replaceSession(trackedFirst)
            assertFalse(firstClosed)
            vm.replaceSession(s2)
            assertTrue("Expected previous session to be closed on replaceSession", firstClosed)
            val deadline = System.currentTimeMillis() + 3_000
            while ((vm.uiState.value.contentState as? ViewerContentState.Ready)?.session !== s2 &&
                System.currentTimeMillis() < deadline
            ) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                kotlinx.coroutines.delay(20)
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val ready = vm.uiState.value.contentState as? ViewerContentState.Ready
            assertTrue("Expected Ready(s2), got ${vm.uiState.value.contentState}", ready?.session === s2)
        } finally {
            vm.cancelOpening()
            collector.cancel()
        }
    }

    @Test
    fun `HomeViewModel toggleScannedFavorite persists favorite state in Room`() = runBlocking {
        val repo = container.libraryRepository
        val uri = "content://com.example.tree/document/99"
        repo.removeFavorite(uri)

        val homeVm = com.example.features.home.HomeViewModel.Factory(container)
            .create(com.example.features.home.HomeViewModel::class.java)
        val doc = com.example.core.model.FolderScannedDocument(
            uriString = uri,
            displayName = "notes.md",
            mimeType = "text/markdown",
            sizeBytes = 512L,
            lastModifiedMillis = 1234L,
            format = DocumentFormat.MARKDOWN,
            isFavorite = false
        )

        homeVm.toggleScannedFavorite(doc)
        val deadline = System.currentTimeMillis() + 3_000
        while (!repo.favoriteDocumentsFlow.first().any { it.uriString == uri } && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(20)
        }
        assertTrue(repo.favoriteDocumentsFlow.first().any { it.uriString == uri })
        repo.removeFavorite(uri)
    }
}
