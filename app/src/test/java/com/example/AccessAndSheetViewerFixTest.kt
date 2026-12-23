package com.example

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.example.core.storage.OpenDocumentWithInitialUriContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccessAndSheetViewerFixTest {

    @Test
    fun `OpenDocumentWithInitialUriContract requests persistable read grant and initial uri`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val contract = OpenDocumentWithInitialUriContract()
        val initialUri = Uri.parse("content://com.android.providers.downloads.documents/document/123")

        val intent = contract.createIntent(context, initialUri)

        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertEquals("*/*", intent.type)
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertTrue((intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0)
        assertEquals(
            initialUri,
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI)
        )
    }

    @Test
    fun `OpenDocumentWithInitialUriContract omits EXTRA_INITIAL_URI for null input`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val contract = OpenDocumentWithInitialUriContract()

        val intent = contract.createIntent(context, null)

        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertFalse(intent.hasExtra(DocumentsContract.EXTRA_INITIAL_URI))
    }

    @Test
    fun `sheet_viewer avoids CSS zoom and border-collapse collapse and trims empty ranges`() {
        val candidates = listOf(
            File("src/main/assets/office_viewer/sheet_viewer.html"),
            File("app/src/main/assets/office_viewer/sheet_viewer.html")
        )
        val html = candidates.first { it.exists() }.readText()

        assertFalse("Must not use non-standard CSS style.zoom", html.contains(".style.zoom"))
        assertFalse("Must not combine border-collapse: collapse with sticky headers", html.contains("border-collapse: collapse"))
        assertTrue(html.contains("border-collapse: separate"))
        assertTrue(html.contains("position: fixed"))
        assertTrue(html.contains("min-height: 0"))
        assertTrue(html.contains("computeSheetBounds"))
        assertTrue(html.contains("pickInitialSheetIndex"))
        assertTrue(html.contains("col-controls"))
        assertTrue(html.contains("XMLHttpRequest"))
        assertTrue(html.contains("unhandledrejection"))
    }

    @Test
    fun `LocalCopyManager saves copies privately and rejects deletes outside saved_copies`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = com.example.core.storage.LocalCopyManager(context)
        manager.clearAllSavedCopies()

        val sourceFile = File(context.cacheDir, "whatsapp_sample.xlsx").apply {
            writeText("mock-xlsx-bytes")
        }
        val outsideFile = File(context.filesDir, "keep_me.txt").apply {
            writeText("do-not-delete")
        }

        val saved = manager.saveCopy(
            sourceUri = Uri.fromFile(sourceFile),
            displayName = "shared_sheet.xlsx",
            expectedSizeBytes = sourceFile.length()
        )
        val savedUri = Uri.fromFile(saved).toString()

        assertTrue(saved.exists())
        assertTrue(saved.name.endsWith(".xlsx"))
        assertTrue(manager.isSavedCopyUri(savedUri))
        assertFalse(manager.isSavedCopyUri(Uri.fromFile(outsideFile).toString()))
        assertFalse(manager.deleteIfSavedCopy(Uri.fromFile(outsideFile).toString()))
        assertTrue(outsideFile.exists())
        assertEquals(sourceFile.length(), manager.getSavedCopiesUsageBytes())

        assertTrue(manager.deleteIfSavedCopy(savedUri))
        assertFalse(saved.exists())
        assertEquals(0L, manager.getSavedCopiesUsageBytes())
    }

    @Test
    fun `DocumentLibraryRepository migrates recents favorites bookmarks and cleans up unreferenced copies`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val app = context as DocumentsViewerApplication
        val repo = app.container.libraryRepository
        val manager = app.container.localCopyManager
        repo.clearAllLocalData()

        val srcFile = File(context.cacheDir, "wa_report.pdf").apply { writeText("pdf-data") }
        val saved = manager.saveCopy(Uri.fromFile(srcFile), "wa_report.pdf", srcFile.length())
        val oldUri = "content://com.whatsapp.provider.media/item/999"
        val newUri = Uri.fromFile(saved).toString()
        val source = com.example.core.model.DocumentSource(
            uriString = oldUri,
            displayName = "wa_report.pdf",
            mimeType = "application/pdf",
            sizeBytes = srcFile.length(),
            lastModifiedMillis = 1000L,
            isPersistable = false
        )

        repo.recordOpenedDocument(source, com.example.core.model.DocumentFormat.PDF, saveToHistory = true)
        repo.toggleFavorite(source, com.example.core.model.DocumentFormat.PDF)
        repo.addBookmark(oldUri, "Page 3", com.example.core.model.ReadingPosition(pageIndex = 2))

        repo.migrateUriToLocalCopy(
            oldUriString = oldUri,
            newLocalUriString = newUri,
            source = source,
            format = com.example.core.model.DocumentFormat.PDF,
            position = com.example.core.model.ReadingPosition(pageIndex = 2),
            savedSizeBytes = saved.length()
        )

        val exported = repo.exportAllEntities()
        assertEquals(listOf(newUri), exported.recents.map { it.uriString })
        assertEquals(listOf(newUri), exported.favorites.map { it.uriString })
        assertEquals(listOf(newUri), exported.bookmarks.map { it.uriString })
        assertTrue(saved.exists())

        // Removing from recents keeps the saved file because it is still favorited
        repo.removeRecent(newUri)
        assertTrue(saved.exists())

        // Removing from favorites deletes the now-unreferenced saved file
        repo.removeFavorite(newUri)
        assertFalse(saved.exists())
    }
}
