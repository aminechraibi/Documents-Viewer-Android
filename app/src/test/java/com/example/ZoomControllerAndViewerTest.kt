package com.example

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntSize
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.RendererCapabilities
import com.example.core.rendering.CsvDocumentSession
import com.example.core.rendering.CsvSearchMatch
import com.example.core.rendering.OfficeDocumentSession
import com.example.core.rendering.OfficeEngineStatus
import com.example.core.rendering.OfficeRenderPayload
import com.example.core.rendering.PageSearchMatch
import com.example.core.rendering.PagedDocumentSession
import com.example.core.rendering.SpeakerNotesProvider
import com.example.core.rendering.SpeakerNotesResult
import com.example.features.viewer.CsvViewerContent
import com.example.features.viewer.OfficeViewerContent
import com.example.features.viewer.PdfViewerContent
import com.example.features.viewer.ZoomControlsBar
import com.example.features.viewer.ZoomLimits
import com.example.features.viewer.ZoomMath
import com.example.features.viewer.ZoomMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ZoomControllerAndViewerTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `clampScale enforces min max and sanitizes non-finite values`() {
        val limits = ZoomLimits.PDF
        assertEquals(limits.minScale, ZoomMath.clampScale(0.1f, limits), 0.001f)
        assertEquals(limits.maxScale, ZoomMath.clampScale(12f, limits), 0.001f)
        assertEquals(limits.defaultScale, ZoomMath.clampScale(Float.NaN, limits), 0.001f)
        assertEquals(limits.defaultScale, ZoomMath.clampScale(Float.POSITIVE_INFINITY, limits), 0.001f)
        assertEquals(2.5f, ZoomMath.clampScale(2.5f, limits), 0.001f)
    }

    @Test
    fun `computeFitToWidthScale and computeFitToPageRelativeScale handle portrait and landscape`() {
        val limits = ZoomLimits.PDF

        assertEquals(1.0f, ZoomMath.computeFitToWidthScale(1000f, 1000f, limits), 0.001f)
        assertEquals(0.5f, ZoomMath.computeFitToWidthScale(500f, 1000f, limits), 0.001f)
        assertEquals(limits.defaultScale, ZoomMath.computeFitToWidthScale(0f, 1000f, limits), 0.001f)

        // Tall letter page (0.7727 aspect) in portrait phone (1080x2100): fit-width already fits height -> 1.0f
        val portraitFit = ZoomMath.computeFitToPageRelativeScale(
            viewportWidth = 1080f,
            viewportHeight = 2100f,
            pageAspectRatio = 0.7727f,
            limits = limits
        )
        assertEquals(1.0f, portraitFit, 0.001f)

        // Tall letter page (0.7727 aspect) in landscape phone (2100x1080): needs zoom-out to fit height
        val landscapeFit = ZoomMath.computeFitToPageRelativeScale(
            viewportWidth = 2100f,
            viewportHeight = 1080f,
            pageAspectRatio = 0.7727f,
            limits = limits
        )
        assertTrue("Expected landscape fit-page < 0.6f, got $landscapeFit", landscapeFit < 0.6f)
        assertTrue("Expected landscape fit-page >= minScale, got $landscapeFit", landscapeFit >= limits.minScale)
    }

    @Test
    fun `clampPan keeps content reachable and blocks drift beyond edges`() {
        val viewport = IntSize(1000, 1600)

        // At 1.0x or under-fit, pan must reset to zero
        assertEquals(Offset.Zero, ZoomMath.clampPan(Offset(200f, -300f), 1.0f, viewport))
        assertEquals(Offset.Zero, ZoomMath.clampPan(Offset(200f, -300f), 0.6f, viewport))

        // At 2.0x, maxPanX = (2000-1000)/2 = 500, maxPanY = (3200-1600)/2 = 800
        val clamped = ZoomMath.clampPan(Offset(999f, -1500f), 2.0f, viewport, allowVerticalPan = true)
        assertEquals(500f, clamped.x, 0.01f)
        assertEquals(-800f, clamped.y, 0.01f)

        // When allowVerticalPan = false (continuous scroll mode), vertical pan must stay 0
        val horizOnly = ZoomMath.clampPan(Offset(350f, 400f), 2.0f, viewport, allowVerticalPan = false)
        assertEquals(350f, horizOnly.x, 0.01f)
        assertEquals(0f, horizOnly.y, 0.01f)
    }

    @Test
    fun `applyFocalZoom anchors the off-center gesture focal point`() {
        val viewport = IntSize(1000, 1000)
        val center = Offset(500f, 500f)
        val focal = Offset(750f, 300f)
        val limits = ZoomLimits.PDF

        // Position in content coordinates under the focal point before zoom:
        // screen = center + pan + (content - center) * scale
        val oldScale = 1.0f
        val oldPan = Offset.Zero
        val contentPoint = (focal - center - oldPan) / oldScale + center

        val result = ZoomMath.applyFocalZoom(
            currentScale = oldScale,
            currentPan = oldPan,
            zoomChange = 2.0f,
            panChange = Offset.Zero,
            centroid = focal,
            viewportSize = viewport,
            limits = limits
        )

        assertEquals(2.0f, result.scale, 0.001f)
        val newScreenPos = center + result.pan + (contentPoint - center) * result.scale
        assertEquals(focal.x, newScreenPos.x, 0.5f)
        assertEquals(focal.y, newScreenPos.y, 0.5f)
    }

    @Test
    fun `computeDoubleTapZoom toggles between fit scale and doubleTapScale`() {
        val viewport = IntSize(1000, 1400)
        val limits = ZoomLimits.PDF

        // Zoom in from 1.0x
        val zoomedIn = ZoomMath.computeDoubleTapZoom(
            currentScale = 1.0f,
            currentPan = Offset.Zero,
            tapOffset = Offset(500f, 700f),
            viewportSize = viewport,
            limits = limits,
            baseFitScale = 1.0f
        )
        assertEquals(limits.doubleTapScale, zoomedIn.scale, 0.001f)

        // Double-tap again resets cleanly to fit-page/width scale with zero pan
        val reset = ZoomMath.computeDoubleTapZoom(
            currentScale = zoomedIn.scale,
            currentPan = zoomedIn.pan,
            tapOffset = Offset(500f, 700f),
            viewportSize = viewport,
            limits = limits,
            baseFitScale = 0.65f
        )
        assertEquals(0.65f, reset.scale, 0.001f)
        assertEquals(Offset.Zero, reset.pan)
    }

    @Test
    fun `ZoomControlsBar enforces limits and updates percentage across modes`() {
        var scale by mutableFloatStateOf(1.0f)
        var mode by mutableStateOf(ZoomMode.FIT_WIDTH)
        val limits = ZoomLimits.PDF

        composeRule.setContent {
            MaterialTheme {
                ZoomControlsBar(
                    scale = scale,
                    limits = limits,
                    activeMode = mode,
                    onZoomOut = {
                        scale = ZoomMath.clampScale(scale - limits.step, limits)
                        mode = ZoomMode.CUSTOM
                    },
                    onZoomIn = {
                        scale = ZoomMath.clampScale(scale + limits.step, limits)
                        mode = ZoomMode.CUSTOM
                    },
                    onReset = {
                        scale = 1.0f
                        mode = ZoomMode.FIT_WIDTH
                    },
                    onFitWidth = {
                        scale = 1.0f
                        mode = ZoomMode.FIT_WIDTH
                    },
                    onFitPage = {
                        scale = 0.75f
                        mode = ZoomMode.FIT_PAGE
                    }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("100%").assertIsDisplayed()
        composeRule.onNodeWithTag("zoom_in_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("125%").assertIsDisplayed()

        composeRule.onNodeWithTag("zoom_fit_page_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("75%").assertIsDisplayed()

        composeRule.onNodeWithTag("zoom_reset_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("100%").assertIsDisplayed()

        // Clamp to min disables zoom_out_button
        composeRule.runOnUiThread { scale = limits.minScale }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("zoom_out_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("zoom_in_button").assertIsEnabled()

        // Clamp to max disables zoom_in_button
        composeRule.runOnUiThread { scale = limits.maxScale }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("zoom_in_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("zoom_out_button").assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-xxhdpi")
    fun `PdfViewerContent keeps zoom controls accessible outside viewport in landscape`() {
        val fakeSession = FakePagedSession(pageCount = 3)
        var lastZoom = 1f
        var currentPage by mutableStateOf(0)

        composeRule.setContent {
            MaterialTheme {
                PdfViewerContent(
                    session = fakeSession,
                    currentPage = currentPage,
                    zoomFactor = 1f,
                    searchQuery = "",
                    prefetchAdjacent = false,
                    onPageChanged = { currentPage = it },
                    onZoomChanged = { lastZoom = it },
                    onMessage = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pdf_page_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("zoom_in_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1.25f, lastZoom, 0.001f)
        composeRule.onNodeWithText("125%").assertIsDisplayed()

        composeRule.onNodeWithTag("zoom_fit_page_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Fit-to-page in landscape should be <= 1.0f, got $lastZoom", lastZoom <= 1.0f)

        composeRule.onNodeWithTag("zoom_reset_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1.0f, lastZoom, 0.001f)
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-xxhdpi")
    fun `OfficeViewerContent keeps slide nav zoom bar and speaker notes outside stage in landscape`() {
        val fakeSession = FakeOfficePresentationSession(slideCount = 4)
        var notesEnabled by mutableStateOf(false)
        var lastZoom = 1f

        composeRule.setContent {
            MaterialTheme {
                OfficeViewerContent(
                    session = fakeSession,
                    currentSlideIndex = 0,
                    speakerNotesEnabled = notesEnabled,
                    speakerNotesFontSizeSp = 15,
                    speakerNotesResult = SpeakerNotesResult.Empty,
                    isLoadingNotes = false,
                    onSlideChanged = {},
                    onToggleSpeakerNotes = { notesEnabled = !notesEnabled },
                    onAdjustNotesFontSize = {},
                    onMessage = {},
                    onZoomChanged = { lastZoom = it }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("slide_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("speaker_notes_toolbar_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("zoom_in_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1.25f, lastZoom, 0.001f)

        composeRule.onNodeWithTag("zoom_fit_width_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1.0f, lastZoom, 0.001f)

        composeRule.onNodeWithTag("speaker_notes_toolbar_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(notesEnabled)
        composeRule.onNodeWithTag("speaker_notes_panel").assertIsDisplayed()
    }

    @Test
    fun `CsvViewerContent exposes zoom controls outside scrollable table in portrait`() {
        val fakeCsv = FakeCsvSession()
        var lastZoom = 1f

        composeRule.setContent {
            MaterialTheme {
                CsvViewerContent(
                    session = fakeCsv,
                    currentRow = 0,
                    searchQuery = "",
                    onZoomChanged = { lastZoom = it },
                    onRowChanged = {},
                    onSessionReplaced = {},
                    onMessage = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("zoom_in_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1.2f, lastZoom, 0.01f)
        composeRule.onNodeWithText("120%").assertIsDisplayed()

        composeRule.onNodeWithTag("zoom_reset_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1.0f, lastZoom, 0.01f)
    }

    private class FakePagedSession(override val pageCount: Int) : PagedDocumentSession {
        override val source = DocumentSource("file:///fake.pdf", "fake.pdf", "application/pdf", 1024L)
        override val format = DocumentFormat.PDF
        override val capabilities = RendererCapabilities(supportsPageNavigation = true, supportsZoom = true)
        override val metadata = DocumentMetadataInfo("fake.pdf", source.uriString, format, "application/pdf", "test", 1024L, pageCount)
        override val supportsNativeSearch = false
        override val supportsNativeTextCopy = false

        override suspend fun renderPage(pageIndex: Int, targetWidthPx: Int, zoomFactor: Float): Bitmap =
            Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)

        override suspend fun renderThumbnail(pageIndex: Int, targetWidthPx: Int): Bitmap =
            Bitmap.createBitmap(60, 80, Bitmap.Config.RGB_565)

        override suspend fun searchText(query: String): List<PageSearchMatch> = emptyList()
        override suspend fun extractPageText(pageIndex: Int): String? = null
        override fun close() = Unit
    }

    private class FakeOfficePresentationSession(override val slideCount: Int) : OfficeDocumentSession {
        override val source = DocumentSource("file:///deck.pptx", "deck.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", 2048L)
        override val format = DocumentFormat.PPTX
        override val capabilities = RendererCapabilities(supportsPageNavigation = true, supportsZoom = true, supportsSpeakerNotes = true)
        override val metadata = DocumentMetadataInfo("deck.pptx", source.uriString, format, source.mimeType, "test", 2048L, slideCount)
        override val engineStatus = OfficeEngineStatus.LightweightOffline("pptxtojson")
        override val slideNames = (1..slideCount).map { "Slide $it" }
        override val speakerNotesProvider: SpeakerNotesProvider = object : SpeakerNotesProvider {
            override suspend fun getNotesForSlide(slideIndex: Int): SpeakerNotesResult = SpeakerNotesResult.Empty
        }
        override val pagedRenderDelegate: PagedDocumentSession? = null
        override val legacyNotesStatusMessage: String? = null
        override val renderPayload: OfficeRenderPayload = OfficeRenderPayload.HtmlSlides(
            slidesHtml = listOf("<html><body><h1>Slide 1</h1></body></html>")
        )
        override fun close() = Unit
    }

    private class FakeCsvSession : CsvDocumentSession {
        override val source = DocumentSource("file:///data.csv", "data.csv", "text/csv", 512L)
        override val format = DocumentFormat.CSV
        override val capabilities = RendererCapabilities(supportsZoom = true)
        override val metadata = DocumentMetadataInfo("data.csv", source.uriString, format, "text/csv", "test", 512L, null)
        override val delimiter = ','
        override val headers = listOf("Name", "Role", "City")
        override val totalRows = 2
        override val columnCount = 3
        override val isTruncatedPreview = false

        override suspend fun loadRows(startRow: Int, count: Int): List<List<String>> = listOf(
            listOf("Alice", "Engineer", "Paris"),
            listOf("Bob", "Designer", "Tokyo")
        )

        override suspend fun search(query: String, maxMatches: Int): List<CsvSearchMatch> = emptyList()
        override suspend fun reopenWithDelimiter(newDelimiter: Char): CsvDocumentSession = this
        override fun close() = Unit
    }
}
