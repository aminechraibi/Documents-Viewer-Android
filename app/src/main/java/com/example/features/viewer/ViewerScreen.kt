package com.example.features.viewer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.SpeakerNotes
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import com.example.core.model.OrientationPreference
import com.example.core.rendering.CsvDocumentSession
import com.example.core.rendering.EpubDocumentSession
import com.example.core.rendering.MarkupDocumentSession
import com.example.core.rendering.OfficeDocumentSession
import com.example.core.rendering.PagedDocumentSession
import com.example.core.rendering.StructuredDataDocumentSession
import com.example.core.rendering.TextCodeDocumentSession
import com.example.core.ui.EmptyStatePanel
import com.example.core.ui.LoadingStatePanel
import com.example.core.ui.formatReadableFileSize
import com.example.core.ui.shareOriginalDocument
import com.example.ui.theme.BadgeDataAmber
import java.io.FileOutputStream

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    viewModel: ViewerViewModel,
    onBack: () -> Unit,
    onReopenUri: (Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val localView = LocalView.current
    val snackbarHostState = remember { SnackbarHostState() }

    var overflowExpanded by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showInfoDialog by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showAddBookmarkDialog by remember { mutableStateOf(false) }
    var fullscreenControlsExpanded by remember { mutableStateOf(true) }
    var showFullscreenHint by remember { mutableStateOf(false) }
    var fullscreenInteractionSeq by remember { mutableIntStateOf(0) }

    val reauthorizeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onReopenUri(uri)
        }
    }

    // System Back exits fullscreen before navigating back out of the document
    BackHandler(enabled = state.isFullscreen) {
        viewModel.setFullscreen(false)
    }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    // Close inline search automatically when entering fullscreen and show transient exit hint
    LaunchedEffect(state.isFullscreen) {
        if (state.isFullscreen) {
            showSearchBar = false
            fullscreenControlsExpanded = true
            showFullscreenHint = true
            fullscreenInteractionSeq++
            delay(2800L)
            showFullscreenHint = false
        } else {
            showFullscreenHint = false
            fullscreenControlsExpanded = true
        }
    }

    // Auto-compact and dim floating fullscreen controls after brief inactivity
    LaunchedEffect(state.isFullscreen, fullscreenInteractionSeq) {
        if (state.isFullscreen) {
            fullscreenControlsExpanded = true
            delay(3200L)
            fullscreenControlsExpanded = false
        }
    }

    // True Android sticky immersive mode synced with fullscreen state; always restore on dispose
    DisposableEffect(state.isFullscreen, activity, localView) {
        val window = activity?.window
        val controller = if (window != null) WindowCompat.getInsetsController(window, localView) else null
        if (controller != null) {
            if (state.isFullscreen) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (controller != null && state.isFullscreen) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Keep screen awake inside viewer only
    DisposableEffect(state.keepScreenAwake) {
        localView.keepScreenOn = state.keepScreenAwake
        onDispose { localView.keepScreenOn = false }
    }

    // Respect viewer orientation preference
    DisposableEffect(state.preferences.orientationPreference, activity) {
        val prev = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (activity != null) {
            activity.requestedOrientation = when (state.preferences.orientationPreference) {
                OrientationPreference.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                OrientationPreference.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                OrientationPreference.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
        onDispose {
            activity?.requestedOrientation = prev
        }
    }

    val readySession = (state.contentState as? ViewerContentState.Ready)?.session

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isWideScreen = maxWidth >= 520.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = if (state.isFullscreen) {
                WindowInsets(0, 0, 0, 0)
            } else {
                ScaffoldDefaults.contentWindowInsets
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                AnimatedVisibility(
                    visible = !state.isFullscreen,
                    enter = expandVertically(
                        expandFrom = Alignment.Top,
                        animationSpec = tween(durationMillis = 220)
                    ) + fadeIn(animationSpec = tween(durationMillis = 200)),
                    exit = shrinkVertically(
                        shrinkTowards = Alignment.Top,
                        animationSpec = tween(durationMillis = 180)
                    ) + fadeOut(animationSpec = tween(durationMillis = 150))
                ) {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("viewer_back_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        },
                        title = {
                            val title = when (val c = state.contentState) {
                                is ViewerContentState.Loading -> c.fileNameHint
                                is ViewerContentState.Ready -> c.session.metadata.displayName
                                is ViewerContentState.Error -> c.title
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        actions = {
                            if (readySession != null) {
                                if (readySession.capabilities.supportsSearch) {
                                    IconButton(
                                        onClick = { showSearchBar = !showSearchBar },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Filled.Search, contentDescription = "Search in document")
                                    }
                                }
                                if (readySession.capabilities.supportsSpeakerNotes) {
                                    IconButton(
                                        onClick = viewModel::toggleSpeakerNotes,
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("speaker_notes_action_icon")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.SpeakerNotes,
                                            contentDescription = if (state.speakerNotesEnabled) "Hide speaker notes" else "Show speaker notes",
                                            tint = if (state.speakerNotesEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (!readySession.capabilities.supportsSpeakerNotes || isWideScreen) {
                                    IconButton(
                                        onClick = { viewModel.setFullscreen(true) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("viewer_fullscreen_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Fullscreen,
                                            contentDescription = "Enter fullscreen"
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = viewModel::toggleFavorite,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = if (state.isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                        contentDescription = if (state.isFavorite) "Remove favorite" else "Favorite document",
                                        tint = if (state.isFavorite) BadgeDataAmber else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Box {
                                IconButton(
                                    onClick = { overflowExpanded = true },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("viewer_overflow_button")
                                ) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = "More viewer options")
                                }
                                DropdownMenu(
                                    expanded = overflowExpanded,
                                    onDismissRequest = { overflowExpanded = false }
                                ) {
                                    if (readySession.capabilities.supportsSpeakerNotes) {
                                        DropdownMenuItem(
                                            text = {
                                                Text(if (state.speakerNotesEnabled) "Hide speaker notes" else "Show speaker notes")
                                            },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.SpeakerNotes, contentDescription = null) },
                                            onClick = {
                                                overflowExpanded = false
                                                viewModel.toggleSpeakerNotes()
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Add bookmark") },
                                        leadingIcon = { Icon(Icons.Filled.BookmarkAdd, contentDescription = null) },
                                        onClick = {
                                            overflowExpanded = false
                                            showAddBookmarkDialog = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Bookmarks (${state.bookmarks.size})") },
                                        leadingIcon = { Icon(Icons.Filled.Bookmarks, contentDescription = null) },
                                        onClick = {
                                            overflowExpanded = false
                                            showBookmarksSheet = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Document information") },
                                        leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null) },
                                        onClick = {
                                            overflowExpanded = false
                                            showInfoDialog = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Fullscreen") },
                                        leadingIcon = { Icon(Icons.Filled.Fullscreen, contentDescription = null) },
                                        onClick = {
                                            overflowExpanded = false
                                            viewModel.toggleFullscreen()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(if (state.keepScreenAwake) "Allow screen sleep" else "Keep screen awake")
                                        },
                                        leadingIcon = { Icon(Icons.Filled.BrightnessHigh, contentDescription = null) },
                                        onClick = {
                                            overflowExpanded = false
                                            viewModel.toggleKeepAwake()
                                        }
                                    )
                                    if (activity != null) {
                                        DropdownMenuItem(
                                            text = { Text("Rotate orientation") },
                                            leadingIcon = { Icon(Icons.Filled.ScreenRotation, contentDescription = null) },
                                            onClick = {
                                                overflowExpanded = false
                                                val next = if (activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                                                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                                } else {
                                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                                }
                                                activity.requestedOrientation = next
                                            }
                                        )
                                    }
                                    if (readySession.capabilities.supportsPrint && readySession is PagedDocumentSession) {
                                        DropdownMenuItem(
                                            text = { Text("Print PDF") },
                                            leadingIcon = { Icon(Icons.Filled.Print, contentDescription = null) },
                                            onClick = {
                                                overflowExpanded = false
                                                printPdfDocument(context, readySession.source.uriString, readySession.source.displayName)
                                            }
                                        )
                                    }
                                    if (state.canSaveLocalCopy) {
                                        DropdownMenuItem(
                                            text = { Text(if (state.isSavingLocalCopy) "Saving local copy…" else "Save local copy") },
                                            leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                            enabled = !state.isSavingLocalCopy,
                                            onClick = {
                                                overflowExpanded = false
                                                viewModel.confirmSaveLocalCopy()
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Share original file") },
                                        leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                        onClick = {
                                            overflowExpanded = false
                                            shareOriginalDocument(
                                                context,
                                                readySession.source.uriString,
                                                readySession.source.mimeType,
                                                readySession.source.displayName
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                )
            }
        }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .then(
                        if (state.isFullscreen) {
                            Modifier.windowInsetsPadding(WindowInsets.displayCutout)
                        } else {
                            Modifier
                        }
                    )
            ) {
                AnimatedVisibility(
                    visible = showSearchBar && !state.isFullscreen && readySession?.capabilities?.supportsSearch == true,
                    enter = expandVertically(animationSpec = tween(180)) + fadeIn(tween(160)),
                    exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(tween(120))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search inside document…") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            trailingIcon = {
                                IconButton(onClick = {
                                    searchQuery = ""
                                    showSearchBar = false
                                }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Close search")
                                }
                            }
                        )
                    }
                }

            when (val content = state.contentState) {
                is ViewerContentState.Loading -> {
                    LoadingStatePanel(
                        message = "Opening ${content.fileNameHint}…",
                        onCancel = {
                            viewModel.cancelOpening()
                            onBack()
                        }
                    )
                }

                is ViewerContentState.Error -> {
                    EmptyStatePanel(
                        icon = Icons.Filled.WarningAmber,
                        title = content.title,
                        message = content.message,
                        actionLabel = if (content.isPermissionError) "Reauthorize File" else "Back",
                        onAction = {
                            if (content.isPermissionError) {
                                reauthorizeLauncher.launch(arrayOf("*/*"))
                            } else {
                                onBack()
                            }
                        }
                    )
                }

                is ViewerContentState.Ready -> {
                    when (val session = content.session) {
                        is PagedDocumentSession -> PdfViewerContent(
                            session = session,
                            currentPage = state.readingPosition.pageIndex,
                            zoomFactor = state.readingPosition.zoomFactor,
                            searchQuery = searchQuery,
                            prefetchAdjacent = state.preferences.prefetchAdjacentPages,
                            onPageChanged = { page -> viewModel.updatePosition { it.copy(pageIndex = page) } },
                            onZoomChanged = { zoom -> viewModel.updatePosition { it.copy(zoomFactor = zoom) } },
                            onMessage = viewModel::showMessage
                        )

                        is TextCodeDocumentSession -> TextCodeViewerContent(
                            session = session,
                            currentLine = state.readingPosition.lineNumber,
                            searchQuery = searchQuery,
                            preferences = state.preferences,
                            onLineChanged = { ln -> viewModel.updatePosition { it.copy(lineNumber = ln) } },
                            onSessionReplaced = viewModel::replaceSession,
                            onMessage = viewModel::showMessage
                        )

                        is MarkupDocumentSession -> MarkupViewerContent(
                            session = session,
                            fontScaleMultiplier = state.preferences.fontScaleMultiplier,
                            searchQuery = searchQuery,
                            zoomFactor = state.readingPosition.zoomFactor,
                            onZoomChanged = { zoom -> viewModel.updatePosition { it.copy(zoomFactor = zoom) } },
                            onMessage = viewModel::showMessage
                        )

                        is StructuredDataDocumentSession -> StructuredDataViewerContent(
                            session = session,
                            searchQuery = searchQuery,
                            fontScaleMultiplier = state.preferences.fontScaleMultiplier,
                            zoomFactor = state.readingPosition.zoomFactor,
                            onZoomChanged = { zoom -> viewModel.updatePosition { it.copy(zoomFactor = zoom) } },
                            onMessage = viewModel::showMessage
                        )

                        is CsvDocumentSession -> CsvViewerContent(
                            session = session,
                            currentRow = state.readingPosition.lineNumber,
                            searchQuery = searchQuery,
                            zoomFactor = state.readingPosition.zoomFactor,
                            onZoomChanged = { zoom -> viewModel.updatePosition { it.copy(zoomFactor = zoom) } },
                            onRowChanged = { row -> viewModel.updatePosition { it.copy(lineNumber = row) } },
                            onSessionReplaced = viewModel::replaceSession,
                            onMessage = viewModel::showMessage
                        )

                        is OfficeDocumentSession -> OfficeViewerContent(
                            session = session,
                            currentSlideIndex = state.readingPosition.pageIndex,
                            speakerNotesEnabled = state.speakerNotesEnabled,
                            speakerNotesFontSizeSp = state.speakerNotesFontSizeSp,
                            speakerNotesResult = state.speakerNotesResult,
                            isLoadingNotes = state.isLoadingNotes,
                            onSlideChanged = { idx -> viewModel.updatePosition { it.copy(pageIndex = idx) } },
                            onToggleSpeakerNotes = viewModel::toggleSpeakerNotes,
                            onAdjustNotesFontSize = viewModel::adjustSpeakerNotesFontSize,
                            onMessage = viewModel::showMessage,
                            fontScaleMultiplier = state.preferences.fontScaleMultiplier,
                            zoomFactor = state.readingPosition.zoomFactor,
                            onZoomChanged = { zoom -> viewModel.updatePosition { it.copy(zoomFactor = zoom) } },
                            searchQuery = searchQuery,
                            themeMode = state.preferences.themeMode
                        )

                        is EpubDocumentSession -> EpubViewerContent(
                            session = session,
                            themeMode = state.preferences.themeMode,
                            fontScaleMultiplier = state.preferences.fontScaleMultiplier,
                            zoomFactor = state.readingPosition.zoomFactor,
                            onZoomChanged = { zoom -> viewModel.updatePosition { it.copy(zoomFactor = zoom) } },
                            onLocatorChanged = { json -> viewModel.updatePosition { it.copy(locatorJson = json) } },
                            onMessage = viewModel::showMessage
                        )

                        else -> {
                            EmptyStatePanel(
                                icon = Icons.Filled.WarningAmber,
                                title = "Unsupported format",
                                message = "No viewer available for ${session.format.displayName}."
                            )
                        }
                    }
                }
            }
        }
        }

        // Sleek auto-dimming immersive fullscreen control pill respecting display cutouts and nav bars
        AnimatedVisibility(
            visible = state.isFullscreen,
            enter = fadeIn(animationSpec = tween(200)),
            exit = fadeOut(animationSpec = tween(160)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.navigationBars))
                .padding(horizontal = 16.dp, vertical = 16.dp)
        ) {
            val pillAlpha by animateFloatAsState(
                targetValue = if (fullscreenControlsExpanded) 0.92f else 0.54f,
                animationSpec = tween(durationMillis = 280),
                label = "fullscreenPillAlpha"
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimatedVisibility(
                    visible = showFullscreenHint,
                    enter = fadeIn(tween(220)) + expandVertically(tween(220)),
                    exit = fadeOut(tween(260)) + shrinkVertically(tween(220))
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.86f),
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        shadowElevation = 4.dp
                    ) {
                        Text(
                            text = "Swipe from edge or press Back to exit",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = pillAlpha),
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shadowElevation = if (fullscreenControlsExpanded) 6.dp else 2.dp
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable {
                                    viewModel.setFullscreen(false)
                                }
                                .padding(
                                    start = 12.dp,
                                    end = if (fullscreenControlsExpanded) 14.dp else 12.dp,
                                    top = 12.dp,
                                    bottom = 12.dp
                                )
                                .testTag("viewer_exit_fullscreen_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FullscreenExit,
                                contentDescription = "Exit fullscreen",
                                modifier = Modifier.size(20.dp)
                            )
                            AnimatedVisibility(
                                visible = fullscreenControlsExpanded,
                                enter = expandHorizontally(tween(200)) + fadeIn(tween(180)),
                                exit = shrinkHorizontally(tween(200)) + fadeOut(tween(150))
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Exit fullscreen",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        if (activity != null) {
                            AnimatedVisibility(
                                visible = fullscreenControlsExpanded,
                                enter = expandHorizontally(tween(200)) + fadeIn(tween(180)),
                                exit = shrinkHorizontally(tween(200)) + fadeOut(tween(150))
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    VerticalDivider(
                                        modifier = Modifier.height(20.dp),
                                        color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.25f)
                                    )
                                    IconButton(
                                        onClick = {
                                            fullscreenInteractionSeq++
                                            val next = if (activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                                                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                            } else {
                                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                            }
                                            activity.requestedOrientation = next
                                        },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("viewer_fullscreen_rotate_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ScreenRotation,
                                            contentDescription = "Rotate orientation",
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showInfoDialog && readySession != null) {
        val info = readySession.metadata
        AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            shape = MaterialTheme.shapes.large,
            title = { Text("Document Information") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Name: ${info.displayName}", style = MaterialTheme.typography.bodyMedium)
                    Text("Format: ${info.format.displayName}", style = MaterialTheme.typography.bodyMedium)
                    Text("Size: ${formatReadableFileSize(context, info.sizeBytes)}", style = MaterialTheme.typography.bodyMedium)
                    Text("Detection: ${info.detectionReason}", style = MaterialTheme.typography.bodySmall)
                    info.extraDetails.forEach { (k, v) ->
                        Text("$k: $v", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showInfoDialog = false }) { Text("Close") }
            }
        )
    }

    if (showAddBookmarkDialog) {
        val defaultLabel = remember(state.readingPosition, readySession) {
            when (readySession) {
                is PagedDocumentSession -> "Page ${state.readingPosition.pageIndex + 1}"
                is OfficeDocumentSession -> "Slide ${state.readingPosition.pageIndex + 1}"
                is TextCodeDocumentSession -> "Line ${state.readingPosition.lineNumber}"
                is CsvDocumentSession -> "Row ${state.readingPosition.lineNumber + 1}"
                else -> "Bookmark"
            }
        }
        var label by remember { mutableStateOf(defaultLabel) }
        AlertDialog(
            onDismissRequest = { showAddBookmarkDialog = false },
            shape = MaterialTheme.shapes.large,
            title = { Text("Add Bookmark") },
            text = {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Label") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.addBookmark(label.ifBlank { defaultLabel })
                    showAddBookmarkDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddBookmarkDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showBookmarksSheet) {
        ModalBottomSheet(onDismissRequest = { showBookmarksSheet = false }) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Bookmarks", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                if (state.bookmarks.isEmpty()) {
                    Text(
                        text = "No bookmarks saved for this document.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(state.bookmarks, key = { it.id }) { bm ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                TextButton(
                                    onClick = {
                                        viewModel.updatePosition { bm.position }
                                        showBookmarksSheet = false
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(bm.label, modifier = Modifier.fillMaxWidth())
                                }
                                IconButton(
                                    onClick = { viewModel.removeBookmark(bm.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove bookmark")
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }

    if (state.showSaveLocalCopyPrompt && readySession != null) {
        var dontAskAgain by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { viewModel.dismissSaveLocalCopyPrompt(dontAskAgain) },
            shape = MaterialTheme.shapes.large,
            icon = { Icon(Icons.Filled.Download, contentDescription = null) },
            title = { Text("Keep a local copy?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "\"${readySession.source.displayName}\" was opened from a temporary link (such as WhatsApp or another app) that Android may expire. Save a private copy inside this app so you can reopen it later?",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Checkbox(
                            checked = dontAskAgain,
                            onCheckedChange = { dontAskAgain = it },
                            modifier = Modifier.testTag("save_local_copy_dont_ask")
                        )
                        Text(
                            text = "Don't ask again",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.confirmSaveLocalCopy() },
                    modifier = Modifier.testTag("save_local_copy_confirm")
                ) {
                    Text("Keep copy")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.dismissSaveLocalCopyPrompt(dontAskAgain) },
                    modifier = Modifier.testTag("save_local_copy_dismiss")
                ) {
                    Text("Not now")
                }
            }
        )
    }
}

private fun printPdfDocument(context: Context, uriString: String, displayName: String) {
    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
    val uri = Uri.parse(uriString)
    val adapter = object : PrintDocumentAdapter() {
        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes?,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback?,
            extras: Bundle?
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback?.onLayoutCancelled()
                return
            }
            val info = PrintDocumentInfo.Builder(displayName)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .build()
            callback?.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor?,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback?
        ) {
            if (destination == null) {
                callback?.onWriteFailed("Invalid print destination")
                return
            }
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destination.fileDescriptor).use { output ->
                        input.copyTo(output)
                    }
                }
                callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback?.onWriteFailed(e.message)
            }
        }
    }
    printManager.print(displayName, adapter, null)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
