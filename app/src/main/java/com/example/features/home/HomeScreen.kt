package com.example.features.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.model.DocumentFormat
import com.example.core.model.SortOrder
import com.example.core.model.ViewMode
import com.example.core.ui.DocumentGridCard
import com.example.core.ui.DocumentItemRow
import com.example.core.ui.EmptyStatePanel
import com.example.core.ui.formatReadableFileSize
import com.example.core.ui.shareOriginalDocument

private data class HomeDocInfoPreview(
    val displayName: String,
    val format: DocumentFormat,
    val sizeBytes: Long,
    val mimeType: String?,
    val accessLabel: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenUri: (Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var sortMenuExpanded by remember { mutableStateOf(false) }
    var infoTarget by remember { mutableStateOf<HomeDocInfoPreview?>(null) }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onOpenUri(uri)
        }
    }

    val openTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.addAuthorizedFolder(treeUri)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                actions = {
                    IconButton(
                        onClick = { openTreeLauncher.launch(null) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("add_folder_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CreateNewFolder,
                            contentDescription = "Authorize folder"
                        )
                    }
                    IconButton(
                        onClick = { viewModel.toggleViewMode() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("toggle_view_mode_button")
                    ) {
                        Icon(
                            imageVector = if (state.viewMode == ViewMode.LIST) Icons.Filled.GridView else Icons.AutoMirrored.Filled.ViewList,
                            contentDescription = "Toggle list or grid"
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { sortMenuExpanded = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("home_sort_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Sort,
                                contentDescription = "Sort documents"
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
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { openDocumentLauncher.launch(arrayOf("*/*")) },
                shape = MaterialTheme.shapes.medium,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("open_document_fab")
            ) {
                Icon(
                    imageVector = Icons.Filled.UploadFile,
                    contentDescription = "Open document"
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Search & Quick Open Header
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
                        .testTag("home_search_input"),
                    placeholder = { Text("Search filename or type…") },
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

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(HomeCategoryFilter.entries) { filter ->
                        FilterChip(
                            selected = state.selectedCategory == filter,
                            onClick = { viewModel.setCategoryFilter(filter) },
                            label = { Text(filter.label) },
                            modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                        )
                    }
                }
            }

            // Authorized folders strip (on-demand scan only)
            if (state.folders.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    items(state.folders, key = { it.treeUriString }) { folder ->
                        OutlinedButton(
                            onClick = {
                                viewModel.scanFolder(Uri.parse(folder.treeUriString), folder.displayName)
                            },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = folder.displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Active folder scan view
            if (state.activeScanFolderName != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Folder: ${state.activeScanFolderName} (${state.scannedFolderDocs.size})",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Row {
                                if (state.isScanningFolder) {
                                    TextButton(onClick = viewModel::cancelFolderScan) {
                                        Text("Cancel")
                                    }
                                }
                                TextButton(onClick = viewModel::clearScannedFolderView) {
                                    Text("Close")
                                }
                            }
                        }
                        if (state.isScanningFolder) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(state.scannedFolderDocs, key = { it.uriString }) { doc ->
                        DocumentItemRow(
                            displayName = doc.displayName,
                            format = doc.format,
                            sizeBytes = doc.sizeBytes,
                            timestampMillis = doc.lastModifiedMillis,
                            isFavorite = doc.isFavorite,
                            hasValidGrant = true,
                            onClick = { onOpenUri(Uri.parse(doc.uriString)) },
                            onToggleFavorite = { viewModel.toggleScannedFavorite(doc) },
                            onShowInfo = {
                                infoTarget = HomeDocInfoPreview(
                                    displayName = doc.displayName,
                                    format = doc.format,
                                    sizeBytes = doc.sizeBytes,
                                    mimeType = doc.mimeType,
                                    accessLabel = "Authorized folder document"
                                )
                            },
                            onShare = {
                                shareOriginalDocument(context, doc.uriString, doc.mimeType, doc.displayName)
                            }
                        )
                    }
                }
            } else if (state.recents.isEmpty() && state.samples.isEmpty()) {
                EmptyStatePanel(
                    icon = Icons.Filled.Description,
                    title = if (state.searchQuery.isNotBlank() || state.selectedCategory != HomeCategoryFilter.ALL) {
                        "No matching documents"
                    } else {
                        "No documents available"
                    },
                    message = "Open a PDF, source code, Markdown, CSV, EPUB, or Office file from your device offline.",
                    actionLabel = "Open Document",
                    onAction = { openDocumentLauncher.launch(arrayOf("*/*")) },
                    actionTestTag = "empty_open_document_button"
                )
            } else if (state.viewMode == ViewMode.LIST) {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("home_documents_list")
                ) {
                    if (state.recents.isNotEmpty()) {
                        item(key = "header_recents") {
                            HomeSectionHeader(
                                title = "Recent Documents (${state.recents.size})",
                                subtitle = "Files opened from your device or sample library"
                            )
                        }
                        items(state.recents, key = { "recent_${it.uriString}" }) { item ->
                            DocumentItemRow(
                                displayName = item.displayName,
                                format = item.format,
                                sizeBytes = item.sizeBytes,
                                timestampMillis = item.lastOpenedMillis,
                                isFavorite = item.isFavorite,
                                hasValidGrant = item.hasValidGrant,
                                onClick = {
                                    if (item.hasValidGrant) {
                                        onOpenUri(Uri.parse(item.uriString))
                                    } else {
                                        openDocumentLauncher.launch(arrayOf("*/*"))
                                    }
                                },
                                onToggleFavorite = { viewModel.toggleFavorite(item) },
                                onShowInfo = {
                                    infoTarget = HomeDocInfoPreview(
                                        displayName = item.displayName,
                                        format = item.format,
                                        sizeBytes = item.sizeBytes,
                                        mimeType = item.mimeType,
                                        accessLabel = if (item.hasValidGrant) "Active read permission" else "Permission revoked"
                                    )
                                },
                                onShare = {
                                    shareOriginalDocument(context, item.uriString, item.mimeType, item.displayName)
                                },
                                onReauthorize = { openDocumentLauncher.launch(arrayOf("*/*")) },
                                onRemove = { viewModel.removeRecent(item.uriString) }
                            )
                        }
                    }

                    if (state.samples.isNotEmpty()) {
                        item(key = "header_samples") {
                            HomeSectionHeader(
                                title = "Built-in Samples (${state.samples.size})",
                                subtitle = "Tap any document to visualize and inspect offline",
                                modifier = Modifier.padding(top = if (state.recents.isNotEmpty()) 8.dp else 0.dp)
                            )
                        }
                        items(state.samples, key = { "sample_${it.uriString}" }) { sample ->
                            DocumentItemRow(
                                displayName = sample.displayName,
                                format = sample.format,
                                sizeBytes = sample.sizeBytes,
                                timestampMillis = 0L,
                                isFavorite = sample.isFavorite,
                                hasValidGrant = true,
                                onClick = { onOpenUri(Uri.parse(sample.uriString)) },
                                onToggleFavorite = { viewModel.toggleSampleFavorite(sample) },
                                onShowInfo = {
                                    infoTarget = HomeDocInfoPreview(
                                        displayName = sample.displayName,
                                        format = sample.format,
                                        sizeBytes = sample.sizeBytes,
                                        mimeType = sample.mimeType,
                                        accessLabel = "Bundled offline sample (app-private read-only)"
                                    )
                                },
                                onShare = {
                                    shareOriginalDocument(context, sample.uriString, sample.mimeType, sample.displayName)
                                },
                                subtitleNote = sample.description,
                                modifier = Modifier.testTag("sample_item_${sample.displayName}")
                            )
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 160.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("home_documents_grid")
                ) {
                    if (state.recents.isNotEmpty()) {
                        item(key = "grid_header_recents", span = { GridItemSpan(maxLineSpan) }) {
                            HomeSectionHeader(
                                title = "Recent Documents (${state.recents.size})",
                                subtitle = "Files opened from your device or sample library"
                            )
                        }
                        items(state.recents, key = { "grid_recent_${it.uriString}" }) { item ->
                            DocumentGridCard(
                                displayName = item.displayName,
                                format = item.format,
                                sizeBytes = item.sizeBytes,
                                isFavorite = item.isFavorite,
                                hasValidGrant = item.hasValidGrant,
                                onClick = {
                                    if (item.hasValidGrant) {
                                        onOpenUri(Uri.parse(item.uriString))
                                    } else {
                                        openDocumentLauncher.launch(arrayOf("*/*"))
                                    }
                                },
                                onToggleFavorite = { viewModel.toggleFavorite(item) }
                            )
                        }
                    }

                    if (state.samples.isNotEmpty()) {
                        item(key = "grid_header_samples", span = { GridItemSpan(maxLineSpan) }) {
                            HomeSectionHeader(
                                title = "Built-in Samples (${state.samples.size})",
                                subtitle = "Tap any document to visualize and inspect offline",
                                modifier = Modifier.padding(top = if (state.recents.isNotEmpty()) 6.dp else 0.dp)
                            )
                        }
                        items(state.samples, key = { "grid_sample_${it.uriString}" }) { sample ->
                            DocumentGridCard(
                                displayName = sample.displayName,
                                format = sample.format,
                                sizeBytes = sample.sizeBytes,
                                isFavorite = sample.isFavorite,
                                hasValidGrant = true,
                                onClick = { onOpenUri(Uri.parse(sample.uriString)) },
                                onToggleFavorite = { viewModel.toggleSampleFavorite(sample) },
                                modifier = Modifier.testTag("sample_grid_item_${sample.displayName}")
                            )
                        }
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
                    Text("MIME: ${doc.mimeType ?: "Not declared"}", style = MaterialTheme.typography.bodyMedium)
                    Text("Access: ${doc.accessLabel}", style = MaterialTheme.typography.bodyMedium)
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

@Composable
private fun HomeSectionHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
