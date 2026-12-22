package com.example.features.viewer

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Toc
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.rendering.MarkupDocumentSession
import com.example.core.security.HtmlSanitizer
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.io.ByteArrayInputStream

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarkupViewerContent(
    session: MarkupDocumentSession,
    fontScaleMultiplier: Float,
    searchQuery: String = "",
    zoomFactor: Float = 1f,
    onZoomChanged: (Float) -> Unit = {},
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val limits = ZoomLimits.MARKUP
    var showSourceMode by rememberSaveable { mutableStateOf(false) }
    var zoomScale by rememberSaveable { mutableFloatStateOf(ZoomMath.clampScale(zoomFactor, limits)) }
    var showTocSheet by remember { mutableStateOf(false) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webMatchCount by remember { mutableIntStateOf(0) }

    fun setZoom(next: Float) {
        val clamped = ZoomMath.clampScale(next, limits)
        zoomScale = clamped
        onZoomChanged(clamped)
    }

    Column(modifier = modifier.fillMaxSize()) {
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
                        FilterChip(
                            selected = !showSourceMode,
                            onClick = { showSourceMode = false },
                            label = { Text("Preview") },
                            leadingIcon = { Icon(Icons.Filled.Visibility, contentDescription = null) }
                        )
                        FilterChip(
                            selected = showSourceMode,
                            onClick = { showSourceMode = true },
                            label = { Text("Source") },
                            leadingIcon = { Icon(Icons.Filled.Code, contentDescription = null) }
                        )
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
                        if (session.headings.isNotEmpty()) {
                            IconButton(
                                onClick = { showTocSheet = true },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Toc, contentDescription = "Document headings")
                            }
                        }
                    }
                }
            }
        }

        if (searchQuery.isNotBlank()) {
            val sourceMatches = remember(session.rawSource, searchQuery, showSourceMode) {
                if (!showSourceMode) 0 else Regex(Regex.escape(searchQuery), RegexOption.IGNORE_CASE)
                    .findAll(session.rawSource)
                    .count()
            }
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val count = if (showSourceMode) sourceMatches else webMatchCount
                    Text(
                        text = if (count == 0) "No matches for \"$searchQuery\"" else "$count match(es) for \"$searchQuery\"",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!showSourceMode && count > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { webViewRef?.findNext(false) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Previous match")
                            }
                            IconButton(
                                onClick = { webViewRef?.findNext(true) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Next match")
                            }
                        }
                    }
                }
            }
        }

        if (showSourceMode) {
            val highlightColor = MaterialTheme.colorScheme.tertiaryContainer
            val highlightedSource = remember(session.rawSource, searchQuery, highlightColor) {
                if (searchQuery.isBlank()) {
                    null
                } else {
                    val text = session.rawSource
                    val regex = Regex(Regex.escape(searchQuery), RegexOption.IGNORE_CASE)
                    buildAnnotatedString {
                        var last = 0
                        for (match in regex.findAll(text)) {
                            if (match.range.first > last) {
                                append(text.substring(last, match.range.first))
                            }
                            withStyle(SpanStyle(background = highlightColor, fontWeight = FontWeight.Bold)) {
                                append(match.value)
                            }
                            last = match.range.last + 1
                        }
                        if (last < text.length) {
                            append(text.substring(last))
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
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        val effectiveSp = (14f * fontScaleMultiplier * zoomScale).coerceIn(9f, 38f).sp
                        if (highlightedSource != null) {
                            Text(
                                text = highlightedSource,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = effectiveSp
                            )
                        } else {
                            Text(
                                text = session.rawSource,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = effectiveSp
                            )
                        }
                    }
                }
            }
        } else {
            SandboxedOfflineWebView(
                sanitizedHtml = session.sanitizedHtml,
                textZoomPercent = (100 * zoomScale * fontScaleMultiplier).toInt().coerceIn(60, 350),
                searchQuery = searchQuery,
                onExternalLinkTapped = { url -> pendingExternalUrl = url },
                onFindMatchesChanged = { count -> webMatchCount = count },
                onWebViewReady = { webViewRef = it },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds()
            )
        }
    }

    if (showTocSheet) {
        ModalBottomSheet(onDismissRequest = { showTocSheet = false }) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Headings", style = MaterialTheme.typography.titleMedium)
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(session.headings) { item ->
                        TextButton(
                            onClick = {
                                showTocSheet = false
                                if (!showSourceMode) {
                                    webViewRef?.findAllAsync(item.title)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${"  ".repeat((item.level - 1).coerceAtLeast(0))}${item.title}",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }

    pendingExternalUrl?.let { url ->
        AlertDialog(
            onDismissRequest = { pendingExternalUrl = null },
            shape = MaterialTheme.shapes.large,
            title = { Text("Open external link?") },
            text = { Text("Documents Viewer stays offline. Open this URL in your browser?\n\n$url") },
            confirmButton = {
                Button(onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        onMessage("No browser available to open link")
                    }
                    pendingExternalUrl = null
                }) { Text("Open Browser") }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalUrl = null }) { Text("Cancel") }
            }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedOfflineWebView(
    sanitizedHtml: String,
    textZoomPercent: Int,
    searchQuery: String,
    onExternalLinkTapped: (String) -> Unit,
    onFindMatchesChanged: (Int) -> Unit,
    onWebViewReady: (WebView) -> Unit,
    modifier: Modifier = Modifier
) {
    var lastLoadedHtml by remember { mutableStateOf<String?>(null) }
    var lastSearchQuery by remember { mutableStateOf("") }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    blockNetworkLoads = true
                    blockNetworkImage = true
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    textZoom = textZoomPercent
                }
                setFindListener { _, numberOfMatches, isDoneCounting ->
                    if (isDoneCounting) {
                        onFindMatchesChanged(numberOfMatches)
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val scheme = request?.url?.scheme?.lowercase()
                        return if (scheme == "about" || scheme == "data") {
                            super.shouldInterceptRequest(view, request)
                        } else {
                            WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val url = request?.url?.toString() ?: return true
                        if (HtmlSanitizer.isSafeExternalLink(url)) {
                            onExternalLinkTapped(url)
                        }
                        return true
                    }
                }
                loadDataWithBaseURL("about:blank", sanitizedHtml, "text/html", "UTF-8", null)
                lastLoadedHtml = sanitizedHtml
                onWebViewReady(this)
            }
        },
        update = { webView ->
            webView.settings.textZoom = textZoomPercent
            if (lastLoadedHtml != sanitizedHtml) {
                webView.loadDataWithBaseURL("about:blank", sanitizedHtml, "text/html", "UTF-8", null)
                lastLoadedHtml = sanitizedHtml
            }
            if (lastSearchQuery != searchQuery) {
                lastSearchQuery = searchQuery
                if (searchQuery.isNotBlank()) {
                    webView.findAllAsync(searchQuery)
                } else {
                    webView.clearMatches()
                    onFindMatchesChanged(0)
                }
            }
        },
        onRelease = { webView ->
            webView.destroy()
        }
    )
}
