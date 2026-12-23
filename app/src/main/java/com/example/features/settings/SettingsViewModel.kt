package com.example.features.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.core.database.DocumentLibraryRepository
import com.example.core.logging.AppVersionInfo
import com.example.core.logging.DiagnosticEntry
import com.example.core.logging.DiagnosticLogger
import com.example.core.model.AppLanguage
import com.example.core.model.AuthorizedFolderItem
import com.example.core.model.OrientationPreference
import com.example.core.model.SortOrder
import com.example.core.model.SyntaxThemePreference
import com.example.core.model.ThemeMode
import com.example.core.model.ThumbnailQuality
import com.example.core.model.UserPreferences
import com.example.core.model.ViewMode
import com.example.core.rendering.RendererRegistry
import com.example.core.rendering.RendererStatusSummary
import com.example.core.storage.BackupImportResult
import com.example.core.storage.BackupManager
import com.example.core.storage.RenderMemoryCache
import com.example.core.storage.TempCacheManager
import com.example.core.storage.UserPreferencesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val preferences: UserPreferences = UserPreferences(),
    val authorizedFolders: List<AuthorizedFolderItem> = emptyList(),
    val diskCacheBytes: Long = 0L,
    val memoryCacheBytes: Int = 0,
    val rendererStatuses: List<RendererStatusSummary> = emptyList(),
    val appVersionInfo: AppVersionInfo = AppVersionInfo("Documents Viewer", "Unknown", 0L, ""),
    val diagnosticsSizeBytes: Long = 0L,
    val diagnosticsEntries: List<DiagnosticEntry> = emptyList(),
    val snackbarMessage: String? = null
)

