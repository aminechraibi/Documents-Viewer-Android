package com.example.features.viewer

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.WidthFull
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ZoomMode {
    FIT_WIDTH,
    FIT_PAGE,
    CUSTOM
}

data class ZoomLimits(
    val minScale: Float,
    val maxScale: Float,
    val doubleTapScale: Float,
    val step: Float,
    val defaultScale: Float = 1f
) {
    companion object {
        val PDF = ZoomLimits(minScale = 0.5f, maxScale = 5.0f, doubleTapScale = 2.25f, step = 0.25f)
        val OFFICE_DOC = ZoomLimits(minScale = 0.5f, maxScale = 4.0f, doubleTapScale = 2.0f, step = 0.25f)
        val OFFICE_SLIDES = ZoomLimits(minScale = 0.5f, maxScale = 4.5f, doubleTapScale = 2.0f, step = 0.25f)
        val OFFICE_SHEET = ZoomLimits(minScale = 0.5f, maxScale = 3.5f, doubleTapScale = 1.75f, step = 0.25f)
        val MARKUP = ZoomLimits(minScale = 0.6f, maxScale = 3.5f, doubleTapScale = 1.75f, step = 0.2f)
        val DATA_TABLE = ZoomLimits(minScale = 0.5f, maxScale = 3.0f, doubleTapScale = 1.75f, step = 0.2f)
        val TEXT_CODE = ZoomLimits(minScale = 0.7f, maxScale = 2.5f, doubleTapScale = 1.5f, step = 0.15f)
        val EPUB = ZoomLimits(minScale = 0.75f, maxScale = 2.5f, doubleTapScale = 1.0f, step = 0.15f)
    }
}

data class ZoomTransformResult(
    val scale: Float,
    val pan: Offset
)

object ZoomMath {

    fun clampScale(scale: Float, limits: ZoomLimits): Float {
        if (!scale.isFinite()) return limits.defaultScale
        return scale.coerceIn(limits.minScale, limits.maxScale)
    }

    /**
     * Computes scale needed so the full page width fits inside the viewport width.
     */
    fun computeFitToWidthScale(
        viewportWidth: Float,
        contentWidth: Float,
        limits: ZoomLimits
    ): Float {
        if (viewportWidth <= 0f || contentWidth <= 0f) return limits.defaultScale
        return clampScale(viewportWidth / contentWidth, limits)
    }

    /**
     * Computes scale needed so the entire page fits inside the viewport without clipping.
     * Expressed relative to a page whose base layout fills [viewportWidth] (scale = 1.0f == fit-width).
     */
    fun computeFitToPageRelativeScale(
        viewportWidth: Float,
        viewportHeight: Float,
        pageAspectRatio: Float,
        limits: ZoomLimits
    ): Float {
        if (viewportWidth <= 0f || viewportHeight <= 0f || pageAspectRatio <= 0f) {
            return limits.defaultScale
        }
        val fitWidthHeight = viewportWidth / pageAspectRatio
        val relative = if (fitWidthHeight > viewportHeight) {
            viewportHeight / fitWidthHeight
        } else {
            1f
        }
        return clampScale(relative, limits)
    }

    /**
     * Clamps translation so content edges never drift past the viewport edges while ensuring
     * all zoomed content remains reachable.
     */
    fun clampPan(
        pan: Offset,
        scale: Float,
        viewportSize: IntSize,
        contentBaseSize: IntSize = viewportSize,
        allowVerticalPan: Boolean = true
    ): Offset {
        if (viewportSize.width <= 0 || viewportSize.height <= 0 || scale <= 1.001f) {
            return Offset.Zero
        }
        val scaledWidth = contentBaseSize.width * scale
        val scaledHeight = contentBaseSize.height * scale
        val maxPanX = ((scaledWidth - viewportSize.width) / 2f).coerceAtLeast(0f)
        val maxPanY = if (allowVerticalPan) {
            ((scaledHeight - viewportSize.height) / 2f).coerceAtLeast(0f)
        } else {
            0f
        }
        return Offset(
            x = if (maxPanX <= 0f) 0f else pan.x.coerceIn(-maxPanX, maxPanX),
            y = if (maxPanY <= 0f) 0f else pan.y.coerceIn(-maxPanY, maxPanY)
        )
    }

