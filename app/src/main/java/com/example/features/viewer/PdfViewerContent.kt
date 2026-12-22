package com.example.features.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.core.rendering.PageSearchMatch
import com.example.core.rendering.PagedDocumentSession
import kotlinx.coroutines.launch
import kotlin.math.abs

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
    val limits = ZoomLimits.PDF

    var continuousMode by rememberSaveable { mutableStateOf(true) }
    var showThumbnails by rememberSaveable { mutableStateOf(false) }
    var showJumpDialog by remember { mutableStateOf(false) }

    val initialScale = ZoomMath.clampScale(zoomFactor, limits)
    var displayScale by rememberSaveable { mutableFloatStateOf(initialScale) }
    var renderScale by rememberSaveable { mutableFloatStateOf(initialScale) }
    var zoomModeName by rememberSaveable { mutableStateOf(ZoomMode.FIT_WIDTH.name) }
    var panX by rememberSaveable { mutableFloatStateOf(0f) }
    var panY by rememberSaveable { mutableFloatStateOf(0f) }
    var pageAspectRatio by rememberSaveable { mutableFloatStateOf(0.7727f) }

    val zoomMode = runCatching { ZoomMode.valueOf(zoomModeName) }.getOrDefault(ZoomMode.FIT_WIDTH)

    var lastViewportWidthPx by remember { mutableFloatStateOf(0f) }
    var lastViewportHeightPx by remember { mutableFloatStateOf(0f) }

    val searchMatches by produceState(initialValue = emptyList<PageSearchMatch>(), searchQuery, session) {
        value = if (searchQuery.isNotBlank() && session.supportsNativeSearch) {
            session.searchText(searchQuery)
        } else {
            emptyList()
        }
    }

    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = currentPage.coerceIn(0, (session.pageCount - 1).coerceAtLeast(0))
    )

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

    fun applyZoomImmediate(scale: Float, mode: ZoomMode, resetPan: Boolean) {
        val clamped = ZoomMath.clampScale(scale, limits)
        displayScale = clamped
        renderScale = clamped
        zoomModeName = mode.name
        if (resetPan || clamped <= 1.001f) {
            panX = 0f
            panY = 0f
        } else if (lastViewportWidthPx > 0f && lastViewportHeightPx > 0f) {
            val vp = IntSize(lastViewportWidthPx.toInt(), lastViewportHeightPx.toInt())
            val contentBase = if (continuousMode) {
                vp
            } else {
                IntSize(vp.width, (vp.width / pageAspectRatio.coerceAtLeast(0.2f)).toInt().coerceAtLeast(1))
            }
            val clampedPan = ZoomMath.clampPan(
                pan = Offset(panX, panY),
                scale = clamped,
                viewportSize = vp,
                contentBaseSize = contentBase,
                allowVerticalPan = !continuousMode
            )
            panX = clampedPan.x
            panY = clampedPan.y
        }
        onZoomChanged(clamped)
    }

    fun fitToPage() {
        val target = ZoomMath.computeFitToPageRelativeScale(
            viewportWidth = lastViewportWidthPx,
            viewportHeight = lastViewportHeightPx,
            pageAspectRatio = pageAspectRatio,
            limits = limits
        )
        applyZoomImmediate(target, ZoomMode.FIT_PAGE, resetPan = true)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Sub-toolbar strictly OUTSIDE zoomable viewport
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val availableWidth = maxWidth
                val isCompact = availableWidth < 600.dp
                val pageNavCluster: @Composable () -> Unit = {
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
                }
                val zoomCluster: @Composable () -> Unit = {
                    ZoomControlsBar(
                        scale = displayScale,
                        limits = limits,
                        activeMode = zoomMode,
                        onZoomOut = { applyZoomImmediate(displayScale - limits.step, ZoomMode.CUSTOM, resetPan = false) },
                        onZoomIn = { applyZoomImmediate(displayScale + limits.step, ZoomMode.CUSTOM, resetPan = false) },
                        onReset = { applyZoomImmediate(1f, ZoomMode.FIT_WIDTH, resetPan = true) },
                        onFitWidth = { applyZoomImmediate(1f, ZoomMode.FIT_WIDTH, resetPan = true) },
                        onFitPage = { fitToPage() }
                    )
                }
                val actionCluster: @Composable () -> Unit = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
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
                            onClick = {
                                continuousMode = !continuousMode
                                panY = 0f
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                Icons.Filled.ViewAgenda,
                                contentDescription = if (continuousMode) "Single page mode" else "Continuous scroll mode"
                            )
                        }
                    }
                }

                if (isCompact) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .widthIn(min = availableWidth - 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            pageNavCluster()
                            actionCluster()
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            zoomCluster()
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .widthIn(min = maxWidth)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        pageNavCluster()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            zoomCluster()
                            actionCluster()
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
                .clipToBounds()
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            val density = LocalDensity.current
            val viewportWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(320f) }
            val viewportHeightPx = with(density) { maxHeight.toPx().coerceAtLeast(240f) }
            val fitPageScale = remember(viewportWidthPx, viewportHeightPx, pageAspectRatio) {
                ZoomMath.computeFitToPageRelativeScale(
                    viewportWidth = viewportWidthPx,
                    viewportHeight = viewportHeightPx,
                    pageAspectRatio = pageAspectRatio,
                    limits = limits
                )
            }

            // Re-clamp pan offset whenever viewport rotates or resizes
            LaunchedEffect(viewportWidthPx, viewportHeightPx, displayScale, continuousMode, pageAspectRatio) {
                lastViewportWidthPx = viewportWidthPx
                lastViewportHeightPx = viewportHeightPx
                val vp = IntSize(viewportWidthPx.toInt(), viewportHeightPx.toInt())
                val contentBase = if (continuousMode) {
                    vp
                } else {
                    IntSize(vp.width, (vp.width / pageAspectRatio.coerceAtLeast(0.2f)).toInt().coerceAtLeast(1))
                }
                val clamped = ZoomMath.clampPan(
                    pan = Offset(panX, panY),
                    scale = displayScale,
                    viewportSize = vp,
                    contentBaseSize = contentBase,
                    allowVerticalPan = !continuousMode
                )
                panX = clamped.x
                panY = clamped.y
            }

            // Recompute fit-to-page zoom when rotating/entering fullscreen in FIT_PAGE mode
            LaunchedEffect(fitPageScale, zoomMode) {
                if (zoomMode == ZoomMode.FIT_PAGE && abs(displayScale - fitPageScale) > 0.01f) {
                    displayScale = fitPageScale
                    renderScale = fitPageScale
                    panX = 0f
                    panY = 0f
                }
            }

            val gestureModifier = Modifier
                .fillMaxSize()
                .focalZoomAndPan(
                    scaleProvider = { displayScale },
                    panProvider = { Offset(panX, panY) },
                    limits = limits,
                    allowVerticalPan = !continuousMode,
                    contentBaseSizeProvider = { vp ->
                        if (continuousMode) {
                            vp
                        } else {
                            IntSize(vp.width, (vp.width / pageAspectRatio.coerceAtLeast(0.2f)).toInt().coerceAtLeast(1))
                        }
                    },
                    baseFitScaleProvider = {
                        if (zoomMode == ZoomMode.FIT_PAGE) fitPageScale else 1f
                    },
                    onTransformChange = { nextScale, nextPan ->
                        displayScale = nextScale
                        panX = nextPan.x
                        panY = nextPan.y
                        zoomModeName = when {
                            abs(nextScale - 1f) < 0.02f -> ZoomMode.FIT_WIDTH.name
                            abs(nextScale - fitPageScale) < 0.02f -> ZoomMode.FIT_PAGE.name
                            else -> ZoomMode.CUSTOM.name
                        }
                    },
                    onTransformSettled = { settledScale, _ ->
                        renderScale = settledScale
                        onZoomChanged(settledScale)
                    },
                    onSwipePrev = if (!continuousMode && currentPage > 0) {
                        {
                            panX = 0f
                            panY = 0f
                            onPageChanged(currentPage - 1)
                        }
                    } else null,
                    onSwipeNext = if (!continuousMode && currentPage < session.pageCount - 1) {
                        {
                            panX = 0f
                            panY = 0f
                            onPageChanged(currentPage + 1)
                        }
                    } else null
                )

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
                Box(modifier = gestureModifier) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = displayScale
                                scaleY = displayScale
                                translationX = panX
                            }
                    ) {
                        items(session.pageCount, key = { it }) { pageIdx ->
                            PdfPageBitmapCard(
                                session = session,
                                pageIndex = pageIdx,
                                targetWidthPx = viewportWidthPx.toInt().coerceAtLeast(320),
                                zoomFactor = renderScale,
                                prefetchAdjacent = prefetchAdjacent,
                                onAspectRatioResolved = { idx, ratio ->
                                    if (idx == currentPage && ratio > 0.1f) {
                                        pageAspectRatio = ratio
                                    }
                                }
                            )
                        }
                    }
                }
            } else {
                val safePage = currentPage.coerceIn(0, session.pageCount - 1)
                Box(
                    modifier = gestureModifier,
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp)
                            .graphicsLayer {
                                scaleX = displayScale
                                scaleY = displayScale
                                translationX = panX
                                translationY = panY
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        PdfPageBitmapCard(
                            session = session,
                            pageIndex = safePage,
                            targetWidthPx = viewportWidthPx.toInt().coerceAtLeast(320),
                            zoomFactor = renderScale,
                            prefetchAdjacent = prefetchAdjacent,
                            onAspectRatioResolved = { idx, ratio ->
                                if (idx == safePage && ratio > 0.1f) {
                                    pageAspectRatio = ratio
                                }
                            }
                        )
                    }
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
                            onClick = {
                                panX = 0f
                                panY = 0f
                                onPageChanged(idx)
                            },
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
                        panX = 0f
                        panY = 0f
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
    prefetchAdjacent: Boolean,
    onAspectRatioResolved: (Int, Float) -> Unit
) {
    val renderState by produceState<Pair<Boolean, Bitmap?>>(
        initialValue = false to null,
        pageIndex,
        targetWidthPx,
        zoomFactor,
        session
    ) {
        val bmp = session.renderPage(pageIndex, targetWidthPx, zoomFactor)
        if (bmp != null) {
            onAspectRatioResolved(pageIndex, bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat())
        }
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
