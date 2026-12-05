package com.example

import com.example.core.model.DocumentFormat
import com.example.core.rendering.DocumentTypeDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentTypeDetectorTest {

    private val detector = DocumentTypeDetector()

    @Test
    fun `detects PDF even with generic octet-stream mime`() {
        val result = detector.detectFromBytesAndMetadata(
            headerBytes = "%PDF-1.7\n%...".toByteArray(),
            displayName = "report.bin",
            declaredMimeType = "application/octet-stream"
        )
        assertEquals(DocumentFormat.PDF, result.format)
        assertFalse(result.isTextual)
    }

    @Test
    fun `distinguishes DOCX XLSX PPTX and ODP by ZIP contents`() {
        val zipHeader = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

        val pptx = detector.detectFromBytesAndMetadata(
            headerBytes = zipHeader,
            displayName = "slides.bin",
            declaredMimeType = "application/octet-stream",
            zipEntriesProvider = { setOf("[Content_Types].xml", "ppt/presentation.xml", "ppt/slides/slide1.xml") }
        )
        assertEquals(DocumentFormat.PPTX, pptx.format)

        val xlsx = detector.detectFromBytesAndMetadata(
            headerBytes = zipHeader,
            displayName = "sheet",
            declaredMimeType = null,
            zipEntriesProvider = { setOf("xl/workbook.xml") }
        )
        assertEquals(DocumentFormat.XLSX, xlsx.format)

        val odp = detector.detectFromBytesAndMetadata(
            headerBytes = zipHeader,
            displayName = "deck.odp",
            declaredMimeType = "application/vnd.oasis.opendocument.presentation",
            zipEntriesProvider = { setOf("mimetype", "content.xml", "styles.xml") }
        )
        assertEquals(DocumentFormat.ODP, odp.format)
    }

    @Test
    fun `distinguishes legacy OLE2 DOC XLS PPT streams`() {
        val oleSig = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        val pptUtf16 = "PowerPoint Document".flatMap { listOf(it.code.toByte(), 0.toByte()) }.toByteArray()
        val combined = oleSig + ByteArray(64) + pptUtf16

        val res = detector.detectFromBytesAndMetadata(
            headerBytes = oleSig,
            displayName = "legacy_file",
            declaredMimeType = "application/octet-stream",
            oleExtendedBytesProvider = { combined }
        )
        assertEquals(DocumentFormat.PPT, res.format)
    }

    @Test
    fun `opens extensionless textual file as plain text and rejects unknown binary`() {
        val textRes = detector.detectFromBytesAndMetadata(
            headerBytes = "Hello offline viewer\nLine 2\n".toByteArray(),
            displayName = "NOTES",
            declaredMimeType = null
        )
        assertEquals(DocumentFormat.PLAIN_TEXT, textRes.format)
        assertTrue(textRes.isTextual)

        val binaryRes = detector.detectFromBytesAndMetadata(
            headerBytes = byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 0x00, 0x01, 0x02, 0x00),
            displayName = "unknown.dat",
            declaredMimeType = "application/octet-stream"
        )
        assertEquals(DocumentFormat.UNSUPPORTED, binaryRes.format)
        assertFalse(binaryRes.isTextual)
    }

    @Test
    fun `recognizes build files and source code extensions`() {
        val dockerfile = detector.detectFromBytesAndMetadata("FROM ubuntu:24.04\n".toByteArray(), "Dockerfile", null)
        assertEquals(DocumentFormat.BUILD_FILE, dockerfile.format)

        val kotlin = detector.detectFromBytesAndMetadata("fun main() {}\n".toByteArray(), "Main.kt", null)
        assertEquals(DocumentFormat.KOTLIN, kotlin.format)

        val sql = detector.detectFromBytesAndMetadata("SELECT * FROM docs;\n".toByteArray(), "query.sql", null)
        assertEquals(DocumentFormat.SQL, sql.format)
    }
}