    /**
     * Applies a zoom & pan delta anchored at [centroid] in viewport coordinates, assuming
     * graphicsLayer transform origin is Center (0.5f, 0.5f).
     */
    fun applyFocalZoom(
        currentScale: Float,
        currentPan: Offset,
        zoomChange: Float,
        panChange: Offset,
        centroid: Offset,
        viewportSize: IntSize,
        limits: ZoomLimits,
        contentBaseSize: IntSize = viewportSize,
        allowVerticalPan: Boolean = true
    ): ZoomTransformResult {
        val safeCurrentScale = clampScale(currentScale, limits).coerceAtLeast(0.01f)
        val safeZoomChange = if (zoomChange.isFinite() && zoomChange > 0f) zoomChange else 1f
        val nextScale = clampScale(safeCurrentScale * safeZoomChange, limits)
        val ratio = nextScale / safeCurrentScale

        val center = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
        val deltaFromCenter = centroid - center
        val focalPan = Offset(
            x = currentPan.x * ratio + deltaFromCenter.x * (1f - ratio) + panChange.x,
            y = if (allowVerticalPan) {
                currentPan.y * ratio + deltaFromCenter.y * (1f - ratio) + panChange.y
            } else {
                0f
            }
        )
        val clampedPan = clampPan(
            pan = focalPan,
            scale = nextScale,
            viewportSize = viewportSize,
            contentBaseSize = contentBaseSize,
            allowVerticalPan = allowVerticalPan
        )
        return ZoomTransformResult(scale = nextScale, pan = clampedPan)
    }

    /**
     * Toggles between fit/default zoom and [ZoomLimits.doubleTapScale], keeping the tap point anchored.
     */
    fun computeDoubleTapZoom(
        currentScale: Float,
        currentPan: Offset,
        tapOffset: Offset,
        viewportSize: IntSize,
        limits: ZoomLimits,
        baseFitScale: Float = limits.defaultScale,
        contentBaseSize: IntSize = viewportSize,
        allowVerticalPan: Boolean = true
    ): ZoomTransformResult {
        val resetThreshold = baseFitScale + 0.15f
        return if (currentScale > resetThreshold) {
            ZoomTransformResult(
                scale = clampScale(baseFitScale, limits),
                pan = Offset.Zero
            )
        } else {
            val targetScale = clampScale(limits.doubleTapScale, limits)
            val zoomFactor = targetScale / currentScale.coerceAtLeast(0.01f)
            applyFocalZoom(
                currentScale = currentScale,
                currentPan = currentPan,
                zoomChange = zoomFactor,
                panChange = Offset.Zero,
                centroid = tapOffset,
                viewportSize = viewportSize,
                limits = limits,
                contentBaseSize = contentBaseSize,
                allowVerticalPan = allowVerticalPan
            )
        }
    }

    fun formatPercent(scale: Float): String = "${(scale * 100f).roundToInt()}%"
}

/**
 * Shared compact zoom toolbar cluster designed to live strictly OUTSIDE the zoomable content.
 */
