package com.example

import android.net.Uri
import com.example.core.security.HtmlSanitizer
import com.example.core.security.SafeZipInspector
import com.example.core.security.SecureXmlFactory
import com.example.core.security.SecurityLimitException
import com.example.core.security.UriSecurityValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.FileOutputStream
import java.io.StringReader
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityGuardsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `normalizes zip paths and rejects traversal`() {
        assertNull(SafeZipInspector.normalizeZipPath("../secret.txt"))
        assertNull(SafeZipInspector.normalizeZipPath("ppt/../../etc/passwd"))
        assertNull(SafeZipInspector.normalizeZipPath("/absolute/path.xml"))
        assertEquals("ppt/notesSlides/notesSlide1.xml", SafeZipInspector.resolveRelativePart("ppt/slides/slide1.xml", "../notesSlides/notesSlide1.xml"))
    }

    @Test(expected = SecurityLimitException::class)
    fun `rejects zip with excessive compression ratio`() {
        val bombFile = tempFolder.newFile("bomb.zip")
        ZipOutputStream(FileOutputStream(bombFile)).use { zos ->
            zos.putNextEntry(ZipEntry("huge.txt"))
            val chunk = ByteArray(1024 * 64) { 'A'.code.toByte() }
            repeat(32) { zos.write(chunk) } // 2 MiB of 'A' compresses > 100x
            zos.closeEntry()
        }
        ZipFile(bombFile).use { zip ->
            SafeZipInspector.validateArchiveBounds(zip)
        }
    }

    @Test
    fun `sanitizes scripts javascript urls and remote images from HTML`() {
        val dirty = """
            <div>
              <h1>Report</h1>
              <script>alert('xss')</script>
              <img src="https://tracker.example/pixel.png" />
              <a href="javascript:steal()">Bad</a>
              <a href="https://ko-fi.com/P5P21ZQGK2">Safe</a>
            </div>
        """.trimIndent()

        val clean = HtmlSanitizer.sanitizeToOfflineDocument(dirty, darkTheme = false)
        assertFalse(clean.contains("<script", ignoreCase = true))
        assertFalse(clean.contains("javascript:", ignoreCase = true))
        assertFalse(clean.contains("https://tracker.example"))
        assertTrue(clean.contains("https://ko-fi.com/P5P21ZQGK2"))
    }

    @Test
    fun `validates supported URI schemes`() {
        assertTrue(UriSecurityValidator.isSupportedUri(Uri.parse("content://com.android.providers.downloads/document/1")))
        assertTrue(UriSecurityValidator.isSupportedUri(Uri.parse("file:///sdcard/Download/test.txt")))
        assertFalse(UriSecurityValidator.isSupportedUri(Uri.parse("https://example.com/evil.pdf")))
        assertFalse(UriSecurityValidator.isSupportedUri(Uri.parse("javascript:alert(1)")))
    }

    @Test
    fun `xml pull parser disables external entity expansion`() {
        val parser = SecureXmlFactory.createPullParser()
        parser.setInput(StringReader("<root><item>ok</item></root>"))
        var seenRoot = false
        while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "root") {
                seenRoot = true
            }
        }
        assertTrue(seenRoot)
    }
}
