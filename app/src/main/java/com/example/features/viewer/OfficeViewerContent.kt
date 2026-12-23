package com.example.features.viewer

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import com.example.DocumentsViewerApplication
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.filled.SpeakerNotes
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SpeakerNotesOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import com.example.core.model.DocumentFormat
import com.example.core.model.ThemeMode
import com.example.core.rendering.OfficeDocumentSession
import com.example.core.rendering.OfficeEngineStatus
import com.example.core.rendering.OfficeRenderPayload
import com.example.core.rendering.SpeakerNotesResult
import com.example.ui.theme.BadgePptOrange
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.UUID

private data class OfficeStageArgs(
    val slideIndex: Int,
    val zoomScale: Float,
    val zoomCommandSeq: Int,
    val zoomCommandMode: String,
    val searchQuery: String,
    val darkTheme: Boolean
)

@Composable
fun OfficeViewerContent(
    session: OfficeDocumentSession,
    currentSlideIndex: Int,
    speakerNotesEnabled: Boolean,
    speakerNotesFontSizeSp: Int,
    speakerNotesResult: SpeakerNotesResult?,
    isLoadingNotes: Boolean,
    onSlideChanged: (Int) -> Unit,
    onToggleSpeakerNotes: () -> Unit,
    onAdjustNotesFontSize: (Int) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    fontScaleMultiplier: Float = 1f,
    zoomFactor: Float = 1f,
    onZoomChanged: (Float) -> Unit = {},
    searchQuery: String = "",
    themeMode: ThemeMode = ThemeMode.SYSTEM
) {
    val isPresentation = session.format in setOf(DocumentFormat.PPTX, DocumentFormat.ODP, DocumentFormat.PPT)
    val isSpreadsheet = session.format in setOf(DocumentFormat.XLSX, DocumentFormat.XLS, DocumentFormat.ODS)
    val limits = when {
        isPresentation -> ZoomLimits.OFFICE_SLIDES
        isSpreadsheet -> ZoomLimits.OFFICE_SHEET
        else -> ZoomLimits.OFFICE_DOC
    }

    var showJumpDialog by remember { mutableStateOf(false) }
    var splitRatio by rememberSaveable { mutableFloatStateOf(0.56f) }
    var zoomScale by rememberSaveable { mutableFloatStateOf(ZoomMath.clampScale(zoomFactor, limits)) }
    var zoomModeName by rememberSaveable {
        mutableStateOf(if (isPresentation) ZoomMode.FIT_PAGE.name else ZoomMode.FIT_WIDTH.name)
    }
    var zoomCommandSeq by remember { mutableIntStateOf(0) }
    var zoomCommandMode by remember { mutableStateOf("") }

    val zoomMode = runCatching { ZoomMode.valueOf(zoomModeName) }.getOrDefault(
        if (isPresentation) ZoomMode.FIT_PAGE else ZoomMode.FIT_WIDTH
    )

    val darkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    fun applyZoomScale(next: Float) {
        val clamped = ZoomMath.clampScale(next, limits)
        zoomScale = clamped
        zoomModeName = ZoomMode.CUSTOM.name
        onZoomChanged(clamped)
    }

    fun applyZoomMode(mode: ZoomMode, jsMode: String) {
        zoomScale = 1f
        zoomModeName = mode.name
        zoomCommandMode = jsMode
        zoomCommandSeq++
        onZoomChanged(1f)
    }

    val stageArgs = OfficeStageArgs(
        slideIndex = currentSlideIndex,
        zoomScale = zoomScale,
        zoomCommandSeq = zoomCommandSeq,
        zoomCommandMode = zoomCommandMode,
        searchQuery = searchQuery,
        darkTheme = darkTheme
    )

    Column(modifier = modifier.fillMaxSize()) {
        // Sub-toolbar strictly OUTSIDE the zoomable WebView stage
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val availableWidth = maxWidth
                val isCompactPresentation = isPresentation && availableWidth < 680.dp
                val slideNavCluster: @Composable () -> Unit = {
                    if (isPresentation && session.slideCount > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { if (currentSlideIndex > 0) onSlideChanged(currentSlideIndex - 1) },
                                enabled = currentSlideIndex > 0,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("slide_prev_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = "Previous slide")
                            }
                            Surface(
                                onClick = { showJumpDialog = true },
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.testTag("slide_indicator")
                            ) {
                                Text(
                                    text = "Slide ${currentSlideIndex + 1} / ${session.slideCount}",
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                                )
                            }
                            IconButton(
                                onClick = { if (currentSlideIndex < session.slideCount - 1) onSlideChanged(currentSlideIndex + 1) },
                                enabled = currentSlideIndex < session.slideCount - 1,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("slide_next_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = "Next slide")
                            }
                        }
                    } else {
                        Text(
                            text = session.format.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    }
                }
                val zoomCluster: @Composable () -> Unit = {
                    ZoomControlsBar(
                        scale = zoomScale,
                        limits = limits,
                        activeMode = zoomMode,
                        onZoomOut = { applyZoomScale(zoomScale - limits.step) },
                        onZoomIn = { applyZoomScale(zoomScale + limits.step) },
                        onReset = {
                            applyZoomMode(
                                mode = if (isPresentation) ZoomMode.FIT_PAGE else ZoomMode.FIT_WIDTH,
                                jsMode = "reset"
                            )
                        },
                        onFitWidth = { applyZoomMode(ZoomMode.FIT_WIDTH, "fit-width") },
                        onFitPage = if (!isSpreadsheet) {
                            { applyZoomMode(ZoomMode.FIT_PAGE, "fit-page") }
                        } else null
                    )
                }
                val notesToggleButton: @Composable () -> Unit = {
                    OutlinedButton(
                        onClick = onToggleSpeakerNotes,
                        shape = MaterialTheme.shapes.small,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("speaker_notes_toolbar_toggle")
                    ) {
                        Icon(
                            imageVector = if (speakerNotesEnabled) Icons.Filled.SpeakerNotesOff else Icons.AutoMirrored.Filled.SpeakerNotes,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (speakerNotesEnabled) "Hide speaker notes" else "Show speaker notes",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                if (isCompactPresentation) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .widthIn(min = availableWidth - 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            slideNavCluster()
                            notesToggleButton()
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
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        slideNavCluster()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            zoomCluster()
                            if (isPresentation) {
                                notesToggleButton()
                            }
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
        ) {
            val isWideLandscape = maxWidth > maxHeight && maxWidth >= 600.dp
            val movableOfficeStage = remember(session, fontScaleMultiplier) {
                movableContentOf<OfficeStageArgs> { args ->
                    OfficeCanvasStage(
                        session = session,
                        currentSlideIndex = args.slideIndex,
                        zoomScale = args.zoomScale,
                        zoomCommandSeq = args.zoomCommandSeq,
                        zoomCommandMode = args.zoomCommandMode,
                        fontScaleMultiplier = fontScaleMultiplier,
                        searchQuery = args.searchQuery,
                        darkTheme = args.darkTheme,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            if (speakerNotesEnabled && isPresentation) {
                if (isWideLandscape) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .weight(splitRatio)
                                .fillMaxHeight()
                                .clipToBounds()
                        ) {
                            movableOfficeStage(stageArgs)
                        }
                        Box(
                            modifier = Modifier
                                .width(14.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .pointerInput(Unit) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        splitRatio = (splitRatio + (dragAmount.x / 1000f)).coerceIn(0.3f, 0.75f)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.DragHandle, contentDescription = "Resize notes pane", modifier = Modifier.size(14.dp))
                        }
                        SpeakerNotesPanel(
                            slideIndex = currentSlideIndex,
                            fontSizeSp = speakerNotesFontSizeSp,
                            result = speakerNotesResult,
                            isLoading = isLoadingNotes,
                            onAdjustFontSize = onAdjustNotesFontSize,
                            onMessage = onMessage,
                            modifier = Modifier
                                .weight(1f - splitRatio)
                                .fillMaxHeight()
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .weight(splitRatio)
                                .fillMaxWidth()
                                .clipToBounds()
                        ) {
                            movableOfficeStage(stageArgs)
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(16.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .pointerInput(Unit) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        splitRatio = (splitRatio + (dragAmount.y / 1000f)).coerceIn(0.25f, 0.75f)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.DragHandle, contentDescription = "Resize notes panel", modifier = Modifier.size(16.dp))
                        }
                        SpeakerNotesPanel(
                            slideIndex = currentSlideIndex,
                            fontSizeSp = speakerNotesFontSizeSp,
                            result = speakerNotesResult,
                            isLoading = isLoadingNotes,
                            onAdjustFontSize = onAdjustNotesFontSize,
                            onMessage = onMessage,
                            modifier = Modifier
                                .weight(1f - splitRatio)
                                .fillMaxWidth()
                        )
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    movableOfficeStage(stageArgs)
                }
            }
        }
    }

    if (showJumpDialog && session.slideCount > 0) {
        var input by remember { mutableStateOf("${currentSlideIndex + 1}") }
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            shape = MaterialTheme.shapes.large,
            title = { Text("Jump to slide") },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.filter { c -> c.isDigit() } },
                    label = { Text("Slide (1–${session.slideCount})") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val idx = input.toIntOrNull()
                    if (idx != null && idx in 1..session.slideCount) {
                        onSlideChanged(idx - 1)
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

@Composable
private fun OfficeCanvasStage(
    session: OfficeDocumentSession,
    currentSlideIndex: Int,
    zoomScale: Float,
    zoomCommandSeq: Int,
    zoomCommandMode: String,
    fontScaleMultiplier: Float,
    searchQuery: String,
    darkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    when (val status = session.engineStatus) {
        is OfficeEngineStatus.Available -> {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "LibreOfficeKit native canvas active (${session.format.shortBadge})",
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }

        is OfficeEngineStatus.LightweightOffline -> {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                val fidelityNote = status.fidelityNote ?: when (val p = session.renderPayload) {
                    is OfficeRenderPayload.WebPackageDoc -> p.fidelityNote
                    is OfficeRenderPayload.HtmlDocument -> p.fidelityNote
                    is OfficeRenderPayload.HtmlSlides -> p.fidelityNote
                    null -> null
                }
                if (!fidelityNote.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = fidelityNote,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }

                when (val payload = session.renderPayload) {
                    is OfficeRenderPayload.WebPackageDoc -> {
                        SandboxedOfficePackageWebView(
                            payload = payload,
                            currentSlideIndex = currentSlideIndex,
                            zoomScale = zoomScale,
                            zoomCommandSeq = zoomCommandSeq,
                            zoomCommandMode = zoomCommandMode,
                            searchQuery = searchQuery,
                            darkTheme = darkTheme,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clipToBounds()
                                .testTag("office_webview_stage")
                        )
                    }

                    is OfficeRenderPayload.HtmlDocument -> {
                        OfflineStaticHtmlWebView(
                            sanitizedHtml = payload.sanitizedHtml,
                            zoomScale = zoomScale * fontScaleMultiplier,
                            searchQuery = searchQuery,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clipToBounds()
                                .testTag("office_html_stage")
                        )
                    }

                    is OfficeRenderPayload.HtmlSlides -> {
                        val slideHtml = payload.slidesHtml.getOrNull(currentSlideIndex)
                            ?: "<html><body><p>No slides available.</p></body></html>"
                        OfflineStaticHtmlWebView(
                            sanitizedHtml = slideHtml,
                            zoomScale = zoomScale * fontScaleMultiplier,
                            searchQuery = searchQuery,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clipToBounds()
                                .testTag("office_html_slides_stage")
                        )
                    }

                    null -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Unable to prepare offline render payload for ${session.format.displayName}.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }

        is OfficeEngineStatus.Blocked -> {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp)
                        .heightIn(min = 220.dp),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.WarningAmber,
                            contentDescription = "Native Office renderer blocked",
                            tint = BadgePptOrange,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = if (session.slideCount > 0) {
                                "Slide ${currentSlideIndex + 1} of ${session.slideCount} — Native Office Renderer Required"
                            } else {
                                "${session.format.displayName} — Native Office Renderer Required"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = status.reason,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = status.buildGuidance,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        if (session.format == DocumentFormat.PPTX || session.format == DocumentFormat.ODP) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Speaker notes & slide order extraction are active offline via the toolbar toggle above.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val ASSET_HOST = "appassets.androidplatform.net"

private class SafeSingleFilePathHandler(
    private val expectedToken: String,
    private val file: File,
    private val mimeType: String
) : WebViewAssetLoader.PathHandler {
    override fun handle(path: String): WebResourceResponse? {
        val cleanPath = path.trimStart('/')
        if (cleanPath != expectedToken || !file.exists() || !file.canRead()) {
            return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        return runCatching {
            val headers = mapOf(
                "Cache-Control" to "no-store",
                "X-Content-Type-Options" to "nosniff"
            )
            WebResourceResponse(mimeType, null, 200, "OK", headers, FileInputStream(file))
        }.getOrNull()
    }
}

private class MimeNormalizedAssetsPathHandler(
    private val delegate: WebViewAssetLoader.AssetsPathHandler
) : WebViewAssetLoader.PathHandler {
    override fun handle(path: String): WebResourceResponse? {
        val response = delegate.handle(path) ?: return null
        val lower = path.lowercase()
        val normalizedMime = when {
            lower.endsWith(".js") || lower.endsWith(".mjs") -> "application/javascript"
            lower.endsWith(".html") || lower.endsWith(".htm") -> "text/html"
            lower.endsWith(".css") -> "text/css"
            lower.endsWith(".json") -> "application/json"
            else -> null
        }
        if (normalizedMime != null && response.mimeType != normalizedMime) {
            response.mimeType = normalizedMime
        }
        return response
    }
}

@Keep
private class OfficeViewerBridge(
    private val onLoadedCallback: (Int) -> Unit,
    private val onErrorCallback: (String) -> Unit
) {
    @Keep
    @JavascriptInterface
    fun onLoaded(count: Int) {
        onLoadedCallback(count)
    }

    @Keep
    @JavascriptInterface
    fun onError(message: String) {
        onErrorCallback(message)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedOfficePackageWebView(
    payload: OfficeRenderPayload.WebPackageDoc,
    currentSlideIndex: Int,
    zoomScale: Float,
    zoomCommandSeq: Int,
    zoomCommandMode: String,
    searchQuery: String,
    darkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val diagnosticLogger = remember(context) {
        (context.applicationContext as? DocumentsViewerApplication)?.container?.diagnosticLogger
    }
    val sessionToken = remember(payload.tempFile.absolutePath) { UUID.randomUUID().toString() }
    var isLoading by remember(sessionToken) { mutableStateOf(true) }
    var errorMessage by remember(sessionToken) { mutableStateOf<String?>(null) }

    val assetLoader = remember(payload.tempFile.absolutePath, sessionToken) {
        WebViewAssetLoader.Builder()
            .setDomain(ASSET_HOST)
            .setHttpAllowed(false)
            .addPathHandler("/assets/", MimeNormalizedAssetsPathHandler(WebViewAssetLoader.AssetsPathHandler(context)))
            .addPathHandler("/doc/", SafeSingleFilePathHandler(sessionToken, payload.tempFile, payload.mimeType))
            .build()
    }

    val targetUrl = remember(payload.viewerAssetName, sessionToken) {
        "https://$ASSET_HOST/assets/office_viewer/${payload.viewerAssetName}" +
            "?token=$sessionToken&theme=${if (darkTheme) "dark" else "light"}&slide=$currentSlideIndex&scale=$zoomScale"
    }

    var lastSlideIndex by remember(sessionToken) { mutableIntStateOf(currentSlideIndex) }
    var lastTheme by remember(sessionToken) { mutableStateOf(darkTheme) }
    var lastZoom by remember(sessionToken) { mutableFloatStateOf(zoomScale) }
    var lastZoomCommandSeq by remember(sessionToken) { mutableIntStateOf(zoomCommandSeq) }
    var lastSearch by remember(sessionToken) { mutableStateOf(searchQuery) }
    var loadedOnce by remember(sessionToken) { mutableStateOf(false) }

    androidx.compose.runtime.key(sessionToken) {
        Box(modifier = modifier) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor(if (darkTheme) AndroidColor.rgb(15, 23, 42) else AndroidColor.WHITE)
                        settings.apply {
                            javaScriptEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            domStorageEnabled = false
                            // App is strictly offline (no INTERNET permission); enforce blockNetworkLoads = true
                            // while WebViewAssetLoader serves local assets & document streams via shouldInterceptRequest.
                            blockNetworkLoads = true
                            blockNetworkImage = true
                            setSupportZoom(true)
                            builtInZoomControls = true
                            displayZoomControls = false
                            useWideViewPort = true
                            // HTML viewers declare viewport width=device-width and manage fit-to-width/page scaling.
                            loadWithOverviewMode = false
                        }
                        addJavascriptInterface(
                            OfficeViewerBridge(
                                onLoadedCallback = {
                                    post {
                                        isLoading = false
                                        loadedOnce = true
                                    }
                                },
                                onErrorCallback = { msg ->
                                    diagnosticLogger?.logError(
                                        "OfficeWebView",
                                        "${payload.viewerAssetName}: $msg"
                                    )
                                    post {
                                        isLoading = false
                                        errorMessage = msg
                                    }
                                }
                            ),
                            "OfficeBridge"
                        )
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                    diagnosticLogger?.logError(
                                        "OfficeWebViewConsole",
                                        "${payload.viewerAssetName}:${consoleMessage.lineNumber()}: ${consoleMessage.message()}"
                                    )
                                }
                                return super.onConsoleMessage(consoleMessage)
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val url = request?.url ?: return blockedResponse()
                                val scheme = url.scheme?.lowercase()
                                if (scheme == "https" && url.host.equals(ASSET_HOST, ignoreCase = true)) {
                                    return assetLoader.shouldInterceptRequest(url) ?: blockedResponse()
                                }
                                if (scheme == "data" || scheme == "blob") {
                                    return super.shouldInterceptRequest(view, request)
                                }
                                return blockedResponse()
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                view?.postDelayed({
                                    if (view.isAttachedToWindow && !loadedOnce && errorMessage == null) {
                                        val msg = "Timed out initializing offline viewer for ${payload.viewerAssetName}."
                                        diagnosticLogger?.logWarn("OfficeWebView", msg)
                                        isLoading = false
                                        errorMessage = "Unable to finish rendering this document offline. Reopen the file or check Diagnostics."
                                    }
                                }, 8000L)
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    val msg = error?.description?.toString()?.takeIf { it.isNotBlank() }
                                        ?: "Unable to initialize offline viewer."
                                    diagnosticLogger?.logError("OfficeWebView", "${payload.viewerAssetName}: $msg")
                                    isLoading = false
                                    errorMessage = msg
                                }
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?
                            ) {
                                val urlPath = request?.url?.encodedPath.orEmpty()
                                if (request?.isForMainFrame == true || urlPath.startsWith("/doc/") || urlPath.endsWith(".js")) {
                                    val msg = "Offline document asset error (${errorResponse?.statusCode ?: 500}) at $urlPath."
                                    diagnosticLogger?.logError("OfficeWebView", msg)
                                    isLoading = false
                                    errorMessage = "Offline document asset error (${errorResponse?.statusCode ?: 500})."
                                }
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?
                            ): Boolean {
                                diagnosticLogger?.logError("OfficeWebView", "Renderer process gone for ${payload.viewerAssetName}")
                                isLoading = false
                                errorMessage = "Document renderer process stopped due to memory pressure. Reopen the file to retry."
                                return true
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean = true
                        }
                        loadUrl(targetUrl)
                    }
                },
                update = { webView ->
                    if (loadedOnce) {
                        if (lastSlideIndex != currentSlideIndex) {
                            lastSlideIndex = currentSlideIndex
                            if (payload.viewerAssetName == "pptx_viewer.html") {
                                webView.evaluateJavascript("window.renderSlide($currentSlideIndex);", null)
                            }
                        }
                        if (lastTheme != darkTheme) {
                            lastTheme = darkTheme
                            webView.setBackgroundColor(if (darkTheme) AndroidColor.rgb(15, 23, 42) else AndroidColor.WHITE)
                            webView.evaluateJavascript("window.setDocumentTheme($darkTheme);", null)
                        }
                        if (lastZoomCommandSeq != zoomCommandSeq && zoomCommandMode.isNotEmpty()) {
                            lastZoomCommandSeq = zoomCommandSeq
                            lastZoom = zoomScale
                            val quotedMode = JSONObject.quote(zoomCommandMode)
                            webView.evaluateJavascript("window.setZoomMode($quotedMode, $zoomScale);", null)
                        } else if (lastZoom != zoomScale) {
                            lastZoom = zoomScale
                            webView.evaluateJavascript("window.setZoomScale($zoomScale);", null)
                        }
                        if (lastSearch != searchQuery) {
                            lastSearch = searchQuery
                            when (payload.viewerAssetName) {
                                "sheet_viewer.html" -> {
                                    val quoted = JSONObject.quote(searchQuery)
                                    webView.evaluateJavascript("window.setSearchQuery($quoted);", null)
                                }
                                "docx_viewer.html" -> {
                                    if (searchQuery.isNotBlank()) {
                                        webView.findAllAsync(searchQuery)
                                    } else {
                                        webView.clearMatches()
                                    }
                                }
                            }
                        }
                    }
                },
                onRelease = { webView ->
                    webView.removeJavascriptInterface("OfficeBridge")
                    webView.destroy()
                }
            )

            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
            }

            errorMessage?.let { err ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfflineStaticHtmlWebView(
    sanitizedHtml: String,
    zoomScale: Float,
    searchQuery: String,
    modifier: Modifier = Modifier
) {
    val textZoomPercent = (100 * zoomScale).toInt().coerceIn(50, 350)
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
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val scheme = request?.url?.scheme?.lowercase()
                        return if (scheme == "about" || scheme == "data") {
                            super.shouldInterceptRequest(view, request)
                        } else {
                            blockedResponse()
                        }
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean = true
                }
                loadDataWithBaseURL("about:blank", sanitizedHtml, "text/html", "UTF-8", null)
                lastLoadedHtml = sanitizedHtml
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
                }
            }
        },
        onRelease = { webView ->
            webView.destroy()
        }
    )
}

private fun blockedResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", 403, "Offline Policy Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

@Composable
private fun SpeakerNotesPanel(
    slideIndex: Int,
    fontSizeSp: Int,
    result: SpeakerNotesResult?,
    isLoading: Boolean,
    onAdjustFontSize: (Int) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier.testTag("speaker_notes_panel")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Speaker Notes • Slide ${slideIndex + 1}",
                    style = MaterialTheme.typography.titleSmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onAdjustFontSize(-2) }) { Text("A-") }
                    TextButton(onClick = { onAdjustFontSize(2) }) { Text("A+") }
                    if (result is SpeakerNotesResult.Available) {
                        IconButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(result.plainText))
                                onMessage("Copied speaker notes")
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy speaker notes")
                        }
                    }
                }
            }
            HorizontalDivider()

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                when {
                    isLoading -> {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        }
                    }
                    result is SpeakerNotesResult.Available -> {
                        val layoutDir = if (result.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                        CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
                            SelectionContainer {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    result.paragraphs.forEach { para ->
                                        val paraDir = if (para.isRtl) LayoutDirection.Rtl else layoutDir
                                        CompositionLocalProvider(LocalLayoutDirection provides paraDir) {
                                            val styled = buildAnnotatedString {
                                                if (para.isBullet) {
                                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                                                        append(para.bulletPrefix)
                                                    }
                                                }
                                                para.runs.forEach { run ->
                                                    withStyle(
                                                        SpanStyle(
                                                            fontWeight = if (run.isBold) FontWeight.Bold else FontWeight.Normal,
                                                            fontStyle = if (run.isItalic) FontStyle.Italic else FontStyle.Normal
                                                        )
                                                    ) {
                                                        append(run.text)
                                                    }
                                                }
                                            }
                                            Text(
                                                text = styled,
                                                fontSize = fontSizeSp.sp,
                                                lineHeight = (fontSizeSp * 1.45f).sp,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    result is SpeakerNotesResult.Empty || result == null -> {
                        Text(
                            text = "No speaker notes for this slide",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("speaker_notes_empty_text")
                        )
                    }
                    result is SpeakerNotesResult.Unsupported -> {
                        Text(
                            text = result.reason,
                            style = MaterialTheme.typography.bodyMedium,
                            color = BadgePptOrange
                        )
                    }
                    result is SpeakerNotesResult.Error -> {
                        Text(
                            text = result.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}
