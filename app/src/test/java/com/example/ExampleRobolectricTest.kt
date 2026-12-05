package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentMetadataInfo
import com.example.core.model.DocumentSource
import com.example.core.model.RendererCapabilities
import com.example.core.rendering.NoteParagraph
import com.example.core.rendering.NoteTextRun
import com.example.core.rendering.OfficeDocumentSession
import com.example.core.rendering.OfficeEngineStatus
import com.example.core.rendering.PagedDocumentSession
import com.example.core.rendering.SpeakerNotesProvider
import com.example.core.rendering.SpeakerNotesResult
import com.example.features.settings.SettingsViewModel
import com.example.features.viewer.OfficeViewerContent
import com.example.ui.theme.DocumentsViewerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `read app_name and support URL`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Documents Viewer", appName)
        assertEquals("https://ko-fi.com/P5P21ZQGK2", SettingsViewModel.SUPPORT_KOFI_URL)
    }

    @Test
    fun `speaker notes toggle defaults off and reveals notes when enabled`() {
        var notesOn = false
        val fakeSession = object : OfficeDocumentSession {
            override val engineStatus: OfficeEngineStatus = OfficeEngineStatus.Blocked("Test", "Build guide")
            override val slideCount: Int = 2
            override val slideNames: List<String> = listOf("Slide 1", "Slide 2")
            override val speakerNotesProvider: SpeakerNotesProvider? = null
            override val pagedRenderDelegate: PagedDocumentSession? = null
            override val legacyNotesStatusMessage: String? = null
            override val source = DocumentSource("content://test/deck.pptx", "deck.pptx", null, 1024)
            override val format = DocumentFormat.PPTX
            override val capabilities = RendererCapabilities(supportsPageNavigation = true, supportsSpeakerNotes = true)
            override val metadata = DocumentMetadataInfo("deck.pptx", "content://test/deck.pptx", DocumentFormat.PPTX, null, "test", 1024)
            override fun close() = Unit
        }
        val notesResult = SpeakerNotesResult.Available(
            paragraphs = listOf(NoteParagraph(listOf(NoteTextRun("Presenter talking point", isBold = true)))),
            plainText = "Presenter talking point",
            isRtl = false
        )

        composeRule.setContent {
            DocumentsViewerTheme {
                OfficeViewerContent(
                    session = fakeSession,
                    currentSlideIndex = 0,
                    speakerNotesEnabled = notesOn,
                    speakerNotesFontSizeSp = 15,
                    speakerNotesResult = if (notesOn) notesResult else null,
                    isLoadingNotes = false,
                    onSlideChanged = {},
                    onToggleSpeakerNotes = { notesOn = !notesOn },
                    onAdjustNotesFontSize = {},
                    onMessage = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Show speaker notes").assertIsDisplayed()
        composeRule.onNodeWithTag("speaker_notes_panel").assertDoesNotExist()
        composeRule.onNodeWithTag("speaker_notes_toolbar_toggle").performClick()
        assertEquals(true, notesOn)
    }

    @Test
    fun `lightweight offline PPTX session renders WebView stage with speaker notes toggle`() {
        val tempDeck = File.createTempFile("ui_test_", ".pptx").apply { deleteOnExit() }
        val offlineSession = object : OfficeDocumentSession {
            override val engineStatus: OfficeEngineStatus =
                OfficeEngineStatus.LightweightOffline("pptxtojson 3.0.2 + Streaming XML Notes")
            override val slideCount: Int = 3
            override val slideNames: List<String> = listOf("Slide 1", "Slide 2", "Slide 3")
            override val speakerNotesProvider: SpeakerNotesProvider? = null
            override val pagedRenderDelegate: PagedDocumentSession? = null
            override val legacyNotesStatusMessage: String? = null
            override val renderPayload = com.example.core.rendering.OfficeRenderPayload.WebPackageDoc(
                tempFile = tempDeck,
                mimeType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                viewerAssetName = "pptx_viewer.html"
            )
            override val source = DocumentSource("content://test/deck.pptx", "deck.pptx", null, 2048)
            override val format = DocumentFormat.PPTX
            override val capabilities = RendererCapabilities(
                supportsPageNavigation = true,
                supportsSpeakerNotes = true,
                supportsZoom = true
            )
            override val metadata = DocumentMetadataInfo("deck.pptx", "content://test/deck.pptx", DocumentFormat.PPTX, null, "test", 2048)
            override fun close() = Unit
        }

        val notesOnState = androidx.compose.runtime.mutableStateOf(false)
        composeRule.setContent {
            val notesOn = notesOnState.value
            DocumentsViewerTheme {
                OfficeViewerContent(
                    session = offlineSession,
                    currentSlideIndex = 0,
                    speakerNotesEnabled = notesOn,
                    speakerNotesFontSizeSp = 15,
                    speakerNotesResult = if (notesOn) SpeakerNotesResult.Empty else null,
                    isLoadingNotes = false,
                    onSlideChanged = {},
                    onToggleSpeakerNotes = { notesOnState.value = !notesOnState.value },
                    onAdjustNotesFontSize = {},
                    onMessage = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("office_webview_stage").assertIsDisplayed()
        composeRule.onNodeWithTag("speaker_notes_toolbar_toggle").assertIsDisplayed()
        composeRule.onNodeWithText("Slide 1 / 3").assertIsDisplayed()
        composeRule.onNodeWithTag("speaker_notes_panel").assertDoesNotExist()

        composeRule.onNodeWithTag("speaker_notes_toolbar_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("office_webview_stage").assertIsDisplayed()
        composeRule.onNodeWithTag("speaker_notes_panel").assertIsDisplayed()
    }
}
