package com.example.features.favorites

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.core.database.DocumentLibraryRepository
import com.example.core.model.FavoriteDocumentItem
import com.example.core.model.SortOrder
import com.example.core.storage.SafDocumentHelper
import com.example.features.home.HomeCategoryFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class FavoritesUiState(
    val items: List<FavoriteDocumentItem> = emptyList(),
    val searchQuery: String = "",
    val selectedCategory: HomeCategoryFilter = HomeCategoryFilter.ALL,
    val sortOrder: SortOrder = SortOrder.LAST_OPENED
)

class FavoritesViewModel(
    private val libraryRepository: DocumentLibraryRepository,
    private val safHelper: SafDocumentHelper
) : ViewModel() {
    private val searchQuery = MutableStateFlow("")
    private val selectedCategory = MutableStateFlow(HomeCategoryFilter.ALL)
    private val sortOrder = MutableStateFlow(SortOrder.LAST_OPENED)

    val uiState: StateFlow<FavoritesUiState> = combine(
        libraryRepository.favoriteDocumentsFlow,
        searchQuery,
        selectedCategory,
        sortOrder
    ) { favorites, query, category, sort ->
        val filtered = favorites.filter { item ->
            val matchesQuery = query.isBlank() ||
                item.displayName.contains(query, ignoreCase = true) ||
                item.format.displayName.contains(query, ignoreCase = true)
            val matchesCat = category == HomeCategoryFilter.ALL ||
                item.format.category in category.categories
            matchesQuery && matchesCat
        }
        val sorted = when (sort) {
            SortOrder.LAST_OPENED -> filtered.sortedByDescending { it.addedMillis }
            SortOrder.NAME_ASC -> filtered.sortedBy { it.displayName.lowercase() }
            SortOrder.SIZE_DESC -> filtered.sortedByDescending { it.sizeBytes }
            SortOrder.TYPE -> filtered.sortedWith(compareBy({ it.format.category.displayLabel }, { it.displayName.lowercase() }))
        }
        FavoritesUiState(
            items = sorted,
            searchQuery = query,
            selectedCategory = category,
            sortOrder = sort
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = FavoritesUiState()
    )

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun setCategory(filter: HomeCategoryFilter) {
        selectedCategory.value = filter
    }

    fun setSortOrder(order: SortOrder) {
        sortOrder.value = order
    }

    fun removeFavorite(uriString: String) {
        viewModelScope.launch {
            libraryRepository.removeFavorite(uriString)
        }
    }

    fun persistReadPermission(uri: Uri) {
        safHelper.tryTakePersistableReadPermission(uri, 0)
        libraryRepository.refreshAccessGrants()
    }

    fun refreshAccessGrants() {
        libraryRepository.refreshAccessGrants()
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return FavoritesViewModel(container.libraryRepository, container.safHelper) as T
        }
    }
}
