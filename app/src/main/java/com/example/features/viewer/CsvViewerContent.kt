package com.example.features.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.rendering.CsvDocumentSession
import com.example.core.rendering.CsvSearchMatch
import com.example.core.rendering.DocumentSession
import kotlinx.coroutines.launch

@Composable
fun CsvViewerContent(
    session: CsvDocumentSession,
    currentRow: Int,
    searchQuery: String,
    onRowChanged: (Int) -> Unit,
    onSessionReplaced: (DocumentSession) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val horizontalScroll = rememberScrollState()
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentRow.coerceIn(0, (session.totalRows - 1).coerceAtLeast(0)))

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

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    onClick = { showJumpDialog = true },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = "${session.totalRows} rows × ${session.columnCount} cols (Row ${currentRow + 1})",
                        style = MaterialTheme.typography.labelLarge,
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
                                style = MaterialTheme.typography.labelMedium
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

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .horizontalScroll(horizontalScroll)
        ) {
            // Sticky Header Row
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp)) {
                    Text(
                        text = "#",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(56.dp)
                    )
                    for (colIdx in 0 until session.columnCount) {
                        val headerText = session.headers.getOrNull(colIdx).orEmpty().ifEmpty { "Col ${colIdx + 1}" }
                        Text(
                            text = headerText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .width(150.dp)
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
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(56.dp)
                        )
                        for (colIdx in 0 until session.columnCount) {
                            val cellText = row.getOrNull(colIdx).orEmpty()
                            Text(
                                text = cellText,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .width(150.dp)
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
