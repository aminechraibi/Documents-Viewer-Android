package com.example.features.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.core.database.DocumentLibraryRepository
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
    val snackbarMessage: String? = null
)

class SettingsViewModel(
    private val preferencesRepository: UserPreferencesRepository,
    private val libraryRepository: DocumentLibraryRepository,
    private val tempCacheManager: TempCacheManager,
    private val renderMemoryCache: RenderMemoryCache,
    private val rendererRegistry: RendererRegistry
) : ViewModel() {

    private val cacheRefreshTrigger = MutableStateFlow(0)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        preferencesRepository.preferencesFlow,
        libraryRepository.authorizedFoldersFlow,
        cacheRefreshTrigger,
        snackbarMessage
    ) { prefs, folders, _, msg ->
        SettingsUiState(
            preferences = prefs,
            authorizedFolders = folders,
            diskCacheBytes = tempCacheManager.getCurrentCacheUsageBytes(),
            memoryCacheBytes = renderMemoryCache.currentSizeBytes(),
            rendererStatuses = rendererRegistry.getRendererStatuses(),
            snackbarMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState(rendererStatuses = rendererRegistry.getRendererStatuses())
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
                rendererRegistry = container.rendererRegistry
            ) as T
        }
    }
}
