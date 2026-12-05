package com.example.renderers.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.ReadingPosition
import com.example.core.model.RendererCapabilities
import com.example.core.model.UserPreferences
import com.example.core.rendering.DocumentRenderer
import com.example.core.rendering.DocumentSession
import com.example.core.rendering.PageSearchMatch
import com.example.core.rendering.PagedDocumentSession
import com.example.core.storage.RenderMemoryCache
import com.example.core.storage.TempCacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

class PdfDocumentRenderer(
    private val context: Context,
    private val tempCacheManager: TempCacheManager,
    private val renderMemoryCache: RenderMemoryCache
) : DocumentRenderer {
    override val rendererId: String = "pdf"
    override val displayName: String = "PDF Renderer"
    override val supportedFormats: Set<DocumentFormat> = setOf(DocumentFormat.PDF)

    override suspend fun openSession(
        source: DocumentSource,
        format: DocumentFormat,
        detectionReason: String,
        initialPosition: ReadingPosition,
        preferences: UserPreferences
    ): DocumentSession = withContext(Dispatchers.IO) {
        val uri = Uri.parse(source.uriString)
        var tempFile: File? = null
        var pfd: ParcelFileDescriptor? = null

        val directPfd = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (_: Exception) {
            null
        }

        val renderer = try {
            if (directPfd != null) {
                pfd = directPfd
                PdfRenderer(directPfd)
            } else {
                throw IOException("Direct descriptor unavailable")
            }
        } catch (_: Exception) {
            runCatching { directPfd?.close() }
            pfd = null
            tempFile = tempCacheManager.copyUriToPrivateTempFile(uri, "pdf", source.sizeBytes)
            val filePfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd = filePfd
            try {
                PdfRenderer(filePfd)
            } catch (e: Exception) {
                runCatching { filePfd.close() }
                tempCacheManager.releaseFile(tempFile)
                throw IOException("Unable to open PDF (corrupted or password-protected): ${e.message}", e)
            }
        }

        val api35Plus = Build.VERSION.SDK_INT >= 35
        PdfSessionImpl(
            source = source,
            format = format,
            detectionReason = detectionReason,
            pdfRenderer = renderer,
            parcelFileDescriptor = pfd!!,
            tempFile = tempFile,
            tempCacheManager = tempCacheManager,
            memoryCache = renderMemoryCache,
            thumbnailScale = preferences.thumbnailQuality.scaleFactor,
            api35Plus = api35Plus
        )
    }
}

