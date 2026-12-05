#!/usr/bin/env python3
"""Generates deterministic offline test documents for Documents Viewer acceptance testing."""

import argparse
import os
import zipfile


def build_pptx_fixture(path: str) -> None:
    """Creates a PPTX with reordered slides, mismatched notesSlide IDs, RTL Arabic, bullets, bold/italic, and ignored placeholders."""
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
</Types>""")
        # Slide order in presentation.xml: rId2 first, then rId1 (reordered!)
        zf.writestr("ppt/presentation.xml", """<?xml version="1.0" encoding="UTF-8"?>
<p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <p:sldIdLst>
    <p:sldId id="257" r:id="rId2"/>
    <p:sldId id="256" r:id="rId1"/>
  </p:sldIdLst>
</p:presentation>""")
        zf.writestr("ppt/_rels/presentation.xml.rels", """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide2.xml"/>
</Relationships>""")
        zf.writestr("ppt/slides/slide1.xml", "<p:sld xmlns:p='http://schemas.openxmlformats.org/presentationml/2006/main'><p:cSld/></p:sld>")
        zf.writestr("ppt/slides/slide2.xml", "<p:sld xmlns:p='http://schemas.openxmlformats.org/presentationml/2006/main'><p:cSld/></p:sld>")
        # Mismatched numbering: slide2 points to notesSlide9.xml; slide1 has NO notesSlide
        zf.writestr("ppt/slides/_rels/slide2.xml.rels", """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId9" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide" Target="../notesSlides/notesSlide9.xml"/>
</Relationships>""")
        zf.writestr("ppt/notesSlides/notesSlide9.xml", """<?xml version="1.0" encoding="UTF-8"?>
<p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
  <p:cSld>
    <p:spTree>
      <p:sp>
        <p:nvSpPr><p:cNvPr id="2" name="Slide Image"/><p:cNvSpPr/><p:nvPr><p:ph type="sldImg"/></p:nvPr></p:nvSpPr>
        <p:txBody><a:bodyPr/><a:p><a:r><a:t>IGNORE_SLIDE_BODY</a:t></a:r></a:p></p:txBody>
      </p:sp>
      <p:sp>
        <p:nvSpPr><p:cNvPr id="3" name="Notes Placeholder"/><p:cNvSpPr/><p:nvPr><p:ph type="body" idx="1"/></p:nvPr></p:nvSpPr>
        <p:txBody>
          <a:bodyPr/>
          <a:p><a:pPr><a:buChar char="•"/></a:pPr><a:r><a:rPr b="1"/><a:t>Bonjour </a:t></a:r><a:r><a:rPr i="1"/><a:t>le monde</a:t></a:r></a:p>
          <a:p><a:pPr rtl="1"/><a:r><a:t>مرحبا بكم في عارض المستندات</a:t></a:r></a:p>
        </p:txBody>
      </p:sp>
      <p:sp>
        <p:nvSpPr><p:cNvPr id="4" name="Slide Number"/><p:cNvSpPr/><p:nvPr><p:ph type="sldNum" idx="10"/></p:nvPr></p:nvSpPr>
        <p:txBody><a:bodyPr/><a:p><a:r><a:t>2</a:t></a:r></a:p></p:txBody>
      </p:sp>
    </p:spTree>
  </p:cSld>
</p:notes>""")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default="./test_samples")
    args = parser.parse_args()
    os.makedirs(args.out, exist_ok=True)

    build_pptx_fixture(os.path.join(args.out, "reordered_notes.pptx"))
    with open(os.path.join(args.out, "sample.md"), "w", encoding="utf-8") as f:
        f.write("# Documents Viewer\n\n| Format | Status |\n|---|---|\n| PDF | Offline |\n\n`println(\"Hello\")`\n")
    with open(os.path.join(args.out, "malicious_test.html"), "w", encoding="utf-8") as f:
        f.write("<html><body><h1>Safe Title</h1><script>alert(1)</script><img src='https://example.com/track.png' alt='blocked'/><a href='https://ko-fi.com/P5P21ZQGK2'>Support</a></body></html>")
    with open(os.path.join(args.out, "sample.csv"), "w", encoding="utf-8") as f:
        f.write("Name,Role,Note\nAlice,Engineer,\"Multiline\nnote\"\nBob,Designer,\"Arabic: مرحبا\"\n")
    with open(os.path.join(args.out, "sample.json"), "w", encoding="utf-8") as f:
        f.write('{"app":"Documents Viewer","offline":true,"formats":["pdf","md","pptx"]}\n')
    with open(os.path.join(args.out, "README"), "w", encoding="utf-8") as f:
        f.write("Extensionless plain text README sample.\nLine 2.\n")
    print(f"Generated sample fixtures in {args.out}")


if __name__ == "__main__":
    main()
