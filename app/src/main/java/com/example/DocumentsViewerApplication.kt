package com.example

import android.app.Application
import com.example.core.database.AppDatabase
import com.example.core.database.DocumentLibraryRepository
import com.example.core.logging.DiagnosticLogger
import com.example.core.rendering.DocumentTypeDetector
import com.example.core.rendering.RendererRegistry
import com.example.core.storage.BackupManager
import com.example.core.storage.LocalCopyManager
import com.example.core.storage.RenderMemoryCache
import com.example.core.storage.SafDocumentHelper
import com.example.core.storage.TempCacheManager
import com.example.core.storage.UserPreferencesRepository
import com.example.renderers.epub.EpubDocumentRenderer
import com.example.renderers.markup.MarkupDocumentRenderer
import com.example.renderers.office.LibreOfficeKitBridge
import com.example.renderers.office.OfficeDocumentRenderer
import com.example.renderers.pdf.PdfDocumentRenderer
import com.example.renderers.structureddata.CsvDocumentRenderer
import com.example.renderers.structureddata.StructuredDataRenderer
import com.example.renderers.textcode.TextCodeRenderer

class AppContainer(application: Application) {
    val typeDetector: DocumentTypeDetector by lazy { DocumentTypeDetector() }
    val tempCacheManager: TempCacheManager by lazy {
        TempCacheManager(application).apply { cleanupStaleOnStartup() }
    }
    val localCopyManager: LocalCopyManager by lazy { LocalCopyManager(application) }
    val renderMemoryCache: RenderMemoryCache by lazy { RenderMemoryCache() }
    val safHelper: SafDocumentHelper by lazy { SafDocumentHelper(application, typeDetector) }
    val preferencesRepository: UserPreferencesRepository by lazy { UserPreferencesRepository(application) }
    val database: AppDatabase by lazy { AppDatabase.getInstance(application) }
    val libraryRepository: DocumentLibraryRepository by lazy {
        DocumentLibraryRepository(database, safHelper, localCopyManager)
    }
    val diagnosticLogger: DiagnosticLogger by lazy { DiagnosticLogger(application) }
    val backupManager: BackupManager by lazy {
        BackupManager(application, preferencesRepository, libraryRepository)
    }

    val rendererRegistry: RendererRegistry by lazy {
        val renderers = listOf(
            PdfDocumentRenderer(application, tempCacheManager, renderMemoryCache),
            TextCodeRenderer(application, tempCacheManager),
            MarkupDocumentRenderer(application),
            StructuredDataRenderer(application),
            CsvDocumentRenderer(application),
            OfficeDocumentRenderer(application, tempCacheManager),
            EpubDocumentRenderer(application)
        )
        RendererRegistry(
            renderers = renderers,
            officeEngineAvailable = LibreOfficeKitBridge.isAvailable
        )
    }
}

class DocumentsViewerApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.diagnosticLogger.installUncaughtExceptionHandler()
        registerComponentCallbacks(container.renderMemoryCache)
    }
}
