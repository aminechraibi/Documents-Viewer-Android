package com.example.features.viewer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.rendering.StructuredDataDocumentSession
import com.example.core.rendering.StructuredTreeNode
import com.example.ui.theme.BadgePptOrange
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun StructuredDataViewerContent(
    session: StructuredDataDocumentSession,
    searchQuery: String,
    fontScaleMultiplier: Float,
    zoomFactor: Float = 1f,
    onZoomChanged: (Float) -> Unit = {},
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val limits = ZoomLimits.DATA_TABLE

    var showTree by rememberSaveable(session.source.uriString) {
        mutableStateOf(!session.isLargeFileMode && session.rootNodes.isNotEmpty())
    }
    var usePretty by rememberSaveable(session.source.uriString) {
        mutableStateOf(session.prettySource != null)
    }
    var zoomScale by rememberSaveable { mutableFloatStateOf(ZoomMath.clampScale(zoomFactor, limits)) }

    fun setZoom(next: Float) {
        val clamped = ZoomMath.clampScale(next, limits)
        zoomScale = clamped
        onZoomChanged(clamped)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Sub-toolbar strictly OUTSIDE zoomable viewport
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
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (session.rootNodes.isNotEmpty()) {
                            FilterChip(
                                selected = showTree,
                                onClick = { showTree = true },
                                label = { Text("Tree") },
                                leadingIcon = { Icon(Icons.Filled.AccountTree, contentDescription = null) }
                            )
                        }
                        FilterChip(
                            selected = !showTree,
                            onClick = { showTree = false },
                            label = { Text(if (session.prettySource != null) "Formatted" else "Raw") },
                            leadingIcon = { Icon(Icons.Filled.Code, contentDescription = null) }
                        )
                        if (!showTree && session.prettySource != null) {
                            FilterChip(
                                selected = !usePretty,
                                onClick = { usePretty = !usePretty },
                                label = { Text(if (usePretty) "Pretty" else "Compact") }
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ZoomControlsBar(
                            scale = zoomScale,
                            limits = limits,
                            activeMode = if (zoomScale == 1f) ZoomMode.FIT_WIDTH else ZoomMode.CUSTOM,
                            onZoomOut = { setZoom(zoomScale - limits.step) },
                            onZoomIn = { setZoom(zoomScale + limits.step) },
                            onReset = { setZoom(1f) },
                            onFitWidth = { setZoom(1f) }
                        )
                        IconButton(
                            onClick = {
                                val txt = if (usePretty && session.prettySource != null) session.prettySource!! else session.rawSource
                                clipboard.setText(AnnotatedString(txt.take(256_000)))
                                onMessage("Copied ${session.format.shortBadge} source")
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy source")
                        }
                    }
                }
            }
        }

        if (session.parseError != null) {
            Surface(
                color = BadgePptOrange.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = session.parseError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = BadgePptOrange,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }

        if (showTree && session.rootNodes.isNotEmpty()) {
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
                LazyStructuredTree(
                    roots = session.rootNodes,
                    searchQuery = searchQuery,
                    zoomScale = zoomScale * fontScaleMultiplier,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            val textToDisplay = if (usePretty && session.prettySource != null) session.prettySource!! else session.rawSource
            val highlightColor = MaterialTheme.colorScheme.tertiaryContainer
            val highlightedPair = remember(textToDisplay, searchQuery, highlightColor) {
                if (searchQuery.isBlank()) {
                    null to 0
                } else {
                    val regex = Regex(Regex.escape(searchQuery), RegexOption.IGNORE_CASE)
                    var count = 0
                    val annotated = buildAnnotatedString {
                        var last = 0
                        for (match in regex.findAll(textToDisplay)) {
                            count++
                            if (match.range.first > last) {
                                append(textToDisplay.substring(last, match.range.first))
                            }
                            withStyle(SpanStyle(background = highlightColor, fontWeight = FontWeight.Bold)) {
                                append(match.value)
                            }
                            last = match.range.last + 1
                        }
                        if (last < textToDisplay.length) {
                            append(textToDisplay.substring(last))
                        }
                    }
                    annotated to count
                }
            }
            if (searchQuery.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (highlightedPair.second == 0) {
                            "No matches for \"$searchQuery\""
                        } else {
                            "${highlightedPair.second} match(es) for \"$searchQuery\""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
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
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        val effectiveSp = (13f * fontScaleMultiplier * zoomScale).coerceIn(8f, 34f).sp
                        if (highlightedPair.first != null) {
                            Text(
                                text = highlightedPair.first!!,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = effectiveSp
                            )
                        } else {
                            Text(
                                text = textToDisplay,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = effectiveSp
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class FlattenedTreeRow(
    val pathKey: String,
    val depth: Int,
    val node: StructuredTreeNode
)

@Composable
private fun LazyStructuredTree(
    roots: List<StructuredTreeNode>,
    searchQuery: String,
    zoomScale: Float,
    modifier: Modifier = Modifier
) {
    val expandedState = remember { mutableStateMapOf<String, Boolean>().apply { put("0", true) } }

    fun flatten(nodes: List<StructuredTreeNode>, prefix: String, depth: Int, out: MutableList<FlattenedTreeRow>) {
        nodes.forEachIndexed { index, node ->
            val path = "$prefix/$index"
            val matchesSearch = searchQuery.isBlank() ||
                node.key.contains(searchQuery, ignoreCase = true) ||
                node.valuePreview.contains(searchQuery, ignoreCase = true)
            if (matchesSearch || node.children.isNotEmpty()) {
                out.add(FlattenedTreeRow(path, depth, node))
            }
            val isExpanded = expandedState[path] == true || (searchQuery.isNotBlank() && depth < 3)
            if (isExpanded && node.children.isNotEmpty()) {
                flatten(node.children, path, depth + 1, out)
            }
        }
    }

    val flatRows = remember(roots, expandedState.toMap(), searchQuery) {
        mutableListOf<FlattenedTreeRow>().also { flatten(roots, "r", 0, it) }
    }

    val keyFontSp = (14f * zoomScale).coerceIn(9f, 32f).sp
    val valueFontSp = (12f * zoomScale).coerceIn(8f, 28f).sp
    val indentStepDp = (16f * zoomScale).dp

    LazyColumn(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(flatRows, key = { it.pathKey }) { row ->
            val hasChildren = row.node.children.isNotEmpty()
            val isExpanded = expandedState[row.pathKey] == true
            Row(
                modifier = Modifier
                    .clickable(enabled = hasChildren) {
                        expandedState[row.pathKey] = !isExpanded
                    }
                    .padding(start = indentStepDp * row.depth, top = 6.dp, bottom = 6.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasChildren) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse" else "Expand",
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Spacer(modifier = Modifier.width(18.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = row.node.key,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = keyFontSp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = row.node.valuePreview,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = valueFontSp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
