package com.example

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.core.logging.DiagnosticLevel
import com.example.core.logging.DiagnosticLogger
import com.example.core.model.AppLanguage
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentSource
import com.example.core.model.ThemeMode
import com.example.core.model.UserPreferences
import com.example.core.storage.BackupImportResult
import com.example.core.storage.BackupManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DiagnosticsAndBackupTest {

    private lateinit var app: DocumentsViewerApplication
    private lateinit var logger: DiagnosticLogger
    private lateinit var backupManager: BackupManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext<Application>() as DocumentsViewerApplication
        logger = DiagnosticLogger(app, maxBytes = 4096L)
        backupManager = app.container.backupManager
        runBlocking {
            logger.clear()
            app.container.libraryRepository.clearAllLocalData()
            app.container.preferencesRepository.update { UserPreferences() }
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            logger.clear()
            app.container.libraryRepository.clearAllLocalData()
            app.container.preferencesRepository.update { UserPreferences() }
        }
    }

    @Test
    fun `diagnostic logger deduplicates identical entries and increments count`() {
        runBlocking {
            logger.recordNow(DiagnosticLevel.WARN, "PdfRenderer", "Corrupt xref table")
            logger.recordNow(DiagnosticLevel.WARN, "PdfRenderer", "Corrupt xref table")
            logger.recordNow(DiagnosticLevel.ERROR, "OfficeViewer", "Unsupported OLE2 stream")

            val entries = logger.getEntries()
            assertEquals(2, entries.size)
            val latest = entries[0]
            val deduped = entries[1]
            assertEquals(DiagnosticLevel.ERROR, latest.level)
            assertEquals(1, latest.count)
            assertEquals(DiagnosticLevel.WARN, deduped.level)
            assertEquals(2, deduped.count)
            assertTrue(deduped.firstSeenIso.isNotBlank())
            assertTrue(deduped.lastSeenIso.isNotBlank())
        }
    }

    @Test
    fun `diagnostic logger enforces strict size cap by evicting oldest entries`() {
        runBlocking {
            val smallLogger = DiagnosticLogger(app, maxBytes = 1200L)
            smallLogger.clear()
            repeat(20) { idx ->
                smallLogger.recordNow(
                    level = DiagnosticLevel.ERROR,
                    tag = "StressTag$idx",
                    message = "Repeated overflow test message #$idx " + "x".repeat(120)
                )
            }
            val sizeBytes = smallLogger.getStorageSizeBytes()
            assertTrue("Expected size <= 1200 bytes, got $sizeBytes", sizeBytes <= 1200L)
            val entries = smallLogger.getEntries()
            assertTrue("Expected at least one newest entry retained", entries.isNotEmpty())
            assertEquals("StressTag19", entries.first().tag)
            smallLogger.clear()
        }
    }

    @Test
    fun `diagnostic logger redacts secrets emails and query params and formats AI report`() {
        runBlocking {
            val fakeGoogleKey = "AIza" + "SyFakeTestKey1234567890abcdef"
            val raw = "token=supersecret123 user@example.com key=$fakeGoogleKey content://com.doc/file?token=abc&user=bob"
            logger.recordNow(DiagnosticLevel.ERROR, "SecurityTest", raw)

            val report = logger.formatReportForAi()
            assertTrue(report.contains("=== Diagnostics Report ==="))
            assertTrue(report.contains("Documents Viewer"))
            assertTrue(report.contains("1.3.0"))
            assertFalse("Must redact API key", report.contains(fakeGoogleKey))
            assertFalse("Must redact token value", report.contains("supersecret123"))
            assertFalse("Must redact email", report.contains("user@example.com"))
            assertFalse("Must redact content URI query", report.contains("user=bob"))
            assertTrue(report.contains("[REDACTED"))
        }
    }

    @Test
    fun `diagnostic logger reads real app version metadata from PackageManager`() {
        val info = logger.getAppVersionInfo()
        assertEquals("Documents Viewer", info.appName)
        assertEquals("1.3.0", info.versionName)
        assertEquals(4L, info.versionCode)
        assertEquals(app.packageName, info.packageName)
    }

    @Test
    fun `backup manager round trips preferences recents favorites and bookmarks`() {
        runBlocking {
            app.container.preferencesRepository.update {
                it.copy(
                    language = AppLanguage.FRENCH,
                    themeMode = ThemeMode.DARK,
                    speakerNotesDefaultOn = true,
                    codeFontSizeSp = 18
                )
            }
            val source = DocumentSource(
                uriString = "content://com.example.docs/sample.pdf",
                displayName = "sample.pdf",
                mimeType = "application/pdf",
                sizeBytes = 2048L
            )
            app.container.libraryRepository.recordOpenedDocument(source, DocumentFormat.PDF, saveToHistory = true)
            app.container.libraryRepository.toggleFavorite(source, DocumentFormat.PDF)
            app.container.libraryRepository.addBookmark(
                uriString = source.uriString,
                label = "Chapter 2",
                position = com.example.core.model.ReadingPosition(pageIndex = 4)
            )

            val json = backupManager.buildBackupJson()
            assertFalse("Backup JSON must not embed passwords", json.contains("ANDROID_KEYSTORE_PASSWORD"))

            // Wipe local state completely
            app.container.libraryRepository.clearAllLocalData()
            app.container.preferencesRepository.update { UserPreferences() }
            assertTrue(app.container.libraryRepository.recentDocumentsFlow.first().isEmpty())

            // Restore from JSON
            val result = backupManager.importFromJson(json)
            assertTrue("Expected success, got $result", result is BackupImportResult.Success)
            val summary = (result as BackupImportResult.Success).summary
            assertEquals(1, summary.recentsCount)
            assertEquals(1, summary.favoritesCount)
            assertEquals(1, summary.bookmarksCount)

            val restoredPrefs = app.container.preferencesRepository.preferencesFlow.first()
            assertEquals(AppLanguage.FRENCH, restoredPrefs.language)
            assertEquals(ThemeMode.DARK, restoredPrefs.themeMode)
            assertTrue(restoredPrefs.speakerNotesDefaultOn)
            assertEquals(18, restoredPrefs.codeFontSizeSp)
            assertEquals(1, app.container.libraryRepository.recentDocumentsFlow.first().size)
            assertEquals(1, app.container.libraryRepository.favoriteDocumentsFlow.first().size)
            assertEquals(1, app.container.libraryRepository.observeBookmarks(source.uriString).first().size)
        }
    }

    @Test
    fun `backup manager rejects malformed JSON wrong schema wrong appId and filters unsafe URIs`() {
        runBlocking {
            assertTrue(backupManager.importFromJson("not-json") is BackupImportResult.Error)
            assertTrue(backupManager.importFromJson("""{"schemaVersion":99}""") is BackupImportResult.Error)
            assertTrue(
                backupManager.importFromJson("""{"schemaVersion":1,"appId":"com.other.app"}""")
                    is BackupImportResult.Error
            )

            val mixedUriBackup = """
                {
                  "schemaVersion": 1,
                  "appId": "${app.packageName}",
                  "recents": [
                    {"uriString": "https://evil.example/doc.pdf", "displayName": "evil.pdf", "formatId": "pdf"},
                    {"uriString": "javascript:alert(1)", "displayName": "xss.html", "formatId": "html"},
                    {"uriString": "content://com.example.docs/safe.txt", "displayName": "safe.txt", "formatId": "txt"}
                  ]
                }
            """.trimIndent()

            val res = backupManager.importFromJson(mixedUriBackup)
            assertTrue(res is BackupImportResult.Success)
            assertEquals(1, (res as BackupImportResult.Success).summary.recentsCount)
            assertEquals("safe.txt", app.container.libraryRepository.recentDocumentsFlow.first().single().displayName)
        }
    }
}