@Composable
fun ZoomControlsBar(
    scale: Float,
    limits: ZoomLimits,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onReset: () -> Unit,
    onFitWidth: (() -> Unit)? = null,
    onFitPage: (() -> Unit)? = null,
    activeMode: ZoomMode? = null,
    showPercentage: Boolean = true,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        IconButton(
            onClick = onZoomOut,
            enabled = scale > limits.minScale + 0.01f,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("zoom_out_button")
        ) {
            Icon(
                imageVector = Icons.Filled.ZoomOut,
                contentDescription = "Zoom out",
                modifier = Modifier.size(20.dp)
            )
        }

        if (showPercentage) {
            Surface(
                onClick = onReset,
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("zoom_reset_button")
                    .semantics { contentDescription = "Reset zoom (${ZoomMath.formatPercent(scale)})" }
            ) {
                Text(
                    text = ZoomMath.formatPercent(scale),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        } else {
            IconButton(
                onClick = onReset,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("zoom_reset_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.RestartAlt,
                    contentDescription = "Reset zoom",
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        IconButton(
            onClick = onZoomIn,
            enabled = scale < limits.maxScale - 0.01f,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("zoom_in_button")
        ) {
            Icon(
                imageVector = Icons.Filled.ZoomIn,
                contentDescription = "Zoom in",
                modifier = Modifier.size(20.dp)
            )
        }

        if (onFitWidth != null) {
            IconButton(
                onClick = onFitWidth,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("zoom_fit_width_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.WidthFull,
                    contentDescription = "Fit to width",
                    tint = if (activeMode == ZoomMode.FIT_WIDTH) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (onFitPage != null) {
            IconButton(
                onClick = onFitPage,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("zoom_fit_page_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.FitScreen,
                    contentDescription = "Fit to page",
                    tint = if (activeMode == ZoomMode.FIT_PAGE) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Shared pinch-to-zoom, focal-point pan, double-tap zoom, and optional swipe-to-turn-page
 * gesture modifier that avoids conflicts between pinch, pan, scroll, and page swipe.
 */
fun Modifier.focalZoomAndPan(
    scaleProvider: () -> Float,
    panProvider: () -> Offset,
    limits: ZoomLimits,
    allowVerticalPan: Boolean,
    contentBaseSizeProvider: (IntSize) -> IntSize = { it },
    baseFitScaleProvider: () -> Float = { limits.defaultScale },
    onTransformChange: (scale: Float, pan: Offset) -> Unit,
    onTransformSettled: (scale: Float, pan: Offset) -> Unit = { _, _ -> },
    onSwipePrev: (() -> Unit)? = null,
    onSwipeNext: (() -> Unit)? = null,
    enableDoubleTap: Boolean = true
): Modifier = this
    .let { mod ->
        if (!enableDoubleTap) mod else mod.pointerInput(limits, allowVerticalPan) {
            detectTapGestures(
                onDoubleTap = { tapOffset ->
                    val next = ZoomMath.computeDoubleTapZoom(
                        currentScale = scaleProvider(),
                        currentPan = panProvider(),
                        tapOffset = tapOffset,
                        viewportSize = size,
                        limits = limits,
                        baseFitScale = baseFitScaleProvider(),
                        contentBaseSize = contentBaseSizeProvider(size),
                        allowVerticalPan = allowVerticalPan
                    )
                    onTransformChange(next.scale, next.pan)
                    onTransformSettled(next.scale, next.pan)
                }
            )
        }
    }
    .pointerInput(limits, allowVerticalPan, onSwipePrev != null, onSwipeNext != null) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var didPinchOrPan = false
            var totalUnzoomedDragX = 0f
            var totalUnzoomedDragY = 0f
            val swipeThresholdPx = (size.width * 0.16f).coerceIn(72f, 180f)

            do {
                val event = awaitPointerEvent()
                val pressedCount = event.changes.count { it.pressed }
                val currentScale = scaleProvider()
                val currentPan = panProvider()

                if (pressedCount >= 2) {
                    val zoomChange = event.calculateZoom()
                    val panChange = event.calculatePan()
                    val centroid = event.calculateCentroid(useCurrent = true)
                    if (centroid != Offset.Unspecified && (abs(zoomChange - 1f) > 0.002f || panChange != Offset.Zero)) {
                        val next = ZoomMath.applyFocalZoom(
                            currentScale = currentScale,
                            currentPan = currentPan,
                            zoomChange = zoomChange,
                            panChange = panChange,
                            centroid = centroid,
                            viewportSize = size,
                            limits = limits,
                            contentBaseSize = contentBaseSizeProvider(size),
                            allowVerticalPan = allowVerticalPan
                        )
                        onTransformChange(next.scale, next.pan)
                        didPinchOrPan = true
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } else if (pressedCount == 1) {
                    val panChange = event.calculatePan()
                    if (currentScale > 1.02f) {
                        val shouldConsume = allowVerticalPan || abs(panChange.x) > abs(panChange.y)
                        if (shouldConsume && panChange != Offset.Zero) {
                            val nextPan = ZoomMath.clampPan(
                                pan = Offset(
                                    x = currentPan.x + panChange.x,
                                    y = if (allowVerticalPan) currentPan.y + panChange.y else 0f
                                ),
                                scale = currentScale,
                                viewportSize = size,
                                contentBaseSize = contentBaseSizeProvider(size),
                                allowVerticalPan = allowVerticalPan
                            )
                            if (nextPan != currentPan) {
                                onTransformChange(currentScale, nextPan)
                                didPinchOrPan = true
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } else if (onSwipePrev != null || onSwipeNext != null) {
                        totalUnzoomedDragX += panChange.x
                        totalUnzoomedDragY += panChange.y
                    }
                }
            } while (event.changes.any { it.pressed })

            if (didPinchOrPan) {
                onTransformSettled(scaleProvider(), panProvider())
            } else if ((onSwipePrev != null || onSwipeNext != null) && scaleProvider() <= 1.02f) {
                if (abs(totalUnzoomedDragX) > swipeThresholdPx && abs(totalUnzoomedDragX) > abs(totalUnzoomedDragY) * 1.5f) {
                    if (totalUnzoomedDragX > 0f) {
                        onSwipePrev?.invoke()
                    } else {
                        onSwipeNext?.invoke()
                    }
                }
            }
        }
    }
