package com.example.features.viewer

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.filled.Toc
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import com.example.core.model.ThemeMode
import com.example.core.rendering.EpubDocumentSession
import kotlinx.coroutines.launch
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url

@OptIn(ExperimentalMaterial3Api::class, ExperimentalReadiumApi::class)
@Composable
fun EpubViewerContent(
    session: EpubDocumentSession,
    themeMode: ThemeMode,
    fontScaleMultiplier: Float,
    zoomFactor: Float = 1f,
    onZoomChanged: (Float) -> Unit = {},
    onLocatorChanged: (String) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (session.isDrmProtected) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "This EPUB appears to use DRM protection. Only DRM-free EPUB files are supported.",
                style = MaterialTheme.typography.bodyLarge
            )
        }
        return
    }

    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val coroutineScope = rememberCoroutineScope()
    val limits = ZoomLimits.EPUB

    val initialScale = (if (zoomFactor != 1f) zoomFactor else fontScaleMultiplier)
        .toDouble()
        .coerceIn(limits.minScale.toDouble(), limits.maxScale.toDouble())

    var fontScale by rememberSaveable { mutableDoubleStateOf(initialScale) }
    var showTocSheet by remember { mutableStateOf(false) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }
    var progressLabel by rememberSaveable { mutableStateOf("Reading EPUB") }
    var navigatorRef by remember { mutableStateOf<EpubNavigatorFragment?>(null) }

    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val containerId = rememberSaveable { View.generateViewId() }
    val fragmentTag = remember(session) { "epub_nav_${session.source.uriString.hashCode()}" }

    fun updateScale(next: Double) {
        val clamped = next.coerceIn(limits.minScale.toDouble(), limits.maxScale.toDouble())
        fontScale = clamped
        onZoomChanged(clamped.toFloat())
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Sub-toolbar strictly OUTSIDE FragmentContainerView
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                coroutineScope.launch { navigatorRef?.goBackward(animated = true) }
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = "Previous chapter/page")
                        }
                        Text(
                            text = progressLabel,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false
                        )
                        IconButton(
                            onClick = {
                                coroutineScope.launch { navigatorRef?.goForward(animated = true) }
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = "Next chapter/page")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ZoomControlsBar(
                            scale = fontScale.toFloat(),
                            limits = limits,
                            onZoomOut = { updateScale(fontScale - limits.step.toDouble()) },
                            onZoomIn = { updateScale(fontScale + limits.step.toDouble()) },
                            onReset = { updateScale(1.0) }
                        )
                        if (session.tableOfContents.isNotEmpty()) {
                            IconButton(
                                onClick = { showTocSheet = true },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Toc, contentDescription = "Table of contents")
                            }
                        }
                    }
                }
            }
        }

        if (activity == null) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("EPUB host requires FragmentActivity")
            }
        } else {
            val prefs = remember(isDark, fontScale) {
                EpubPreferences(
                    theme = if (isDark) Theme.DARK else Theme.LIGHT,
                    fontSize = fontScale
                )
            }

            LaunchedEffect(prefs, navigatorRef) {
                navigatorRef?.submitPreferences(prefs)
            }

            AndroidView(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                factory = { ctx ->
                    FragmentContainerView(ctx).apply { id = containerId }
                },
                update = { container ->
                    val fm = activity.supportFragmentManager
                    if (activity.isDestroyed || activity.isFinishing || fm.isDestroyed) return@AndroidView
                    val existing = fm.findFragmentByTag(fragmentTag) as? EpubNavigatorFragment
                    if ((existing == null || existing.id != container.id) && !fm.isStateSaved) {
                        val listener = object : EpubNavigatorFragment.Listener {
                            override fun onExternalLinkActivated(url: AbsoluteUrl) {
                                pendingExternalUrl = url.toString()
                            }
                        }
                        val factory = EpubNavigatorFactory(session.publication).createFragmentFactory(
                            initialLocator = session.initialLocator,
                            initialPreferences = prefs,
                            listener = listener
                        )
                        val fragment = factory.instantiate(activity.classLoader, EpubNavigatorFragment::class.java.name) as EpubNavigatorFragment
                        runCatching {
                            fm.beginTransaction()
                                .apply { if (existing != null) remove(existing) }
                                .replace(container.id, fragment, fragmentTag)
                                .commitNowAllowingStateLoss()
                            if (navigatorRef !== fragment) {
                                navigatorRef = fragment
                            }
                        }
                    } else if (existing != null && navigatorRef !== existing) {
                        navigatorRef = existing
                    }
                }
            )

            LaunchedEffect(navigatorRef) {
                val nav = navigatorRef ?: return@LaunchedEffect
                nav.currentLocator.collect { locator ->
                    val pct = locator.locations.totalProgression?.let { "${(it * 100).toInt()}%" } ?: ""
                    val title = locator.title?.take(24) ?: ""
                    progressLabel = listOf(title, pct).filter { it.isNotEmpty() }.joinToString(" • ").ifEmpty { "Reading EPUB" }
                    onLocatorChanged(locator.toJSON().toString())
                }
            }

            DisposableEffect(fragmentTag, activity) {
                onDispose {
                    val fm = activity.supportFragmentManager
                    if (!fm.isDestroyed && !fm.isStateSaved && !activity.isDestroyed) {
                        val frag = fm.findFragmentByTag(fragmentTag)
                        if (frag != null) {
                            runCatching {
                                fm.beginTransaction().remove(frag).commitNowAllowingStateLoss()
                            }
                        }
                    }
                    navigatorRef = null
                }
            }
        }
    }

    if (showTocSheet) {
        ModalBottomSheet(onDismissRequest = { showTocSheet = false }) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Table of Contents", style = MaterialTheme.typography.titleMedium)
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(session.tableOfContents) { item ->
                        Text(
                            text = "${"  ".repeat((item.level - 1).coerceAtLeast(0))}${item.title}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val targetUrl = Url(item.targetId)
                                    val matchingLink = session.publication.readingOrder.firstOrNull {
                                        it.href.toString() == item.targetId
                                    } ?: targetUrl?.let { Link(href = it) }
                                    if (matchingLink != null) {
                                        navigatorRef?.go(matchingLink, animated = true)
                                    }
                                    showTocSheet = false
                                }
                                .padding(vertical = 8.dp)
                        )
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
            text = { Text("Open this link from the e-book in your external browser?\n\n$url") },
            confirmButton = {
                Button(onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        onMessage("No browser available")
                    }
                    pendingExternalUrl = null
                }) { Text("Open") }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalUrl = null }) { Text("Cancel") }
            }
        )
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