class SettingsViewModel(
    private val preferencesRepository: UserPreferencesRepository,
    private val libraryRepository: DocumentLibraryRepository,
    private val tempCacheManager: TempCacheManager,
    private val renderMemoryCache: RenderMemoryCache,
    private val rendererRegistry: RendererRegistry,
    private val diagnosticLogger: DiagnosticLogger,
    private val backupManager: BackupManager
) : ViewModel() {

    private val cacheRefreshTrigger = MutableStateFlow(0)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val diagnosticsSizeBytes = MutableStateFlow(0L)
    private val diagnosticsEntries = MutableStateFlow<List<DiagnosticEntry>>(emptyList())
    private val appVersionInfo: AppVersionInfo = diagnosticLogger.getAppVersionInfo()

    init {
        refreshDiagnostics()
    }

    private data class DiagnosticsSnapshot(
        val sizeBytes: Long,
        val entries: List<DiagnosticEntry>
    )

    private val diagnosticsFlow = combine(diagnosticsSizeBytes, diagnosticsEntries) { size, entries ->
        DiagnosticsSnapshot(size, entries)
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        preferencesRepository.preferencesFlow,
        libraryRepository.authorizedFoldersFlow,
        cacheRefreshTrigger,
        diagnosticsFlow,
        snackbarMessage
    ) { prefs, folders, _, diag, msg ->
        SettingsUiState(
            preferences = prefs,
            authorizedFolders = folders,
            diskCacheBytes = tempCacheManager.getCurrentCacheUsageBytes(),
            memoryCacheBytes = renderMemoryCache.currentSizeBytes(),
            rendererStatuses = rendererRegistry.getRendererStatuses(),
            appVersionInfo = appVersionInfo,
            diagnosticsSizeBytes = diag.sizeBytes,
            diagnosticsEntries = diag.entries,
            snackbarMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState(
            rendererStatuses = rendererRegistry.getRendererStatuses(),
            appVersionInfo = appVersionInfo
        )
    )

    fun updatePreferences(transform: (UserPreferences) -> UserPreferences) {
        viewModelScope.launch {
            preferencesRepository.update { current ->
                val updated = transform(current)
                tempCacheManager.diskCacheLimitBytes = updated.diskCacheLimitMb * 1024L * 1024L
                renderMemoryCache.updateLimitMb(updated.memoryCacheLimitMb)
                updated
            }
        }
    }

    fun setLanguage(language: AppLanguage) {
        updatePreferences { it.copy(language = language) }
    }

    fun setDefaultSort(order: SortOrder) {
        updatePreferences { it.copy(defaultSortOrder = order) }
    }

    fun setDefaultViewMode(mode: ViewMode) {
        updatePreferences { it.copy(defaultViewMode = mode) }
    }

    fun setHistoryEnabled(enabled: Boolean) {
        updatePreferences { it.copy(historyEnabled = enabled) }
    }

    fun setAskToSaveSharedCopy(enabled: Boolean) {
        updatePreferences { it.copy(askToSaveSharedCopy = enabled) }
    }

    fun setThemeMode(mode: ThemeMode) {
        updatePreferences { it.copy(themeMode = mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        updatePreferences { it.copy(useDynamicColor = enabled) }
    }

    fun setOrientation(orientation: OrientationPreference) {
        updatePreferences { it.copy(orientationPreference = orientation) }
    }

    fun setSyntaxTheme(theme: SyntaxThemePreference) {
        updatePreferences { it.copy(syntaxTheme = theme) }
    }

    fun setThumbnailQuality(quality: ThumbnailQuality) {
        updatePreferences { it.copy(thumbnailQuality = quality) }
    }

    fun clearCache() {
        viewModelScope.launch {
            tempCacheManager.clearAllCache()
            renderMemoryCache.evictAll()
            cacheRefreshTrigger.value++
            snackbarMessage.value = "Temporary disk & memory caches cleared."
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            libraryRepository.clearHistory()
            snackbarMessage.value = "Reading history cleared."
        }
    }

    fun clearBookmarks() {
        viewModelScope.launch {
            libraryRepository.clearBookmarks()
            snackbarMessage.value = "Bookmarks cleared."
        }
    }

    fun clearAllLocalData() {
        viewModelScope.launch {
            libraryRepository.clearAllLocalData()
            tempCacheManager.clearAllCache()
            renderMemoryCache.evictAll()
            cacheRefreshTrigger.value++
            snackbarMessage.value = "All local history, favorites, bookmarks, folders, and caches cleared."
        }
    }

    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch {
            backupManager.exportToUri(uri)
                .onSuccess { summary ->
                    snackbarMessage.value = "Backup saved (${summary.recentsCount} recents, ${summary.favoritesCount} favorites, ${summary.bookmarksCount} bookmarks)."
                }
                .onFailure { err ->
                    diagnosticLogger.logError("BackupManager", "Failed to export backup JSON", err)
                    refreshDiagnostics()
                    snackbarMessage.value = "Backup export failed: ${err.message ?: "unknown error"}"
                }
        }
    }

    fun importBackupFromUri(uri: Uri) {
        viewModelScope.launch {
            when (val result = backupManager.importFromUri(uri)) {
                is BackupImportResult.Success -> {
                    val s = result.summary
                    snackbarMessage.value = "Restored ${s.recentsCount} recents, ${s.favoritesCount} favorites, ${s.bookmarksCount} bookmarks."
                }
                is BackupImportResult.Error -> {
                    diagnosticLogger.logWarn("BackupManager", "Rejected backup import: ${result.message}")
                    refreshDiagnostics()
                    snackbarMessage.value = result.message
                }
            }
        }
    }

    fun refreshDiagnostics() {
        viewModelScope.launch {
            diagnosticsSizeBytes.value = diagnosticLogger.getStorageSizeBytes()
            diagnosticsEntries.value = diagnosticLogger.getEntries()
        }
    }

    fun copyDiagnostics(context: Context) {
        viewModelScope.launch {
            val report = diagnosticLogger.formatReportForAi()
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Diagnostics Report", report))
                snackbarMessage.value = "Diagnostics report copied."
            } else {
                snackbarMessage.value = "Clipboard service unavailable."
            }
        }
    }

    fun exportDiagnosticsToUri(uri: Uri) {
        viewModelScope.launch {
            diagnosticLogger.exportToUri(uri)
                .onSuccess { bytes ->
                    snackbarMessage.value = "Diagnostics exported ($bytes bytes)."
                }
                .onFailure { err ->
                    diagnosticLogger.logError("Diagnostics", "Failed to export diagnostics report", err)
                    refreshDiagnostics()
                    snackbarMessage.value = "Failed to export diagnostics."
                }
        }
    }

    fun shareDiagnostics(context: Context) {
        viewModelScope.launch {
            diagnosticLogger.writeShareableReportFile()
                .onSuccess { file ->
                    val shareUri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_STREAM, shareUri)
                        putExtra(Intent.EXTRA_TITLE, "Diagnostics Report")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(sendIntent, "Share Diagnostics Report").apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(chooser) }.onFailure {
                        snackbarMessage.value = "No app available to share diagnostics."
                    }
                }
                .onFailure {
                    snackbarMessage.value = "Unable to prepare diagnostics file for sharing."
                }
        }
    }

    fun clearDiagnostics() {
        viewModelScope.launch {
            diagnosticLogger.clear()
            refreshDiagnostics()
            snackbarMessage.value = "Diagnostics logs cleared."
        }
    }

    fun removeAuthorizedFolder(treeUriString: String) {
        viewModelScope.launch {
            libraryRepository.removeAuthorizedFolder(treeUriString)
            snackbarMessage.value = "Folder removed."
        }
    }

    fun openSupportUrl(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_KOFI_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            snackbarMessage.value = "No browser app available to open $SUPPORT_KOFI_URL"
            false
        }
    }

    fun openAppSettingsForDefaults(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            snackbarMessage.value = "Unable to open Android App Info settings."
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    companion object {
        const val SUPPORT_KOFI_URL = "https://ko-fi.com/P5P21ZQGK2"
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(
                preferencesRepository = container.preferencesRepository,
                libraryRepository = container.libraryRepository,
                tempCacheManager = container.tempCacheManager,
                renderMemoryCache = container.renderMemoryCache,
                rendererRegistry = container.rendererRegistry,
                diagnosticLogger = container.diagnosticLogger,
                backupManager = container.backupManager
            ) as T
        }
    }
}
