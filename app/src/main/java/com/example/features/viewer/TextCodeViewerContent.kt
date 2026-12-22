package com.example.features.viewer

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.model.SyntaxThemePreference
import com.example.core.model.ThemeMode
import com.example.core.model.UserPreferences
import com.example.core.rendering.DocumentSession
import com.example.core.rendering.IndexedTextLine
import com.example.core.rendering.LineSearchMatch
import com.example.core.rendering.TextCodeDocumentSession
import com.example.renderers.textcode.TextMateSupport
import com.example.ui.theme.JetBrainsMonoFontFamily
import io.github.rosemoe.sora.widget.CodeEditor
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun TextCodeViewerContent(
    session: TextCodeDocumentSession,
    currentLine: Int,
    searchQuery: String,
    preferences: UserPreferences,
    onLineChanged: (Int) -> Unit,
    onSessionReplaced: (DocumentSession) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val defaultFontSp = preferences.codeFontSizeSp.coerceIn(10, 36)

    var showLineNumbers by rememberSaveable { mutableStateOf(preferences.showLineNumbers) }
    var wordWrap by rememberSaveable { mutableStateOf(preferences.wordWrap) }
    var fontSizeSp by rememberSaveable { mutableIntStateOf(defaultFontSp) }
    var showGoToLineDialog by remember { mutableStateOf(false) }
    var encodingMenuExpanded by remember { mutableStateOf(false) }

    val useDarkCodeTheme = when (preferences.syntaxTheme) {
        SyntaxThemePreference.DARK -> true
        SyntaxThemePreference.LIGHT -> false
        SyntaxThemePreference.AUTO -> when (preferences.themeMode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
        }
    }

    val searchMatches by produceState(initialValue = emptyList<LineSearchMatch>(), searchQuery, session) {
        value = if (searchQuery.isNotBlank()) {
            runCatching { session.searchLines(searchQuery) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Code / Text sub-toolbar strictly OUTSIDE Sora Editor / large-file list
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            onClick = { showGoToLineDialog = true },
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.testTag("code_go_to_line_button")
                        ) {
                            Text(
                                text = "Ln $currentLine / ${session.totalLines}",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                        Box {
                            OutlinedTextChip(
                                label = session.currentEncoding,
                                onClick = { encodingMenuExpanded = true }
                            )
                            DropdownMenu(
                                expanded = encodingMenuExpanded,
                                onDismissRequest = { encodingMenuExpanded = false }
                            ) {
                                session.availableEncodings.forEach { enc ->
                                    DropdownMenuItem(
                                        text = { Text(enc) },
                                        onClick = {
                                            encodingMenuExpanded = false
                                            coroutineScope.launch {
                                                runCatching { session.reopenWithEncoding(enc) }
                                                    .onSuccess { reopened -> onSessionReplaced(reopened) }
                                                    .onFailure { err ->
                                                        onMessage("Unable to switch encoding to $enc: ${err.message ?: "I/O error"}")
                                                    }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { showLineNumbers = !showLineNumbers },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.FormatListNumbered, contentDescription = "Toggle line numbers")
                        }
                        IconButton(
                            onClick = { wordWrap = !wordWrap },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.WrapText, contentDescription = "Toggle word wrap")
                        }
                        TextButton(
                            onClick = { fontSizeSp = (fontSizeSp - 2).coerceAtLeast(10) },
                            enabled = fontSizeSp > 10,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("zoom_out_button")
                        ) { Text("A-") }
                        Surface(
                            onClick = { fontSizeSp = defaultFontSp },
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("zoom_reset_button")
                                .semantics {
                                    contentDescription = "Reset font size (${fontSizeSp}sp)"
                                }
                        ) {
                            Text(
                                text = "${fontSizeSp}sp",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                        TextButton(
                            onClick = { fontSizeSp = (fontSizeSp + 2).coerceAtMost(36) },
                            enabled = fontSizeSp < 36,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("zoom_in_button")
                        ) { Text("A+") }
                        if (!session.isLargeFileMode) {
                            IconButton(
                                onClick = {
                                    coroutineScope.launch {
                                        val txt = session.loadFullTextForCodeEditor().orEmpty()
                                        clipboard.setText(AnnotatedString(txt.take(256_000)))
                                        onMessage("Copied source text")
                                    }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy text")
                            }
                        }
                    }
                }
            }
        }

        if (session.isLargeFileMode) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Large-File Mode active: streaming sparse line windows without loading entire file into Sora Editor.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }

        if (searchQuery.isNotBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (searchMatches.isEmpty()) "No matches for \"$searchQuery\"" else "${searchMatches.size} line match(es)",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (searchMatches.isNotEmpty()) {
                        TextButton(onClick = { onLineChanged(searchMatches.first().lineNumber) }) {
                            Text("Line ${searchMatches.first().lineNumber}")
                        }
                    }
                }
            }
        }

        if (!session.isLargeFileMode) {
            SoraReadOnlyCodeView(
                session = session,
                showLineNumbers = showLineNumbers,
                wordWrap = wordWrap,
                showWhitespace = preferences.showWhitespace,
                tabWidth = preferences.tabWidth,
                fontSizeSp = fontSizeSp,
                useDarkTheme = useDarkCodeTheme,
                targetLine = currentLine,
                onLineChanged = onLineChanged,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
            )
        } else {
            LargeFileStreamingLinesView(
                session = session,
                showLineNumbers = showLineNumbers,
                wordWrap = wordWrap,
                fontSizeSp = fontSizeSp,
                defaultFontSp = defaultFontSp,
                onFontSizeChanged = { next -> fontSizeSp = next.coerceIn(10, 36) },
                targetLine = currentLine,
                onLineChanged = onLineChanged,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
            )
        }
    }

    if (showGoToLineDialog) {
        var lineInput by remember { mutableStateOf(currentLine.toString()) }
        AlertDialog(
            onDismissRequest = { showGoToLineDialog = false },
            shape = MaterialTheme.shapes.large,
            title = { Text("Go to line") },
            text = {
                OutlinedTextField(
                    value = lineInput,
                    onValueChange = { lineInput = it.filter { c -> c.isDigit() } },
                    label = { Text("Line (1–${session.totalLines})") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val target = lineInput.toIntOrNull()
                    if (target != null && target in 1..session.totalLines) {
                        onLineChanged(target)
                    }
                    showGoToLineDialog = false
                }) { Text("Go") }
            },
            dismissButton = {
                TextButton(onClick = { showGoToLineDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun OutlinedTextChip(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun SoraReadOnlyCodeView(
    session: TextCodeDocumentSession,
    showLineNumbers: Boolean,
    wordWrap: Boolean,
    showWhitespace: Boolean,
    tabWidth: Int,
    fontSizeSp: Int,
    useDarkTheme: Boolean,
    targetLine: Int,
    onLineChanged: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val loadedText by produceState<String?>(initialValue = null, session) {
        value = runCatching { session.loadFullTextForCodeEditor() }.getOrDefault("")
    }

    if (loadedText == null) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text("Loading code…", style = MaterialTheme.typography.bodyMedium)
        }
        return
    }

    androidx.compose.runtime.key(session) {
        var editorRef by remember { mutableStateOf<CodeEditor?>(null) }
        var lastAppliedDarkTheme by remember { mutableStateOf<Boolean?>(null) }
        var lastAppliedFontSizeSp by remember { mutableIntStateOf(-1) }

        LaunchedEffect(targetLine, editorRef) {
            val ed = editorRef ?: return@LaunchedEffect
            val lineZero = (targetLine - 1).coerceIn(0, (ed.lineCount - 1).coerceAtLeast(0))
            runCatching { ed.jumpToLine(lineZero) }
        }

        AndroidView(
            modifier = modifier.testTag("sora_code_editor_view"),
            factory = { ctx ->
                CodeEditor(ctx).apply {
                    // Strictly read-only: disable editing, keyboard input, undo, and suggestions
                    isEditable = false
                    props.disallowSuggestions = true
                    setUndoEnabled(false)
                    isScalable = true
                    setScaleTextSizes(10f, 36f)
                    typefaceText = Typeface.MONOSPACE
                    typefaceLineNumber = Typeface.MONOSPACE
                    val scheme = TextMateSupport.applyTheme(ctx, useDarkTheme)
                    if (scheme != null) colorScheme = scheme
                    lastAppliedDarkTheme = useDarkTheme
                    val lang = TextMateSupport.createLanguageForScope(ctx, session.format.textMateScope)
                    if (lang != null) setEditorLanguage(lang)
                    setText(loadedText)
                    setTextSize(fontSizeSp.toFloat())
                    lastAppliedFontSizeSp = fontSizeSp
                    val initLine = (targetLine - 1).coerceIn(0, (lineCount - 1).coerceAtLeast(0))
                    runCatching { jumpToLine(initLine) }
                    editorRef = this
                }
            },
            update = { editor ->
                editor.isEditable = false
                editor.isLineNumberEnabled = showLineNumbers
                editor.isWordwrap = wordWrap
                editor.tabWidth = tabWidth
                if (lastAppliedFontSizeSp != fontSizeSp) {
                    editor.setTextSize(fontSizeSp.toFloat())
                    lastAppliedFontSizeSp = fontSizeSp
                }
                editor.nonPrintablePaintingFlags = if (showWhitespace) {
                    CodeEditor.FLAG_DRAW_WHITESPACE_LEADING or CodeEditor.FLAG_DRAW_WHITESPACE_INNER
                } else {
                    0
                }
                if (lastAppliedDarkTheme != useDarkTheme) {
                    TextMateSupport.applyTheme(context, useDarkTheme)?.let { editor.colorScheme = it }
                    lastAppliedDarkTheme = useDarkTheme
                }
            },
            onRelease = { editor ->
                editor.release()
            }
        )
    }
}

@Composable
private fun LargeFileStreamingLinesView(
    session: TextCodeDocumentSession,
    showLineNumbers: Boolean,
    wordWrap: Boolean,
    fontSizeSp: Int,
    defaultFontSp: Int,
    onFontSizeChanged: (Int) -> Unit,
    targetLine: Int,
    onLineChanged: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val windowSize = 300
    val limits = ZoomLimits.TEXT_CODE
    var windowStart by rememberSaveable(session.source.uriString) {
        mutableIntStateOf(targetLine.coerceIn(1, session.totalLines.coerceAtLeast(1)))
    }
    var gestureScale by remember(fontSizeSp, defaultFontSp) {
        mutableFloatStateOf((fontSizeSp.toFloat() / defaultFontSp.coerceAtLeast(10)).coerceIn(limits.minScale, limits.maxScale))
    }

    LaunchedEffect(targetLine) {
        val safeTarget = targetLine.coerceIn(1, session.totalLines.coerceAtLeast(1))
        if (safeTarget < windowStart || safeTarget >= windowStart + windowSize) {
            windowStart = safeTarget
        }
    }

    val lines by produceState<List<IndexedTextLine>>(initialValue = emptyList(), windowStart, session) {
        value = runCatching { session.readLineWindow(windowStart, windowSize) }.getOrDefault(emptyList())
    }
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()

    Column(modifier = modifier.background(MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = {
                    val prev = (windowStart - windowSize).coerceAtLeast(1)
                    windowStart = prev
                    onLineChanged(prev)
                },
                enabled = windowStart > 1
            ) { Text("Previous $windowSize lines") }
            Text(
                text = "Lines $windowStart–${(windowStart + lines.size - 1).coerceAtLeast(windowStart)}",
                style = MaterialTheme.typography.labelMedium
            )
            TextButton(
                onClick = {
                    val next = (windowStart + windowSize).coerceAtMost(session.totalLines)
                    windowStart = next
                    onLineChanged(next)
                },
                enabled = windowStart + windowSize <= session.totalLines
            ) { Text("Next $windowSize lines") }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .focalZoomAndPan(
                    scaleProvider = { gestureScale },
                    panProvider = { Offset.Zero },
                    limits = limits,
                    allowVerticalPan = false,
                    onTransformChange = { nextScale, _ ->
                        gestureScale = nextScale
                        onFontSizeChanged((defaultFontSp * nextScale).roundToInt().coerceIn(10, 36))
                    }
                )
        ) {
            SelectionContainer {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .let { if (!wordWrap) it.horizontalScroll(hScroll) else it }
                ) {
                    items(lines, key = { it.lineNumber }) { item ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            if (showLineNumbers) {
                                Text(
                                    text = item.lineNumber.toString().padStart(6, ' '),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = fontSizeSp.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                            }
                            Text(
                                text = item.content,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = fontSizeSp.sp,
                                softWrap = wordWrap
                            )
                        }
                    }
                }
            }
        }
    }
}
