package com.example.features.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.rendering.CsvDocumentSession
import com.example.core.rendering.CsvSearchMatch
import com.example.core.rendering.DocumentSession
import kotlinx.coroutines.launch

@Composable
fun CsvViewerContent(
    session: CsvDocumentSession,
    currentRow: Int,
    searchQuery: String,
    zoomFactor: Float = 1f,
    onZoomChanged: (Float) -> Unit = {},
    onRowChanged: (Int) -> Unit,
    onSessionReplaced: (DocumentSession) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val horizontalScroll = rememberScrollState()
    val limits = ZoomLimits.DATA_TABLE

    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = currentRow.coerceIn(0, (session.totalRows - 1).coerceAtLeast(0))
    )

    var zoomScale by rememberSaveable { mutableFloatStateOf(ZoomMath.clampScale(zoomFactor, limits)) }
    var delimiterMenuExpanded by remember { mutableStateOf(false) }
    var showJumpDialog by remember { mutableStateOf(false) }

    val allRows by produceState(initialValue = emptyList<List<String>>(), session) {
        value = runCatching { session.loadRows(0, session.totalRows) }.getOrDefault(emptyList())
    }

    val searchMatches by produceState(initialValue = emptyList<CsvSearchMatch>(), searchQuery, session) {
        value = if (searchQuery.isNotBlank()) {
            runCatching { session.search(searchQuery) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }

    LaunchedEffect(listState.firstVisibleItemIndex) {
        if (listState.firstVisibleItemIndex != currentRow) {
            onRowChanged(listState.firstVisibleItemIndex)
        }
    }

    fun setZoom(next: Float) {
        val clamped = ZoomMath.clampScale(next, limits)
        zoomScale = clamped
        onZoomChanged(clamped)
    }

    val rowNumWidth = (56f * zoomScale).dp
    val colWidth = (150f * zoomScale).dp
    val headerFontSizeSp = (12f * zoomScale).coerceIn(8f, 28f).sp
    val cellFontSizeSp = (12f * zoomScale).coerceIn(8f, 28f).sp

    Column(modifier = modifier.fillMaxSize()) {
        // Sub-toolbar strictly OUTSIDE zoomable table viewport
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
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            onClick = { showJumpDialog = true },
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "${session.totalRows} rows × ${session.columnCount} cols (Row ${currentRow + 1})",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }

                        Box {
                            Surface(
                                onClick = { delimiterMenuExpanded = true },
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Filled.SwapHoriz, contentDescription = null)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = when (session.delimiter) {
                                            '\t' -> "Tab"
                                            ',' -> "Comma"
                                            ';' -> "Semicolon"
                                            '|' -> "Pipe"
                                            else -> session.delimiter.toString()
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = delimiterMenuExpanded,
                                onDismissRequest = { delimiterMenuExpanded = false }
                            ) {
                                listOf(',' to "Comma (,)", '\t' to "Tab (\\t)", ';' to "Semicolon (;)", '|' to "Pipe (|)").forEach { (delim, label) ->
                                    DropdownMenuItem(
                                        text = { Text(label) },
                                        onClick = {
                                            delimiterMenuExpanded = false
                                            coroutineScope.launch {
                                                runCatching { session.reopenWithDelimiter(delim) }
                                                    .onSuccess { reopened -> onSessionReplaced(reopened) }
                                                    .onFailure { err ->
                                                        onMessage("Unable to switch delimiter: ${err.message ?: "I/O error"}")
                                                    }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    ZoomControlsBar(
                        scale = zoomScale,
                        limits = limits,
                        activeMode = if (zoomScale == 1f) ZoomMode.FIT_WIDTH else ZoomMode.CUSTOM,
                        onZoomOut = { setZoom(zoomScale - limits.step) },
                        onZoomIn = { setZoom(zoomScale + limits.step) },
                        onReset = { setZoom(1f) },
                        onFitWidth = { setZoom(1f) }
                    )
                }
            }
        }

        if (searchQuery.isNotBlank()) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (searchMatches.isEmpty()) "No matches for \"$searchQuery\"" else "${searchMatches.size} cell match(es)",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (searchMatches.isNotEmpty()) {
                        TextButton(onClick = {
                            coroutineScope.launch {
                                listState.scrollToItem(searchMatches.first().rowIndex)
                            }
                        }) {
                            Text("Row ${searchMatches.first().rowIndex + 1}")
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .focalZoomAndPan(
                    scaleProvider = { zoomScale },
                    panProvider = { Offset.Zero },
                    limits = limits,
                    allowVerticalPan = false,
                    onTransformChange = { nextScale, _ -> zoomScale = nextScale },
                    onTransformSettled = { settledScale, _ -> onZoomChanged(settledScale) }
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(horizontalScroll)
            ) {
                // Sticky Header Row aligned with scaled body columns
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp)) {
                        Text(
                            text = "#",
                            fontSize = headerFontSizeSp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(rowNumWidth)
                        )
                        for (colIdx in 0 until session.columnCount) {
                            val headerText = session.headers.getOrNull(colIdx).orEmpty().ifEmpty { "Col ${colIdx + 1}" }
                            Text(
                                text = headerText,
                                fontSize = headerFontSizeSp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .width(colWidth)
                                    .padding(horizontal = 6.dp)
                            )
                        }
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(allRows.size, key = { it }) { rowIdx ->
                        val row = allRows[rowIdx]
                        Row(
                            modifier = Modifier
                                .background(
                                    if (rowIdx % 2 == 0) MaterialTheme.colorScheme.surface
                                    else MaterialTheme.colorScheme.background
                                )
                                .padding(vertical = 8.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = "${rowIdx + 1}",
                                fontSize = cellFontSizeSp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(rowNumWidth)
                            )
                            for (colIdx in 0 until session.columnCount) {
                                val cellText = row.getOrNull(colIdx).orEmpty()
                                Text(
                                    text = cellText,
                                    fontSize = cellFontSizeSp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .width(colWidth)
                                        .clickable {
                                            clipboard.setText(AnnotatedString(cellText))
                                            onMessage("Copied cell (${rowIdx + 1}, ${colIdx + 1})")
                                        }
                                        .padding(horizontal = 6.dp)
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (showJumpDialog) {
        var rowInput by remember { mutableStateOf("${currentRow + 1}") }
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            shape = MaterialTheme.shapes.large,
            title = { Text("Jump to row") },
            text = {
                OutlinedTextField(
                    value = rowInput,
                    onValueChange = { rowInput = it.filter { c -> c.isDigit() } },
                    label = { Text("Row (1–${session.totalRows})") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val target = rowInput.toIntOrNull()
                    if (target != null && target in 1..session.totalRows) {
                        coroutineScope.launch {
                            listState.scrollToItem(target - 1)
                            onRowChanged(target - 1)
                        }
                    }
                    showJumpDialog = false
                }) { Text("Go") }
            },
            dismissButton = {
                TextButton(onClick = { showJumpDialog = false }) { Text("Cancel") }
            }
        )
    }
}
