package com.example.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.logging.DiagnosticEntry
import com.example.core.logging.DiagnosticLevel
import com.example.core.model.DocumentFormat
import com.example.core.model.SupportLevel
import com.example.core.rendering.RendererStatusSummary
import com.example.ui.theme.BadgeExcelGreen
import com.example.ui.theme.BadgePdfRed
import com.example.ui.theme.BadgePptOrange
import com.example.ui.theme.BadgeWordBlue

@Composable
fun SupportedFormatsDialog(
    officeEngineAvailable: Boolean,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.large,
        title = { Text("Supported Formats & Status") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(DocumentFormat.entries.filter { it != DocumentFormat.UNSUPPORTED }) { fmt ->
                    val status = when (fmt) {
                        DocumentFormat.DOC, DocumentFormat.PPT,
                        DocumentFormat.ODT, DocumentFormat.ODP, DocumentFormat.RTF ->
                            if (officeEngineAvailable) SupportLevel.TESTED else SupportLevel.PARTIAL
                        else -> SupportLevel.TESTED
                    }
                    val note = when {
                        officeEngineAvailable -> "Offline native viewer"
                        fmt == DocumentFormat.DOCX -> "Offline viewer (docx-preview in sandboxed WebView)"
                        fmt in setOf(DocumentFormat.XLS, DocumentFormat.XLSX, DocumentFormat.ODS) ->
                            "Offline sheet viewer (SheetJS in sandboxed WebView)"
                        fmt == DocumentFormat.PPTX -> "Offline slide canvas (pptxtojson) + streaming XML speaker notes"
                        fmt == DocumentFormat.ODP -> "Structured ODF slide view + streaming XML speaker notes"
                        fmt in setOf(DocumentFormat.ODT, DocumentFormat.RTF) ->
                            "Structured offline HTML view (complex floating layouts simplified)"
                        fmt == DocumentFormat.DOC -> "Structured Word 97–2003 text & tables (drawings simplified)"
                        fmt == DocumentFormat.PPT -> "Structured PowerPoint 97–2003 slides & notes (vector shapes simplified)"
                        else -> "Offline native viewer"
                    }
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${fmt.displayName} (${fmt.extensions.joinToString(", ") { ".$it" }})",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            StatusPill(status)
                        }
                        Text(
                            text = note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun RendererStatusDialog(
    statuses: List<RendererStatusSummary>,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.large,
        title = { Text("Installed Renderers") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(statuses) { item ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f)
                            )
                            StatusPill(item.supportLevel)
                        }
                        Text(item.description, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = item.details,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun OpenSourceNoticesDialog(onDismiss: () -> Unit) {
    val notices = listOf(
        "AndroidX Jetpack (Compose, Room, Navigation, DataStore, DocumentFile, WebKit)" to "Apache License 2.0",
        "Kotlin Standard Library, Coroutines & Serialization" to "Apache License 2.0",
        "Sora Editor & language-textmate (0.23.6)" to "LGPL-2.1 / MIT (TM4E EPL-2.0)",
        "CommonMark Java + GFM Tables & Strikethrough (0.24.0)" to "BSD-2-Clause",
        "jsoup HTML Parser & Sanitizer (1.19.1)" to "MIT License",
        "Apache Commons CSV (1.13.0)" to "Apache License 2.0",
        "Readium Kotlin Toolkit (3.1.2)" to "BSD-3-Clause",
        "docx-preview (0.4.1)" to "Apache License 2.0",
        "SheetJS Community Edition (xlsx 0.18.5)" to "Apache License 2.0",
        "pptxtojson (3.0.2)" to "MIT License",
        "JSZip (3.10.2)" to "MIT OR GPL-3.0-or-later",
        "LibreOfficeKit Android Bridge (optional native module)" to "MPL-2.0 (see THIRD_PARTY_NOTICES.md)"
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.large,
        title = { Text("Open-Source Licenses") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(notices) { (lib, lic) ->
                    Column {
                        Text(lib, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(lic, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(4.dp))
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun ConfirmationDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.large,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            Button(onClick = {
                onConfirm()
                onDismiss()
            }) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun DiagnosticsDialog(
    entries: List<DiagnosticEntry>,
    usageLabel: String,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.large,
        title = { Text("Diagnostics Logs") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "$usageLabel • ${entries.size} unique entries",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onCopy,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                    ) { Text("Copy") }
                    OutlinedButton(
                        onClick = onExport,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                    ) { Text("Export") }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onShare,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                    ) { Text("Share") }
                    OutlinedButton(
                        onClick = onClear,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                    ) { Text("Clear") }
                }
                HorizontalDivider()
                if (entries.isEmpty()) {
                    Text(
                        text = "No warnings, errors, or crashes recorded.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(entries, key = { it.key }) { entry ->
                            val badgeColor = when (entry.level) {
                                DiagnosticLevel.CRASH -> BadgePdfRed
                                DiagnosticLevel.ERROR -> BadgePptOrange
                                DiagnosticLevel.WARN -> BadgeWordBlue
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${entry.level.name} • ${entry.tag}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = badgeColor,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "×${entry.count}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = entry.message,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = "Last: ${entry.lastSeenIso}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (!entry.stackTrace.isNullOrBlank()) {
                                    Text(
                                        text = entry.stackTrace.lineSequence().take(4).joinToString("\n"),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun StatusPill(level: SupportLevel) {
    val color = when (level) {
        SupportLevel.TESTED -> BadgeExcelGreen
        SupportLevel.PARTIAL -> BadgeWordBlue
        SupportLevel.BLOCKED -> BadgePptOrange
        SupportLevel.UNSUPPORTED -> BadgePdfRed
    }
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = MaterialTheme.shapes.small
    ) {
        Text(
            text = level.label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
