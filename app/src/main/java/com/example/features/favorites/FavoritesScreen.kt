package com.example.features.favorites

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.model.FavoriteDocumentItem
import com.example.core.model.SortOrder
import com.example.core.storage.OpenDocumentWithInitialUriContract
import com.example.core.ui.DocumentItemRow
import com.example.core.ui.EmptyStatePanel
import com.example.core.ui.formatReadableFileSize
import com.example.core.ui.shareOriginalDocument
import com.example.features.home.HomeCategoryFilter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesScreen(
    viewModel: FavoritesViewModel,
    onOpenUri: (Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var infoTarget by remember { mutableStateOf<FavoriteDocumentItem?>(null) }

    val reauthorizeLauncher = rememberLauncherForActivityResult(
        contract = OpenDocumentWithInitialUriContract()
    ) { uri ->
        if (uri != null) {
            viewModel.persistReadPermission(uri)
            onOpenUri(uri)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshAccessGrants()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.nav_favorites),
                        style = MaterialTheme.typography.headlineSmall
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                actions = {
                    Box {
                        IconButton(
                            onClick = { sortMenuExpanded = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("favorites_sort_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Sort,
                                contentDescription = "Sort favorites"
                            )
                        }
                        DropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false }
                        ) {
                            SortOrder.entries.forEach { order ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = order.label,
                                            fontWeight = if (order == state.sortOrder) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        sortMenuExpanded = false
                                        viewModel.setSortOrder(order)
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::setSearchQuery,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("favorites_search_input"),
                    placeholder = { Text("Search favorites…") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.setSearchQuery("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(HomeCategoryFilter.entries) { filter ->
                        FilterChip(
                            selected = state.selectedCategory == filter,
                            onClick = { viewModel.setCategory(filter) },
                            label = { Text(filter.label) }
                        )
                    }
                }
            }

            if (state.items.isEmpty()) {
                EmptyStatePanel(
                    icon = Icons.Filled.StarOutline,
                    title = "No favorite documents",
                    message = "Star any opened document to pin its URI reference here without duplicating files."
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(state.items, key = { it.uriString }) { item ->
                        DocumentItemRow(
                            displayName = item.displayName,
                            format = item.format,
                            sizeBytes = item.sizeBytes,
                            timestampMillis = item.addedMillis,
                            isFavorite = true,
                            hasValidGrant = item.hasValidGrant,
                            onClick = {
                                if (item.hasValidGrant) {
                                    onOpenUri(Uri.parse(item.uriString))
                                } else {
                                    reauthorizeLauncher.launch(runCatching { Uri.parse(item.uriString) }.getOrNull())
                                }
                            },
                            onToggleFavorite = { viewModel.removeFavorite(item.uriString) },
                            onShowInfo = { infoTarget = item },
                            onShare = {
                                shareOriginalDocument(context, item.uriString, item.mimeType, item.displayName)
                            },
                            onReauthorize = {
                                reauthorizeLauncher.launch(runCatching { Uri.parse(item.uriString) }.getOrNull())
                            },
                            onRemove = { viewModel.removeFavorite(item.uriString) }
                        )
                    }
                }
            }
        }
    }

    infoTarget?.let { doc ->
        AlertDialog(
            onDismissRequest = { infoTarget = null },
            shape = MaterialTheme.shapes.large,
            title = { Text(doc.displayName) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Type: ${doc.format.displayName}", style = MaterialTheme.typography.bodyMedium)
                    Text("Size: ${formatReadableFileSize(context, doc.sizeBytes)}", style = MaterialTheme.typography.bodyMedium)
                    Text("Reference URI: ${doc.uriString}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = { infoTarget = null }) {
                    Text("Close")
                }
            }
        )
    }
}
