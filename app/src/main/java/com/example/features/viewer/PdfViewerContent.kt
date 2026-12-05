package com.example.features.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.rendering.PageSearchMatch
import com.example.core.rendering.PagedDocumentSession
import kotlinx.coroutines.launch

@Composable
fun PdfViewerContent(
    session: PagedDocumentSession,
    currentPage: Int,
    zoomFactor: Float,
    searchQuery: String,
    prefetchAdjacent: Boolean,
    onPageChanged: (Int) -> Unit,
    onZoomChanged: (Float) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var continuousMode by remember { mutableStateOf(true) }
    var showThumbnails by remember { mutableStateOf(false) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var pinchScale by remember(zoomFactor) { mutableFloatStateOf(zoomFactor.coerceIn(1f, 3f)) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    val searchMatches by produceState(initialValue = emptyList<PageSearchMatch>(), searchQuery, session) {
        value = if (searchQuery.isNotBlank() && session.supportsNativeSearch) {
            session.searchText(searchQuery)
        } else {
            emptyList()
        }
    }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentPage.coerceIn(0, (session.pageCount - 1).coerceAtLeast(0)))

    LaunchedEffect(listState.firstVisibleItemIndex) {
        if (continuousMode && session.pageCount > 0 && listState.firstVisibleItemIndex != currentPage) {
            onPageChanged(listState.firstVisibleItemIndex)
        }
    }

    LaunchedEffect(currentPage, continuousMode) {
        if (continuousMode && session.pageCount > 0 && listState.firstVisibleItemIndex != currentPage) {
            listState.scrollToItem(currentPage.coerceIn(0, session.pageCount - 1))
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Sub-toolbar for PDF controls
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .widthIn(min = maxWidth)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { if (currentPage > 0) onPageChanged(currentPage - 1) },
                            enabled = currentPage > 0,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = "Previous page")
                        }
                        Surface(
                            onClick = { if (session.pageCount > 0) showJumpDialog = true },
                            enabled = session.pageCount > 0,
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.testTag("pdf_page_indicator")
                        ) {
                            Text(
                                text = if (session.pageCount > 0) {
                                    "Page ${currentPage.coerceIn(0, session.pageCount - 1) + 1} / ${session.pageCount}"
                                } else {
                                    "Page 0 / 0"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                        IconButton(
                            onClick = { if (currentPage < session.pageCount - 1) onPageChanged(currentPage + 1) },
                            enabled = currentPage < session.pageCount - 1,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = "Next page")
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                val next = (pinchScale - 0.25f).coerceIn(1f, 3f)
                                pinchScale = next
                                if (next <= 1.01f) panOffset = Offset.Zero
                                onZoomChanged(next)
                            },
                            enabled = pinchScale > 1.01f,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.ZoomOut, contentDescription = "Zoom out")
                        }
                        IconButton(
                            onClick = {
                                val next = (pinchScale + 0.25f).coerceIn(1f, 3f)
                                pinchScale = next
                                onZoomChanged(next)
                            },
                            enabled = pinchScale < 3f,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.ZoomIn, contentDescription = "Zoom in")
                        }
                        if (session.supportsNativeTextCopy) {
                            IconButton(
                                onClick = {
                                    coroutineScope.launch {
                                        val text = session.extractPageText(currentPage)
                                        if (!text.isNullOrBlank()) {
                                            clipboard.setText(AnnotatedString(text))
                                            onMessage("Copied page ${currentPage + 1} text")
                                        } else {
                                            onMessage("No selectable text found on page ${currentPage + 1}")
                                        }
                                    }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy page text")
                            }
                        }
                        IconButton(
                            onClick = { showThumbnails = !showThumbnails },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.GridView, contentDescription = "Toggle page thumbnails")
                        }
                        IconButton(
                            onClick = { continuousMode = !continuousMode },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.ViewAgenda, contentDescription = if (continuousMode) "Single page mode" else "Continuous scroll mode")
                        }
                    }
                }
            }
        }

        if (searchQuery.isNotBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                val msg = if (!session.supportsNativeSearch) {
                    "PDF text search requires Android 15 (API 35) or higher."
                } else if (searchMatches.isEmpty()) {
                    "No matches found for \"$searchQuery\""
                } else {
                    "Found on ${searchMatches.size} page(s): " + searchMatches.take(5).joinToString { "p.${it.pageIndex + 1}" }
                }
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    if (searchMatches.isNotEmpty()) {
                        TextButton(onClick = { onPageChanged(searchMatches.first().pageIndex) }) {
                            Text("Jump to first")
                        }
                    }
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount >= 2 || pinchScale > 1.01f) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val nextScale = (pinchScale * zoomChange).coerceIn(1f, 3f)
                                if (pressedCount >= 2 || zoomChange != 1f) {
                                    pinchScale = nextScale
                                    onZoomChanged(nextScale)
                                    val maxPanX = (size.width * (nextScale - 1f)) / 2f
                                    val maxPanY = (size.height * (nextScale - 1f)) / 2f
                                    panOffset = if (nextScale <= 1.01f) {
                                        Offset.Zero
                                    } else {
                                        Offset(
                                            x = (panOffset.x + panChange.x).coerceIn(-maxPanX, maxPanX),
                                            y = (panOffset.y + panChange.y).coerceIn(-maxPanY, maxPanY)
                                        )
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                } else if (pinchScale > 1.01f && kotlin.math.abs(panChange.x) > kotlin.math.abs(panChange.y)) {
                                    val maxPanX = (size.width * (pinchScale - 1f)) / 2f
                                    panOffset = panOffset.copy(
                                        x = (panOffset.x + panChange.x).coerceIn(-maxPanX, maxPanX)
                                    )
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        ) {
            val viewportWidthPx = with(LocalDensity.current) { maxWidth.toPx().toInt().coerceAtLeast(320) }

            if (session.pageCount <= 0) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "This PDF document contains 0 pages.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (continuousMode) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = pinchScale
                            scaleY = pinchScale
                            translationX = panOffset.x
                        }
                ) {
                    items(session.pageCount, key = { it }) { pageIdx ->
                        PdfPageBitmapCard(
                            session = session,
                            pageIndex = pageIdx,
                            targetWidthPx = viewportWidthPx,
                            zoomFactor = pinchScale,
                            prefetchAdjacent = prefetchAdjacent
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp)
                        .graphicsLayer {
                            scaleX = pinchScale
                            scaleY = pinchScale
                            translationX = panOffset.x
                            translationY = panOffset.y
                        },
                    contentAlignment = Alignment.Center
                ) {
                    PdfPageBitmapCard(
                        session = session,
                        pageIndex = currentPage.coerceIn(0, session.pageCount - 1),
                        targetWidthPx = viewportWidthPx,
                        zoomFactor = pinchScale,
                        prefetchAdjacent = prefetchAdjacent
                    )
                }
            }
        }

        if (showThumbnails && session.pageCount > 0) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                LazyRow(
                    contentPadding = PaddingValues(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(session.pageCount, key = { "thumb_$it" }) { idx ->
                        val thumb by produceState<Bitmap?>(initialValue = null, idx, session) {
                            value = session.renderThumbnail(idx, 200)
                        }
                        Surface(
                            onClick = { onPageChanged(idx) },
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(
                                width = if (idx == currentPage) 2.dp else 1.dp,
                                color = if (idx == currentPage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            )
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(4.dp)
                            ) {
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb!!.asImageBitmap(),
                                        contentDescription = "Thumbnail page ${idx + 1}",
                                        modifier = Modifier.size(56.dp, 74.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                } else {
                                    Box(modifier = Modifier.size(56.dp, 74.dp), contentAlignment = Alignment.Center) {
                                        Text("${idx + 1}", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                Text(
                                    text = "${idx + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (idx == currentPage) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showJumpDialog) {
        var pageInput by remember { mutableStateOf("${currentPage + 1}") }
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            shape = MaterialTheme.shapes.large,
            title = { Text("Jump to page") },
            text = {
                OutlinedTextField(
                    value = pageInput,
                    onValueChange = { pageInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Page (1–${session.pageCount})") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val target = pageInput.toIntOrNull()
                    if (target != null && target in 1..session.pageCount) {
                        onPageChanged(target - 1)
                    }
                    showJumpDialog = false
                }) {
                    Text("Go")
                }
            },
            dismissButton = {
                TextButton(onClick = { showJumpDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun PdfPageBitmapCard(
    session: PagedDocumentSession,
    pageIndex: Int,
    targetWidthPx: Int,
    zoomFactor: Float,
    prefetchAdjacent: Boolean
) {
    val renderState by produceState<Pair<Boolean, Bitmap?>>(
        initialValue = false to null,
        pageIndex,
        targetWidthPx,
        zoomFactor,
        session
    ) {
        val bmp = session.renderPage(pageIndex, targetWidthPx, zoomFactor)
        value = true to bmp
        if (bmp != null && prefetchAdjacent && pageIndex + 1 < session.pageCount) {
            session.renderPage(pageIndex + 1, targetWidthPx, 1f)
        }
    }

    val attempted = renderState.first
    val bitmap = renderState.second

    Surface(
        color = Color.White,
        shape = MaterialTheme.shapes.small,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "PDF page ${pageIndex + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat())
            )
        } else if (!attempted) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Unable to render page ${pageIndex + 1}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
