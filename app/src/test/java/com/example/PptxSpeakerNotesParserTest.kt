package com.example

import com.example.core.rendering.SpeakerNotesResult
import com.example.renderers.office.OdpPackageParser
import com.example.renderers.office.PptxPackageParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PptxSpeakerNotesParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `resolves reordered slides mismatched notes numbering RTL and ignores placeholders`() {
        val pptxFile = tempFolder.newFile("reordered.pptx")
        writeZip(
            pptxFile,
            mapOf(
                "ppt/presentation.xml" to """
                    <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                                    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <p:sldIdLst>
                        <p:sldId id="257" r:id="rId2"/>
                        <p:sldId id="256" r:id="rId1"/>
                      </p:sldIdLst>
                    </p:presentation>
                """.trimIndent(),
                "ppt/_rels/presentation.xml.rels" to """
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
                      <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide2.xml"/>
                    </Relationships>
                """.trimIndent(),
                "ppt/slides/slide1.xml" to "<p:sld/>",
                "ppt/slides/slide2.xml" to "<p:sld/>",
                "ppt/slides/_rels/slide2.xml.rels" to """
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide" Target="../notesSlides/notesSlide9.xml"/>
                      <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink" Target="https://evil.example" TargetMode="External"/>
                    </Relationships>
                """.trimIndent(),
                "ppt/notesSlides/notesSlide9.xml" to """
                    <p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                             xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                      <p:cSld><p:spTree>
                        <p:sp>
                          <p:nvSpPr><p:cNvPr id="1" name="Slide"/><p:cNvSpPr/><p:nvPr><p:ph type="sldImg"/></p:nvPr></p:nvSpPr>
                          <p:txBody><a:bodyPr/><a:p><a:r><a:t>IGNORED_SLIDE_THUMB</a:t></a:r></a:p></p:txBody>
                        </p:sp>
                        <p:sp>
                          <p:nvSpPr><p:cNvPr id="2" name="Notes"/><p:cNvSpPr/><p:nvPr><p:ph type="body"/></p:nvPr></p:nvSpPr>
                          <p:txBody>
                            <a:bodyPr/>
                            <a:p><a:pPr><a:buChar char="•"/></a:pPr><a:r><a:rPr b="1"/><a:t>Bonjour </a:t></a:r><a:r><a:rPr i="1"/><a:t>à tous</a:t></a:r><a:br/><a:r><a:t>Second line</a:t></a:r></a:p>
                            <a:p><a:pPr rtl="1"/><a:r><a:t>ملاحظات المتحدث</a:t></a:r></a:p>
                          </p:txBody>
                        </p:sp>
                        <p:sp>
                          <p:nvSpPr><p:cNvPr id="3" name="Num"/><p:cNvSpPr/><p:nvPr><p:ph type="sldNum"/></p:nvPr></p:nvSpPr>
                          <p:txBody><a:bodyPr/><a:p><a:r><a:t>99</a:t></a:r></a:p></p:txBody>
                        </p:sp>
                      </p:spTree></p:cSld>
                    </p:notes>
                """.trimIndent()
            )
        )

        val deck = ZipFile(pptxFile).use { PptxPackageParser.parseDeckStructure(it) }
        assertEquals(2, deck.slides.size)
        // Reordered: slide index 0 is slide2.xml -> notesSlide9.xml; slide index 1 is slide1.xml -> null
        assertEquals("ppt/slides/slide2.xml", deck.slides[0].slidePartPath)
        assertEquals("ppt/notesSlides/notesSlide9.xml", deck.slides[0].notesPartPath)
        assertEquals("ppt/slides/slide1.xml", deck.slides[1].slidePartPath)
        assertEquals(null, deck.slides[1].notesPartPath)

        val firstSlideNotes = PptxPackageParser.extractNotesForSlide(pptxFile, deck.slides[0]) as SpeakerNotesResult.Available
        assertTrue(firstSlideNotes.isRtl)
        assertTrue(firstSlideNotes.plainText.contains("• Bonjour à tous\nSecond line"))
        assertTrue(firstSlideNotes.plainText.contains("ملاحظات المتحدث"))
        assertFalse(firstSlideNotes.plainText.contains("IGNORED_SLIDE_THUMB"))
        assertFalse(firstSlideNotes.plainText.contains("99"))
        assertTrue(firstSlideNotes.paragraphs[0].runs[0].isBold)
        assertTrue(firstSlideNotes.paragraphs[0].runs[1].isItalic)

        val secondSlideNotes = PptxPackageParser.extractNotesForSlide(pptxFile, deck.slides[1])
        assertEquals(SpeakerNotesResult.Empty, secondSlideNotes)
    }

    @Test
    fun `parses ODP presentation notes per slide`() {
        val odpFile = tempFolder.newFile("deck.odp")
        writeZip(
            odpFile,
            mapOf(
                "mimetype" to "application/vnd.oasis.opendocument.presentation",
                "content.xml" to """
                    <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                                             xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
                                             xmlns:presentation="urn:oasis:names:tc:opendocument:xmlns:presentation:1.0"
                                             xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
                      <office:body><office:presentation>
                        <draw:page draw:name="Intro">
                          <presentation:notes>
                            <draw:frame presentation:class="notes">
                              <draw:text-box><text:p>ODP slide 1 note</text:p></draw:text-box>
                            </draw:frame>
                          </presentation:notes>
                        </draw:page>
                        <draw:page draw:name="EmptyNotes">
                          <presentation:notes/>
                        </draw:page>
                      </office:presentation></office:body>
                    </office:document-content>
                """.trimIndent()
            )
        )

        val summary = ZipFile(odpFile).use { OdpPackageParser.parseDeckAndNotes(it) }
        assertEquals(listOf("Intro", "EmptyNotes"), summary.slideNames)
        val note0 = summary.notesBySlideIndex[0] as SpeakerNotesResult.Available
        assertEquals("ODP slide 1 note", note0.plainText)
        assertEquals(SpeakerNotesResult.Empty, summary.notesBySlideIndex[1])
    }

    private fun writeZip(file: File, entries: Map<String, String>) {
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
    }
}