private class PdfSessionImpl(
    override val source: DocumentSource,
    override val format: DocumentFormat,
    detectionReason: String,
    private val pdfRenderer: PdfRenderer,
    private val parcelFileDescriptor: ParcelFileDescriptor,
    private val tempFile: File?,
    private val tempCacheManager: TempCacheManager,
    private val memoryCache: RenderMemoryCache,
    private val thumbnailScale: Float,
    private val api35Plus: Boolean
) : PagedDocumentSession {
    private val mutex = Mutex()
    @Volatile
    private var isClosed = false
    @Volatile
    private var resourcesReleased = false

    override val pageCount: Int = pdfRenderer.pageCount
    override val supportsNativeSearch: Boolean = api35Plus
    override val supportsNativeTextCopy: Boolean = api35Plus

    override val capabilities: RendererCapabilities = RendererCapabilities(
        supportsPageNavigation = pageCount > 0,
        supportsContinuousScroll = pageCount > 0,
        supportsZoom = true,
        supportsSearch = api35Plus && pageCount > 0,
        supportsTextSelection = api35Plus && pageCount > 0,
        supportsThumbnails = pageCount > 0,
        supportsPrint = true
    )

    override val metadata: DocumentMetadataInfo = DocumentMetadataInfo(
        displayName = source.displayName,
        uriString = source.uriString,
        format = format,
        detectedMimeType = "application/pdf",
        detectionReason = detectionReason,
        sizeBytes = source.sizeBytes,
        pageCount = pageCount,
        extraDetails = buildMap {
            put("Renderer", "Android PdfRenderer")
            put("Pages", pageCount.toString())
            put(
                "Text Search & Copy",
                if (api35Plus) "Supported (Android 15+ API)" else "Unavailable on Android < 15 (API 35 required)"
            )
            if (tempFile != null) {
                put("Source Access", "Bounded private temporary seekable copy")
            } else {
                put("Source Access", "Direct seekable file descriptor")
            }
        }
    )

    override suspend fun renderPage(pageIndex: Int, targetWidthPx: Int, zoomFactor: Float): Bitmap? {
        if (isClosed || pageIndex !in 0 until pageCount) return null
        val clampedZoom = zoomFactor.coerceIn(0.5f, 3.0f)
        val widthBucket = ((targetWidthPx * clampedZoom).toInt().coerceIn(240, 2400) / 120) * 120
        val cacheKey = "${source.uriString}:p$pageIndex:w$widthBucket"
        memoryCache.get(cacheKey)?.let { return it }

        return withContext(Dispatchers.Default) {
            try {
                coroutineContext.ensureActive()
                mutex.withLock {
                    if (isClosed || resourcesReleased) return@withLock null
                    coroutineContext.ensureActive()
                    memoryCache.get(cacheKey)?.let { return@withLock it }
                    runCatching {
                        pdfRenderer.openPage(pageIndex).use { page ->
                            val safeWidth = widthBucket.coerceAtLeast(1)
                            val ratio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                            val targetHeight = (safeWidth * ratio).toInt().coerceIn(1, 3600)
                            val bitmap = Bitmap.createBitmap(safeWidth, targetHeight, Bitmap.Config.ARGB_8888)
                            Canvas(bitmap).drawColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            memoryCache.put(cacheKey, bitmap)
                            bitmap
                        }
                    }.getOrNull()
                }
            } finally {
                tryFinalizeDeferredClose()
            }
        }
    }

    override suspend fun renderThumbnail(pageIndex: Int, targetWidthPx: Int): Bitmap? {
        if (isClosed || pageIndex !in 0 until pageCount) return null
        val thumbWidth = (targetWidthPx * thumbnailScale).toInt().coerceIn(96, 320)
        val cacheKey = "${source.uriString}:thumb:$pageIndex:w$thumbWidth"
        memoryCache.get(cacheKey)?.let { return it }

        return withContext(Dispatchers.Default) {
            try {
                coroutineContext.ensureActive()
                mutex.withLock {
                    if (isClosed || resourcesReleased) return@withLock null
                    coroutineContext.ensureActive()
                    memoryCache.get(cacheKey)?.let { return@withLock it }
                    runCatching {
                        pdfRenderer.openPage(pageIndex).use { page ->
                            val ratio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                            val thumbHeight = (thumbWidth * ratio).toInt().coerceIn(96, 480)
                            val bitmap = Bitmap.createBitmap(thumbWidth, thumbHeight, Bitmap.Config.RGB_565)
                            Canvas(bitmap).drawColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            memoryCache.put(cacheKey, bitmap)
                            bitmap
                        }
                    }.getOrNull()
                }
            } finally {
                tryFinalizeDeferredClose()
            }
        }
    }

    override suspend fun searchText(query: String): List<PageSearchMatch> {
        if (isClosed || !api35Plus || query.isBlank()) return emptyList()
        return withContext(Dispatchers.Default) {
            try {
                val results = mutableListOf<PageSearchMatch>()
                val limitPages = pageCount.coerceAtMost(500)
                for (index in 0 until limitPages) {
                    if (isClosed) break
                    coroutineContext.ensureActive()
                    val matchCount = mutex.withLock {
                        if (isClosed || resourcesReleased) {
                            -1
                        } else if (Build.VERSION.SDK_INT >= 35) {
                            runCatching {
                                pdfRenderer.openPage(index).use { page ->
                                    page.searchText(query).size
                                }
                            }.getOrDefault(0)
                        } else {
                            0
                        }
                    }
                    if (matchCount < 0) break
                    if (matchCount > 0) {
                        results.add(
                            PageSearchMatch(
                                pageIndex = index,
                                matchCountOnPage = matchCount,
                                preview = "Page ${index + 1}: $matchCount match(es)"
                            )
                        )
                    }
                }
                results
            } finally {
                tryFinalizeDeferredClose()
            }
        }
    }

    override suspend fun extractPageText(pageIndex: Int): String? {
        if (isClosed || !api35Plus || pageIndex !in 0 until pageCount) return null
        return withContext(Dispatchers.Default) {
            try {
                mutex.withLock {
                    if (isClosed || resourcesReleased) return@withLock null
                    if (Build.VERSION.SDK_INT >= 35) {
                        runCatching {
                            pdfRenderer.openPage(pageIndex).use { page ->
                                page.getTextContents().joinToString("\n") { it.text }.takeIf { it.isNotBlank() }
                            }
                        }.getOrNull()
                    } else {
                        null
                    }
                }
            } finally {
                tryFinalizeDeferredClose()
            }
        }
    }

    override fun close() {
        isClosed = true
        tryFinalizeDeferredClose()
    }

    private fun tryFinalizeDeferredClose() {
        if (!isClosed || resourcesReleased) return
        if (mutex.tryLock()) {
            try {
                if (!resourcesReleased) {
                    resourcesReleased = true
                    runCatching { pdfRenderer.close() }
                    runCatching { parcelFileDescriptor.close() }
                    tempCacheManager.releaseFile(tempFile)
                }
            } finally {
                mutex.unlock()
            }
        }
    }
}
