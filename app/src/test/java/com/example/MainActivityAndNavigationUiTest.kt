package com.example

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class MainActivityAndNavigationUiTest {

    @get:Rule(order = 0)
    val tempFolder = TemporaryFolder()

    @get:Rule(order = 1)
    val cleanStateRule = object : org.junit.rules.ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>() as DocumentsViewerApplication
            kotlinx.coroutines.runBlocking {
                app.container.libraryRepository.clearHistory()
                app.container.libraryRepository.clearBookmarks()
                app.container.preferencesRepository.update { com.example.core.model.UserPreferences() }
            }
        }

        override fun after() {
            val app = ApplicationProvider.getApplicationContext<Application>() as DocumentsViewerApplication
            kotlinx.coroutines.runBlocking {
                app.container.libraryRepository.clearHistory()
                app.container.libraryRepository.clearBookmarks()
            }
        }
    }

    @get:Rule(order = 2)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `launches MainActivity shows empty state opens recent document in viewer and navigates tabs`() {
        composeRule.waitForIdle()

        // Home screen renders without built-in samples and shows empty-state prompt
        composeRule.onNodeWithTag("open_document_fab").assertIsDisplayed()
        composeRule.onNodeWithTag("home_search_input").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            composeRule.onAllNodes(hasTestTag("empty_open_document_button")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("empty_open_document_button").assertIsDisplayed()

        // Seed a recent document so we verify list rendering, viewer open, and grid toggle
        val viewerApp = ApplicationProvider.getApplicationContext<Application>() as DocumentsViewerApplication
        val mdFile = copySampleToTemp("sample_md.md")
        kotlinx.coroutines.runBlocking {
            viewerApp.container.libraryRepository.recordOpenedDocument(
                source = com.example.core.model.DocumentSource(
                    uriString = Uri.fromFile(mdFile).toString(),
                    displayName = mdFile.name,
                    mimeType = "text/markdown",
                    sizeBytes = mdFile.length()
                ),
                format = com.example.core.model.DocumentFormat.MARKDOWN,
                saveToHistory = true
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            composeRule.onAllNodes(hasText("sample_md.md")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("sample_md.md").assertIsDisplayed()

        // Tap recent document to inspect it directly in ViewerScreen
        composeRule.onNodeWithText("sample_md.md").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("viewer_back_button").assertIsDisplayed()

        // Wait for Markdown document session to finish loading so inline fullscreen button appears
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            composeRule.onAllNodes(hasTestTag("viewer_fullscreen_button")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("viewer_fullscreen_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("viewer_exit_fullscreen_button").assertIsDisplayed()
        composeRule.onNodeWithTag("viewer_fullscreen_rotate_button").assertIsDisplayed()
        composeRule.onNodeWithTag("viewer_back_button").assertDoesNotExist()

        // System Back should exit fullscreen first instead of closing the viewer
        composeRule.activityRule.scenario.onActivity { activity ->
            activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("viewer_back_button").assertIsDisplayed()
        composeRule.onNodeWithTag("viewer_exit_fullscreen_button").assertDoesNotExist()

        // Re-enter fullscreen and exit via the floating pill
        composeRule.onNodeWithTag("viewer_fullscreen_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("viewer_exit_fullscreen_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("viewer_back_button").assertIsDisplayed()

        composeRule.onNodeWithTag("viewer_back_button").performClick()
        composeRule.waitForIdle()

        // Toggle list/grid view mode on Home
        composeRule.onNodeWithTag("toggle_view_mode_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_documents_grid").assertIsDisplayed()

        // Navigate to Favorites tab
        composeRule.onNodeWithTag("nav_favorites").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("favorites_search_input").assertIsDisplayed()

        // Navigate to Settings tab and verify compact tab navigation + Support section
        composeRule.onNodeWithTag("nav_settings").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_tab_general").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_tab_viewer").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Code & Text").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_tab_engine").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Performance").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_tab_about").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("about_version_text"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("about_version_text").assertIsDisplayed()
        composeRule.onNodeWithText("Documents Viewer v1.3.1 (build 5)").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("support_kofi_button"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Found this useful? A coffee goes a long way ☕").assertIsDisplayed()
        composeRule.onNodeWithTag("support_kofi_button").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Buy Me a Coffee").performClick()
        composeRule.waitForIdle()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val startedIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected external browser intent for Ko-fi link", startedIntent)
        assertEquals(Intent.ACTION_VIEW, startedIntent.action)
        assertEquals("https://ko-fi.com/P5P21ZQGK2", startedIntent.dataString)

        // Navigate back to Home tab
        composeRule.onNodeWithTag("nav_home").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_document_fab").assertIsDisplayed()
    }

    @Test
    fun `DocumentOpenActivity handles ACTION_VIEW pptx ACTION_SEND markdown and rejects https uri`() {
        val context = ApplicationProvider.getApplicationContext<Application>()

        // 1. ACTION_VIEW with real PPTX sample
        val pptxFile = copySampleToTemp("poi_SampleShow.pptx")
        val pptxIntent = Intent(context, DocumentOpenActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.fromFile(pptxFile)
            type = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        }
        ActivityScenario.launch<DocumentOpenActivity>(pptxIntent).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals(false, activity.isFinishing)
            }
        }

        // 2. ACTION_SEND (EXTRA_STREAM) with real Markdown sample
        val mdFile = copySampleToTemp("sample_md.md")
        val sendIntent = Intent(context, DocumentOpenActivity::class.java).apply {
            action = Intent.ACTION_SEND
            putExtra(Intent.EXTRA_STREAM, Uri.fromFile(mdFile))
            type = "text/markdown"
        }
        ActivityScenario.launch<DocumentOpenActivity>(sendIntent).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals(false, activity.isFinishing)
            }
        }

        // 3. ACTION_VIEW with ClipData fallback (no Intent.data)
        val txtFile = tempFolder.newFile("clip_sample.txt").apply { writeText("clip data sample") }
        val clipIntent = Intent(context, DocumentOpenActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            clipData = android.content.ClipData.newRawUri("doc", Uri.fromFile(txtFile))
            type = "text/plain"
        }
        ActivityScenario.launch<DocumentOpenActivity>(clipIntent).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals(false, activity.isFinishing)
            }
        }

        // 4. Disallowed https:// URI must not crash Activity
        val evilIntent = Intent(context, DocumentOpenActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("https://example.com/malicious.pdf")
        }
        ActivityScenario.launch<DocumentOpenActivity>(evilIntent).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals(false, activity.isFinishing)
            }
        }
    }

    private fun copySampleToTemp(name: String): File {
        val stream = javaClass.classLoader!!.getResourceAsStream("internet_samples/$name")
            ?: error("Missing sample $name")
        val out = tempFolder.newFile(name)
        stream.use { input -> out.outputStream().use { input.copyTo(it) } }
        return out
    }
}
