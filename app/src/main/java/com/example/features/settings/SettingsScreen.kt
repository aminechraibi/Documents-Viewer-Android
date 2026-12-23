package com.example.features.settings

import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.logging.DiagnosticLogger
import com.example.core.model.AppLanguage
import com.example.core.model.OrientationPreference
import com.example.core.model.SortOrder
import com.example.core.model.SyntaxThemePreference
import com.example.core.model.ThemeMode
import com.example.core.model.ThumbnailQuality
import com.example.core.model.ViewMode
import com.example.core.ui.formatReadableFileSize
import com.example.renderers.office.LibreOfficeKitBridge

private enum class SettingsTab(val label: String) {
    GENERAL("General"),
    VIEWER("Viewer"),
    ENGINE("Engine"),
    ABOUT("About")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onLanguageSelected: (AppLanguage) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs = state.preferences
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    var selectedTab by remember { mutableStateOf(SettingsTab.GENERAL) }
    var showFormatsDialog by remember { mutableStateOf(false) }
    var showRenderersDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackupToUri(uri)
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBackupFromUri(uri)
    }
    val exportDiagnosticsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) viewModel.exportDiagnosticsToUri(uri)
    }

    LaunchedEffect(selectedTab) {
        listState.scrollToItem(0)
        if (selectedTab == SettingsTab.ENGINE) {
            viewModel.refreshDiagnostics()
        }
    }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.nav_settings),
                            style = MaterialTheme.typography.headlineSmall
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
                PrimaryTabRow(
                    selectedTabIndex = selectedTab.ordinal,
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    SettingsTab.entries.forEach { tab ->
                        Tab(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            text = {
                                Text(
                                    text = tab.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier.testTag("settings_tab_${tab.name.lowercase()}")
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .testTag("settings_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (selectedTab == SettingsTab.GENERAL) {
                // 1. General
                item {
                SettingsSectionCard(title = "General", icon = Icons.Filled.Language) {
                    DropdownSettingRow(
                        title = "Language",
                        currentValue = prefs.language.label,
                        options = AppLanguage.entries.map { it to it.label },
                        onSelect = { lang ->
                            viewModel.setLanguage(lang)
                            onLanguageSelected(lang)
                        }
                    )
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Default sort order",
                        currentValue = prefs.defaultSortOrder.label,
                        options = SortOrder.entries.map { it to it.label },
                        onSelect = viewModel::setDefaultSort
                    )
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Default home layout",
                        currentValue = if (prefs.defaultViewMode == ViewMode.LIST) "List" else "Grid",
                        options = listOf(ViewMode.LIST to "List", ViewMode.GRID to "Grid"),
                        onSelect = viewModel::setDefaultViewMode
                    )
                    HorizontalDivider()
                    SwitchSettingRow(
                        title = "Save recent documents history",
                        subtitle = "Store references locally; copies only saved if you approve",
                        checked = prefs.historyEnabled,
                        onCheckedChange = viewModel::setHistoryEnabled
                    )
                    HorizontalDivider()
                    SwitchSettingRow(
                        title = "Ask to keep shared files locally",
                        subtitle = "Prompt when opening temporary links from apps like WhatsApp",
                        checked = prefs.askToSaveSharedCopy,
                        onCheckedChange = viewModel::setAskToSaveSharedCopy
                    )
                }
            }

            // 2. Appearance
            item {
                SettingsSectionCard(title = "Appearance", icon = Icons.Filled.Palette) {
                    DropdownSettingRow(
                        title = "Theme",
                        currentValue = prefs.themeMode.label,
                        options = ThemeMode.entries.map { it to it.label },
                        onSelect = viewModel::setThemeMode
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        HorizontalDivider()
                        SwitchSettingRow(
                            title = "Material You dynamic color",
                            subtitle = "Use wallpaper-derived accent palette on Android 12+",
                            checked = prefs.useDynamicColor,
                            onCheckedChange = viewModel::setDynamicColor
                        )
                    }
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Reader text scale",
                        currentValue = "${(prefs.fontScaleMultiplier * 100).toInt()}%",
                        options = listOf(0.85f to "85%", 1.0f to "100%", 1.15f to "115%", 1.3f to "130%"),
                        onSelect = { scale -> viewModel.updatePreferences { it.copy(fontScaleMultiplier = scale) } }
                    )
                }
            }
            }

            if (selectedTab == SettingsTab.VIEWER) {
            // 3. Reading
            item {
                SettingsSectionCard(title = "Reading", icon = Icons.Filled.Description) {
                    DropdownSettingRow(
                        title = "Default zoom",
                        currentValue = "${(prefs.defaultZoom * 100).toInt()}%",
                        options = listOf(1.0f to "100%", 1.25f to "125%", 1.5f to "150%", 2.0f to "200%"),
                        onSelect = { z -> viewModel.updatePreferences { it.copy(defaultZoom = z) } }
                    )
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Orientation",
                        currentValue = prefs.orientationPreference.label,
                        options = OrientationPreference.entries.map { it to it.label },
                        onSelect = viewModel::setOrientation
                    )
                    HorizontalDivider()
                    SwitchSettingRow(
                        title = "Keep screen awake while reading",
                        subtitle = "Applies only inside the full-screen viewer",
                        checked = prefs.keepScreenAwake,
                        onCheckedChange = { v -> viewModel.updatePreferences { it.copy(keepScreenAwake = v) } }
                    )
                    HorizontalDivider()
                    SwitchSettingRow(
                        title = "Restore last reading position",
                        subtitle = "Reopen PDF page, line number, sheet, or EPUB location",
                        checked = prefs.restoreReadingPosition,
                        onCheckedChange = { v -> viewModel.updatePreferences { it.copy(restoreReadingPosition = v) } }
                    )
                    HorizontalDivider()
                    SwitchSettingRow(
                        title = "Show speaker notes by default",
                        subtitle = "Default OFF per slide-viewer specification",
                        checked = prefs.speakerNotesDefaultOn,
                        onCheckedChange = { v -> viewModel.updatePreferences { it.copy(speakerNotesDefaultOn = v) } }
                    )
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Speaker notes text size",
                        currentValue = "${prefs.speakerNotesFontSizeSp}sp",
                        options = listOf(13, 15, 17, 20, 22).map { it to "${it}sp" },
                        onSelect = { sp -> viewModel.updatePreferences { it.copy(speakerNotesFontSizeSp = sp) } }
                    )
                }
            }

            // 4. Code & Text
            item {
                SettingsSectionCard(title = "Code & Text", icon = Icons.Filled.Code) {
                    DropdownSettingRow(
                        title = "Syntax highlight theme",
                        currentValue = prefs.syntaxTheme.label,
                        options = SyntaxThemePreference.entries.map { it to it.label },
                        onSelect = viewModel::setSyntaxTheme
                    )
                    HorizontalDivider()
                    SwitchSettingRow(
                        title = "Show line numbers",
                        checked = prefs.showLineNumbers,
                        onCheckedChange = { v -> viewModel.updatePreferences { it.copy(showLineNumbers = v) } }
                    )
                    HorizontalDivider()
                    SwitchSettingRow(
                        title = "Word wrap",
                        checked = prefs.wordWrap,
                        onCheckedChange = { v -> viewModel.updatePreferences { it.copy(wordWrap = v) } }
                    )
                    HorizontalDivider()
                    SwitchSettingRow(
                        title = "Show whitespace markers",
                        checked = prefs.showWhitespace,
                        onCheckedChange = { v -> viewModel.updatePreferences { it.copy(showWhitespace = v) } }
                    )
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Tab width",
                        currentValue = "${prefs.tabWidth} spaces",
                        options = listOf(2, 4, 8).map { it to "$it spaces" },
                        onSelect = { w -> viewModel.updatePreferences { it.copy(tabWidth = w) } }
                    )
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Code font size",
                        currentValue = "${prefs.codeFontSizeSp}sp",
                        options = listOf(12, 14, 16, 18).map { it to "${it}sp" },
                        onSelect = { sp -> viewModel.updatePreferences { it.copy(codeFontSizeSp = sp) } }
                    )
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Default encoding",
                        currentValue = if (prefs.preferredEncoding == "AUTO") "BOM / UTF-8 Auto" else prefs.preferredEncoding,
                        options = listOf("AUTO" to "BOM / UTF-8 Auto", "UTF-8" to "UTF-8", "UTF-16LE" to "UTF-16LE", "ISO-8859-1" to "ISO-8859-1"),
                        onSelect = { enc -> viewModel.updatePreferences { it.copy(preferredEncoding = enc) } }
                    )
                }
            }
            }

            if (selectedTab == SettingsTab.ENGINE) {
            // 5. Performance
            item {
                SettingsSectionCard(title = "Performance", icon = Icons.Filled.Speed) {
                    DropdownSettingRow(
                        title = "Memory bitmap cache limit",
                        currentValue = "${prefs.memoryCacheLimitMb} MiB",
                        options = listOf(16, 32, 64, 96).map { it to "$it MiB" },
                        onSelect = { mb -> viewModel.updatePreferences { it.copy(memoryCacheLimitMb = mb) } }
                    )
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Temporary disk cache quota",
                        currentValue = "${prefs.diskCacheLimitMb} MiB",
                        options = listOf(64, 128, 256).map { it to "$it MiB" },
                        onSelect = { mb -> viewModel.updatePreferences { it.copy(diskCacheLimitMb = mb) } }
                    )
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Thumbnail quality",
                        currentValue = prefs.thumbnailQuality.label,
                        options = ThumbnailQuality.entries.map { it to it.label },
                        onSelect = viewModel::setThumbnailQuality
                    )
                    HorizontalDivider()
                    SwitchSettingRow(
                        title = "Prefetch adjacent pages",
                        checked = prefs.prefetchAdjacentPages,
                        onCheckedChange = { v -> viewModel.updatePreferences { it.copy(prefetchAdjacentPages = v) } }
                    )
                    HorizontalDivider()
                    DropdownSettingRow(
                        title = "Large-file streaming threshold",
                        currentValue = "${prefs.largeFileThresholdMb} MiB",
                        options = listOf(1, 2, 4, 8).map { it to "$it MiB" },
                        onSelect = { mb -> viewModel.updatePreferences { it.copy(largeFileThresholdMb = mb) } }
                    )
                }
            }

            // 6. Storage & Renderers
            item {
                SettingsSectionCard(title = "Storage & Renderers", icon = Icons.Filled.Storage) {
                    ActionSettingRow(
                        title = "Temporary cache usage",
                        subtitle = "Disk: ${formatReadableFileSize(context, state.diskCacheBytes)} • RAM: ${formatReadableFileSize(context, state.memoryCacheBytes.toLong())}",
                        actionLabel = "Clear",
                        onClick = viewModel::clearCache
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Installed renderer modules",
                        subtitle = if (LibreOfficeKitBridge.isAvailable) "All native & offline engines active" else "All formats active offline (PDF, Office/ODF, Code, Markup, Data, EPUB)",
                        actionLabel = "Inspect",
                        onClick = { showRenderersDialog = true }
                    )
                    if (state.authorizedFolders.isNotEmpty()) {
                        HorizontalDivider()
                        state.authorizedFolders.forEach { folder ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(folder.displayName, style = MaterialTheme.typography.bodyMedium)
                                    Text("${folder.documentCount} files indexed on last scan", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(
                                    onClick = { viewModel.removeAuthorizedFolder(folder.treeUriString) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove folder")
                                }
                            }
                        }
                    }
                }
            }

            // 7. File Associations
            item {
                SettingsSectionCard(title = "File Associations", icon = Icons.Filled.Build) {
                    ActionSettingRow(
                        title = "Supported formats matrix",
                        subtitle = "View tested, partial, and blocked formats",
                        actionLabel = "View",
                        onClick = { showFormatsDialog = true }
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Android Open With / Default app",
                        subtitle = "Choose Documents Viewer from Files or tap Open by default in Android App Info",
                        actionLabel = "App Info",
                        onClick = { viewModel.openAppSettingsForDefaults(context) }
                    )
                }
            }

            // 8. Diagnostics
            item {
                val diagUsage = "${formatReadableFileSize(context, state.diagnosticsSizeBytes)} / ${formatReadableFileSize(context, DiagnosticLogger.MAX_LOG_BYTES)}"
                SettingsSectionCard(title = "Diagnostics", icon = Icons.Filled.BugReport) {
                    ActionSettingRow(
                        title = "Persistent error logs",
                        subtitle = "$diagUsage • ${state.diagnosticsEntries.size} unique entries (deduplicated)",
                        actionLabel = "View",
                        onClick = {
                            viewModel.refreshDiagnostics()
                            showDiagnosticsDialog = true
                        }
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Copy report for debugging",
                        subtitle = "Structured app, device, and error summary",
                        actionLabel = "Copy",
                        onClick = { viewModel.copyDiagnostics(context) }
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Export or save logs",
                        subtitle = "Save AI-readable diagnostics via file picker",
                        actionLabel = "Export",
                        onClick = { exportDiagnosticsLauncher.launch("documents-viewer-diagnostics.txt") }
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Share logs",
                        subtitle = "Send sanitized diagnostics via Android Share Sheet",
                        actionLabel = "Share",
                        onClick = { viewModel.shareDiagnostics(context) }
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Clear diagnostics logs",
                        subtitle = "Deletes stored warnings, errors, and crash entries",
                        actionLabel = "Clear",
                        onClick = { confirmAction = "diagnostics" }
                    )
                }
            }
            }

            if (selectedTab == SettingsTab.ABOUT) {
            // 9. Backup & Local Data
            item {
                SettingsSectionCard(title = "Backup & Restore", icon = Icons.Filled.Save) {
                    ActionSettingRow(
                        title = "Export settings & library backup",
                        subtitle = "Saves preferences, favorites, bookmarks & recents as JSON (no credentials)",
                        actionLabel = "Export",
                        onClick = { exportBackupLauncher.launch("documents-viewer-backup.json") }
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Restore from JSON backup",
                        subtitle = "Validates schema and URIs via Storage Access Framework",
                        actionLabel = "Import",
                        onClick = { importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                    )
                }
            }

            // 10. Privacy
            item {
                SettingsSectionCard(title = "Privacy", icon = Icons.Filled.Security) {
                    Text(
                        text = "100% offline processing. No analytics, no ads, no accounts, and no document uploads. All documents stay in their original location via read-only Storage Access Framework permissions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Clear recent history",
                        subtitle = "Removes saved URI history & reading positions",
                        actionLabel = "Clear",
                        onClick = { confirmAction = "history" }
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Clear all bookmarks",
                        subtitle = "Removes saved page/line/chapter bookmarks",
                        actionLabel = "Clear",
                        onClick = { confirmAction = "bookmarks" }
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Clear all local data",
                        subtitle = "Removes history, favorites, bookmarks, folders & caches",
                        actionLabel = "Clear All",
                        onClick = { confirmAction = "all_data" }
                    )
                }
            }

            // 11. About & Support
            item {
                val versionInfo = state.appVersionInfo
                SettingsSectionCard(title = "About", icon = Icons.Filled.Info) {
                    Text(
                        text = "${versionInfo.appName} v${versionInfo.versionName} (build ${versionInfo.versionCode})",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.testTag("about_version_text")
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Read-only offline document viewer built with Jetpack Compose and Material 3.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Supported formats",
                        subtitle = "Full compatibility & capability status",
                        actionLabel = "Open",
                        onClick = { showFormatsDialog = true }
                    )
                    HorizontalDivider()
                    ActionSettingRow(
                        title = "Open-source licenses",
                        subtitle = "Third-party libraries and notices",
                        actionLabel = "View",
                        onClick = { showLicensesDialog = true }
                    )
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Support",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Found this useful? A coffee goes a long way ☕",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = { viewModel.openSupportUrl(context) },
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF29ABE0),
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("support_kofi_button")
                            .semantics {
                                contentDescription = "Buy Me a Coffee"
                            }
                    ) {
                        Icon(Icons.Filled.Coffee, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Buy Me a Coffee")
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
            }
        }
    }

    if (showFormatsDialog) {
        SupportedFormatsDialog(
            officeEngineAvailable = LibreOfficeKitBridge.isAvailable,
            onDismiss = { showFormatsDialog = false }
        )
    }
    if (showRenderersDialog) {
        RendererStatusDialog(
            statuses = state.rendererStatuses,
            onDismiss = { showRenderersDialog = false }
        )
    }
    if (showLicensesDialog) {
        OpenSourceNoticesDialog(onDismiss = { showLicensesDialog = false })
    }
    if (showDiagnosticsDialog) {
        val diagUsage = "${formatReadableFileSize(context, state.diagnosticsSizeBytes)} / ${formatReadableFileSize(context, DiagnosticLogger.MAX_LOG_BYTES)}"
        DiagnosticsDialog(
            entries = state.diagnosticsEntries,
            usageLabel = diagUsage,
            onCopy = { viewModel.copyDiagnostics(context) },
            onExport = { exportDiagnosticsLauncher.launch("documents-viewer-diagnostics.txt") },
            onShare = { viewModel.shareDiagnostics(context) },
            onClear = {
                showDiagnosticsDialog = false
                confirmAction = "diagnostics"
            },
            onDismiss = { showDiagnosticsDialog = false }
        )
    }
    when (confirmAction) {
        "history" -> ConfirmationDialog(
            title = "Clear recent history?",
            message = "This removes recent file references and saved reading positions. Your original files will never be touched.",
            confirmLabel = "Clear",
            onConfirm = viewModel::clearHistory,
            onDismiss = { confirmAction = null }
        )
        "bookmarks" -> ConfirmationDialog(
            title = "Clear all bookmarks?",
            message = "This removes all saved bookmarks across documents.",
            confirmLabel = "Clear",
            onConfirm = viewModel::clearBookmarks,
            onDismiss = { confirmAction = null }
        )
        "diagnostics" -> ConfirmationDialog(
            title = "Clear diagnostics logs?",
            message = "This deletes all locally saved warnings, errors, and crash entries.",
            confirmLabel = "Clear",
            onConfirm = viewModel::clearDiagnostics,
            onDismiss = { confirmAction = null }
        )
        "all_data" -> ConfirmationDialog(
            title = "Clear all local data?",
            message = "This removes recent history, favorites, bookmarks, authorized folder links, and temporary caches. Your original documents stay untouched.",
            confirmLabel = "Clear All",
            onConfirm = viewModel::clearAllLocalData,
            onDismiss = { confirmAction = null }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(text = title, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SwitchSettingRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun <T> DropdownSettingRow(
    title: String,
    currentValue: String,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(
                text = currentValue,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    }
                )
            }
        }
    }
}

@Composable
private fun ActionSettingRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        androidx.compose.material3.OutlinedButton(
            onClick = onClick,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.minimumInteractiveComponentSize()
        ) {
            Text(actionLabel)
        }
    }
}
