package com.example.features.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.core.database.DocumentLibraryRepository
import com.example.core.model.AuthorizedFolderItem
import com.example.core.model.DocumentCategory
import com.example.core.model.DocumentFormat
import com.example.core.model.FolderScannedDocument
import com.example.core.model.RecentDocumentItem
import com.example.core.model.SortOrder
import com.example.core.model.ViewMode
import com.example.core.storage.BundledSampleDocument
import com.example.core.storage.BundledSampleRepository
import com.example.core.storage.SafDocumentHelper
import com.example.core.storage.UserPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class HomeCategoryFilter(val label: String, val categories: Set<DocumentCategory>) {
    ALL("All", emptySet()),
    PDF("PDF", setOf(DocumentCategory.PDF)),
    OFFICE("Office & ODF", setOf(DocumentCategory.WORD, DocumentCategory.PRESENTATION, DocumentCategory.OPENDOCUMENT)),
    SPREADSHEETS("Sheets", setOf(DocumentCategory.SPREADSHEET)),
    CODE("Code", setOf(DocumentCategory.SOURCE_CODE, DocumentCategory.SCRIPT, DocumentCategory.BUILD_FILE)),
    MARKUP("Web & MD", setOf(DocumentCategory.MARKDOWN, DocumentCategory.WEB)),
    DATA("Data & Cfg", setOf(DocumentCategory.STRUCTURED_DATA, DocumentCategory.CONFIGURATION)),
    EBOOKS("E-books", setOf(DocumentCategory.EBOOK)),
    TEXT("Text", setOf(DocumentCategory.TEXT, DocumentCategory.OTHER_TEXT))
}

data class HomeUiState(
    val recents: List<RecentDocumentItem> = emptyList(),
    val samples: List<BundledSampleDocument> = emptyList(),
    val folders: List<AuthorizedFolderItem> = emptyList(),
    val scannedFolderDocs: List<FolderScannedDocument> = emptyList(),
    val activeScanFolderName: String? = null,
    val isScanningFolder: Boolean = false,
    val searchQuery: String = "",
    val selectedCategory: HomeCategoryFilter = HomeCategoryFilter.ALL,
    val sortOrder: SortOrder = SortOrder.LAST_OPENED,
    val viewMode: ViewMode = ViewMode.LIST,
    val statusMessage: String? = null
)

class HomeViewModel(
    private val libraryRepository: DocumentLibraryRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val safHelper: SafDocumentHelper,
    private val bundledSampleRepository: BundledSampleRepository
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedCategory = MutableStateFlow(HomeCategoryFilter.ALL)
    private val overrideSortOrder = MutableStateFlow<SortOrder?>(null)
    private val overrideViewMode = MutableStateFlow<ViewMode?>(null)
    private val scannedDocs = MutableStateFlow<List<FolderScannedDocument>>(emptyList())
    private val activeScanFolderName = MutableStateFlow<String?>(null)
    private val activeScanFolderUri = MutableStateFlow<String?>(null)
    private val isScanning = MutableStateFlow(false)
    private val statusMessage = MutableStateFlow<String?>(null)
    private val rawSamples = MutableStateFlow<List<BundledSampleDocument>>(emptyList())

    init {
        viewModelScope.launch {
            rawSamples.value = bundledSampleRepository.getOrMaterializeSamples()
        }
    }

    private var scanJob: Job? = null

    private val filterControlsFlow = combine(
        searchQuery,
        selectedCategory,
        overrideSortOrder,
        overrideViewMode
    ) { query, category, sort, view ->
        FilterControls(query, category, sort, view)
    }

    private val scanControlsFlow = combine(
        scannedDocs,
        activeScanFolderName,
        isScanning,
        statusMessage
    ) { docs, folderName, scanning, msg ->
        ScanControls(docs, folderName, scanning, msg)
    }

    private val libraryAndSamplesFlow = combine(
        libraryRepository.recentDocumentsFlow,
        libraryRepository.authorizedFoldersFlow,
        libraryRepository.favoriteDocumentsFlow,
        rawSamples
    ) { recents, folders, favorites, samples ->
        val favUris = favorites.mapTo(hashSetOf()) { it.uriString }
        val enrichedSamples = samples.map { it.copy(isFavorite = it.uriString in favUris) }
        LibrarySnapshot(recents, folders, enrichedSamples, favUris)
    }

    val uiState: StateFlow<HomeUiState> = combine(
        libraryAndSamplesFlow,
        preferencesRepository.preferencesFlow,
        filterControlsFlow,
        scanControlsFlow
    ) { library, prefs, filters, scan ->
        val activeSort = filters.sortOrder ?: prefs.defaultSortOrder
        val activeView = filters.viewMode ?: prefs.defaultViewMode
        val filteredRecents = library.recents
            .filter { item ->
                val matchesQuery = filters.query.isBlank() ||
                    item.displayName.contains(filters.query, ignoreCase = true) ||
                    item.format.displayName.contains(filters.query, ignoreCase = true)
                val matchesCat = filters.category == HomeCategoryFilter.ALL ||
                    item.format.category in filters.category.categories
                matchesQuery && matchesCat
            }
            .let { list -> sortRecents(list, activeSort) }

        val filteredSamples = library.samples
            .filter { sample ->
                val matchesQuery = filters.query.isBlank() ||
                    sample.displayName.contains(filters.query, ignoreCase = true) ||
                    sample.format.displayName.contains(filters.query, ignoreCase = true) ||
                    sample.description.contains(filters.query, ignoreCase = true)
                val matchesCat = filters.category == HomeCategoryFilter.ALL ||
                    sample.format.category in filters.category.categories
                matchesQuery && matchesCat
            }
            .let { list -> sortSamples(list, activeSort) }

        val filteredScanned = scan.docs
            .map { doc -> doc.copy(isFavorite = doc.uriString in library.favoriteUris) }
            .filter { doc ->
                val matchesQuery = filters.query.isBlank() ||
                    doc.displayName.contains(filters.query, ignoreCase = true)
                val matchesCat = filters.category == HomeCategoryFilter.ALL ||
                    doc.format.category in filters.category.categories
                matchesQuery && matchesCat
            }

        HomeUiState(
            recents = filteredRecents,
            samples = filteredSamples,
            folders = library.folders,
            scannedFolderDocs = filteredScanned,
            activeScanFolderName = scan.activeFolderName,
            isScanningFolder = scan.isScanning,
            searchQuery = filters.query,
            selectedCategory = filters.category,
            sortOrder = activeSort,
            viewMode = activeView,
            statusMessage = scan.statusMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HomeUiState()
    )

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun setCategoryFilter(filter: HomeCategoryFilter) {
        selectedCategory.value = filter
    }

    fun setSortOrder(order: SortOrder) {
        overrideSortOrder.value = order
    }

    fun toggleViewMode() {
        val current = uiState.value.viewMode
        overrideViewMode.value = if (current == ViewMode.LIST) ViewMode.GRID else ViewMode.LIST
    }

    fun toggleFavorite(item: RecentDocumentItem) {
        viewModelScope.launch {
            libraryRepository.setFavorite(
                uriString = item.uriString,
                displayName = item.displayName,
                mimeType = item.mimeType,
                format = item.format,
                sizeBytes = item.sizeBytes,
                makeFavorite = !item.isFavorite
            )
        }
    }

    fun toggleSampleFavorite(sample: BundledSampleDocument) {
        viewModelScope.launch {
            libraryRepository.setFavorite(
                uriString = sample.uriString,
                displayName = sample.displayName,
                mimeType = sample.mimeType,
                format = sample.format,
                sizeBytes = sample.sizeBytes,
                makeFavorite = !sample.isFavorite
            )
        }
    }

    fun toggleScannedFavorite(doc: FolderScannedDocument) {
        viewModelScope.launch {
            libraryRepository.setFavorite(
                uriString = doc.uriString,
                displayName = doc.displayName,
                mimeType = doc.mimeType,
                format = doc.format,
                sizeBytes = doc.sizeBytes,
                makeFavorite = !doc.isFavorite
            )
        }
    }

    fun removeRecent(uriString: String) {
        viewModelScope.launch {
            libraryRepository.removeRecent(uriString)
        }
    }

    fun addAuthorizedFolder(treeUri: Uri) {
        safHelper.tryTakePersistableReadPermission(treeUri)
        val name = safHelper.getTreeDisplayName(treeUri)
        viewModelScope.launch {
            libraryRepository.addAuthorizedFolder(treeUri.toString(), name)
            scanFolder(treeUri, name)
        }
    }

    fun scanFolder(treeUri: Uri, folderName: String) {
        scanJob?.cancel()
        scannedDocs.value = emptyList()
        activeScanFolderName.value = folderName
        activeScanFolderUri.value = treeUri.toString()
        isScanning.value = true
        statusMessage.value = null

        scanJob = viewModelScope.launch {
            try {
                val count = safHelper.scanFolderIncrementally(treeUri) { batch ->
                    scannedDocs.value = scannedDocs.value + batch
                }
                libraryRepository.updateFolderScanSummary(treeUri.toString(), count)
                isScanning.value = false
            } catch (_: CancellationException) {
                isScanning.value = false
                statusMessage.value = "Folder scan cancelled."
            } catch (e: Exception) {
                isScanning.value = false
                statusMessage.value = "Unable to scan folder: ${e.message}"
            }
        }
    }

    fun cancelFolderScan() {
        scanJob?.cancel()
        isScanning.value = false
    }

    fun clearScannedFolderView() {
        scanJob?.cancel()
        isScanning.value = false
        activeScanFolderName.value = null
        activeScanFolderUri.value = null
        scannedDocs.value = emptyList()
    }

    fun removeAuthorizedFolder(treeUriString: String) {
        viewModelScope.launch {
            libraryRepository.removeAuthorizedFolder(treeUriString)
            if (activeScanFolderUri.value == treeUriString) {
                clearScannedFolderView()
            }
        }
    }

    fun clearStatusMessage() {
        statusMessage.value = null
    }

    private fun sortRecents(list: List<RecentDocumentItem>, order: SortOrder): List<RecentDocumentItem> {
        return when (order) {
            SortOrder.LAST_OPENED -> list.sortedByDescending { it.lastOpenedMillis }
            SortOrder.NAME_ASC -> list.sortedBy { it.displayName.lowercase() }
            SortOrder.SIZE_DESC -> list.sortedByDescending { it.sizeBytes }
            SortOrder.TYPE -> list.sortedWith(compareBy({ it.format.category.displayLabel }, { it.displayName.lowercase() }))
        }
    }

    private fun sortSamples(list: List<BundledSampleDocument>, order: SortOrder): List<BundledSampleDocument> {
        return when (order) {
            SortOrder.LAST_OPENED -> list
            SortOrder.NAME_ASC -> list.sortedBy { it.displayName.lowercase() }
            SortOrder.SIZE_DESC -> list.sortedByDescending { it.sizeBytes }
            SortOrder.TYPE -> list.sortedWith(compareBy({ it.format.category.displayLabel }, { it.displayName.lowercase() }))
        }
    }

    private data class FilterControls(
        val query: String,
        val category: HomeCategoryFilter,
        val sortOrder: SortOrder?,
        val viewMode: ViewMode?
    )

    private data class ScanControls(
        val docs: List<FolderScannedDocument>,
        val activeFolderName: String?,
        val isScanning: Boolean,
        val statusMessage: String?
    )

    private data class LibrarySnapshot(
        val recents: List<RecentDocumentItem>,
        val folders: List<AuthorizedFolderItem>,
        val samples: List<BundledSampleDocument>,
        val favoriteUris: Set<String>
    )

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(
                libraryRepository = container.libraryRepository,
                preferencesRepository = container.preferencesRepository,
                safHelper = container.safHelper,
                bundledSampleRepository = container.bundledSampleRepository
            ) as T
        }
    }
}
