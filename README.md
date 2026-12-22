# Documents Viewer — Offline Android Document Reader, Office & Code Viewer

[![Android CI & Release](https://img.shields.io/badge/Android-SDK%2026%E2%80%9336-3DDC84?logo=android&logoColor=white)](#build--test-commands)
[![Kotlin & Jetpack Compose](https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20M3-7F52FF?logo=kotlin&logoColor=white)](#architecture)
[![Offline First](https://img.shields.io/badge/Privacy-100%25%20Offline%20%7C%20No%20Internet%20Permission-0F766E)](#security--privacy-design)

**Documents Viewer** is a **100% offline, open-source Android document viewer and all-file reader** built with **Kotlin**, **Jetpack Compose**, and **Material Design 3**. Open **PDF, DOCX, DOC, RTF, XLSX, XLS, ODS, PPTX, PPT, ODP, EPUB, CSV/TSV, Markdown, HTML/CSS, JSON/JSONL, XML, YAML, TOML, and source code** directly on your device—with **no internet permission**, **no ads**, **no tracking**, **no accounts**, and **no cloud uploads**.

---

## Screenshots

<table>
  <tr>
    <td align="center">
      <img src="public/assets/aistudio/screenshot_2_e025103f.png" width="240" alt="Documents Viewer home screen showing search, category filters, and recent PDF, Office, EPUB, and code files" /><br />
      <strong>Home &amp; Format Filters</strong>
    </td>
    <td align="center">
      <img src="public/assets/aistudio/screenshot_1_01b2cb52.png" width="240" alt="Documents Viewer offline sandboxed HTML and document reader with Preview and Source toggle" /><br />
      <strong>Offline Sandboxed Viewer</strong>
    </td>
    <td align="center">
      <img src="public/assets/aistudio/screenshot_3_3f22561a.png" width="240" alt="Documents Viewer tabbed settings screen with General, Viewer, Engine, and About categories" /><br />
      <strong>Categorized Settings</strong>
    </td>
  </tr>
</table>

---

## Why Choose Documents Viewer?

Looking for a **lightweight, privacy-first Android document reader** without adware, forced subscriptions, or background telemetry?

- **Strictly Offline by Manifest**: `INTERNET` permission is intentionally omitted from `AndroidManifest.xml`. Your documents never leave your device.
- **All-in-One Multi-Format Reader**: Replaces separate PDF viewers, Word/Excel/PowerPoint readers, EPUB e-book readers, CSV table inspectors, JSON/XML tree viewers, and code viewers.
- **Real Offline Rendering Engines**: Renders modern Office packages (`DOCX`, `XLSX`, `PPTX`, `ODS`) inside a network-blocked, CSP-hardened local `WebViewAssetLoader` sandbox (`docx-preview`, SheetJS, `pptxtojson`), legacy OLE2/RTF/ODF documents via streaming Kotlin parsers, PDFs via Android `PdfRenderer`, EPUBs via Readium Kotlin Toolkit, and source code via Sora Editor + TextMate grammars.
- **Presentation Speaker Notes Toggle**: Dedicated PowerPoint (`.pptx`, `.ppt`) and OpenDocument Presentation (`.odp`) speaker-notes panel (with bullet formatting, RTL Arabic/Hebrew support, copy, and adjustable text size) that keeps the slide canvas alive when toggled.
- **Large-File Protection**: Automatically switches huge text and log files to a sparse-indexed streaming viewer to keep RAM usage low.
- **Android "Open With" & Share Integration**: Supports system file pickers (`OpenDocument` / `OpenDocumentTree` SAF), `ACTION_VIEW`, and `ACTION_SEND`, plus reading position restore, bookmarks, favorites, Light/Dark/System themes, and English / French / Arabic (RTL) localization.
- **Local Diagnostics & Backup**: Built-in `WARN`/`ERROR`/`CRASH` diagnostic log viewer (500 KB cap, automatic secret/PII redaction, copy/export/share AI-ready report) in **Settings → Engine → Diagnostics**, plus offline JSON **Backup & Restore** (SAF) and **Clear all local data** in **Settings → About**.

---

## Supported File Formats & Renderers

| Category | Extensions | Rendering Engine & Capabilities |
|---|---|---|
| **PDF** | `.pdf` | Android `PdfRenderer` + bounded LRU bitmap cache, continuous & single-page modes, page thumbnails, pinch-to-zoom, system Print adapter, text search & copy (Android 15 / API 35+) |
| **Word & Rich Text** | `.docx`, `.doc`, `.rtf` | `docx-preview` offline sandboxed renderer for `.docx`; OLE2 Compound File & RTF streaming HTML converters for legacy `.doc` and `.rtf` |
| **Spreadsheets** | `.xlsx`, `.xls`, `.ods`, `.csv`, `.tsv` | SheetJS multi-sheet workbook tabs, pagination, merged cells, and cell search for `.xlsx`/`.xls`/`.ods`; Apache Commons CSV virtualized table with delimiter switcher (`,`, `\t`, `;`, `\|`) |
| **Presentations & Notes** | `.pptx`, `.ppt`, `.odp` | `pptxtojson` slide canvas for `.pptx`; streaming XML / OLE2 slide renderer for `.odp`/`.ppt`; resizable **Speaker Notes** split pane (portrait & landscape) |
| **E-books** | `.epub` (DRM-free) | Readium Kotlin Toolkit (`EpubNavigatorFragment`), chapter table of contents, progress locator, font scaling, light/dark themes |
| **Markdown & Web** | `.md`, `.markdown`, `.html`, `.htm`, `.css` | CommonMark GFM (tables & strikethrough) + `jsoup` HTML sanitization + raw source toggle in offline WebView |
| **Structured Data** | `.json`, `.jsonl`, `.ndjson`, `.xml`, `.yaml`, `.yml`, `.toml` | Streaming `JsonReader` / hardened `XmlPullParser`, expandable node tree explorer, pretty-print & raw views |
| **Source Code & Config** | `.kt`, `.kts`, `.java`, `.py`, `.c`, `.cpp`, `.h`, `.hpp`, `.js`, `.ts`, `.jsx`, `.tsx`, `.sql`, `.sh`, `.ps1`, `.go`, `.rs`, `.dart`, `.swift`, `.ini`, `.conf`, `.env`, `Dockerfile`, `Makefile`, `.diff`, `.srt`, `.vtt`, `.txt`, `.log` | Strictly read-only Sora Editor with TextMate syntax highlighting (`Quiet Light` & `Darcula`), line numbers, word wrap, whitespace markers, encoding switcher (`UTF-8`, `UTF-16`, `ISO-8859-1`, `windows-1252`), and Go-to-Line |

> **Optional Native Engine Note**: `LibreOfficeKitBridge` is wired to auto-detect `liblo-native-code.so` if you compile and package upstream LibreOfficeKit Android binaries locally, while all supported formats above already render out of the box using the lightweight offline engines with no extra setup.

---

## Security & Privacy Design

Documents Viewer is designed to open untrusted files safely offline:

- **Zero Network Access**: No `INTERNET` permission; `WebView` sets `blockNetworkLoads = true`, `blockNetworkImage = true`, `allowFileAccess = false`, `allowContentAccess = false`, and strict Content-Security-Policy (`default-src 'none'`).
- **Hardened XML & ZIP Inspection**: `SecureXmlFactory` disables `DOCTYPE` declarations and external entities (XXE defense); `SafeZipInspector` enforces entry count, entry size, total uncompressed size, compression ratio (ZIP-bomb protection), and path-traversal checks.
- **URI & Cache Boundaries**: `UriSecurityValidator` restricts access to verified `content://` and `file://` URIs; temporary copies stay inside app-private storage under configurable disk/memory LRU budgets.
- **Encrypted Documents**: Password-protected OLE2/OOXML/ODF/EPUB files are detected and clearly reported rather than silently failing.

---

## Architecture

- `core/model` — Domain models (`DocumentFormat`, `DocumentCategory`, `RendererCapabilities`, `ReadingPosition`, `UserPreferences`).
- `core/security` — Hardened XML/ZIP guards, HTML sanitizer, and URI path validator.
- `core/storage` — SAF `ContentResolver` helper, `TempCacheManager`, bounded `RenderMemoryCache`, and DataStore preferences.
- `core/database` — Room database (`RecentDocumentEntity`, `FavoriteDocumentEntity`, `BookmarkEntity`, `AuthorizedFolderEntity`) storing only references and reading state.
- `core/rendering` — `DocumentTypeDetector` (magic bytes, ZIP/OPC/ODF inspection, OLE2 stream probing) and modular `DocumentSession` contracts.
- `renderers/*` — Independent renderers for PDF, Office/ODF, EPUB, Text/Code, Markup, and Structured Data/CSV.
- `features/*` — Jetpack Compose Material 3 screens (`Home`, `Favorites`, `Settings` with categorized tabs, `Viewer`) and exported `DocumentOpenActivity`.

---

## Prerequisites & Build Commands

- **Android Studio** (Meerkat / Narwhal or newer) with **Android SDK 36** and **JDK 21** (Java 17 bytecode compatibility)
- **`minSdk = 26`** (Android 8.0+) • **`targetSdk = 36`**

```bash
# Build debug APK
./gradlew assembleDebug

# Run all JVM & Robolectric unit/UI tests
./gradlew :app:testDebugUnitTest

# Build release APK (requires keystore env vars or my-upload-key.jks)
./gradlew assembleRelease
```

> **Note**: In container environments without `gradlew`, run `gradle :app:testDebugUnitTest` or `gradle assembleDebug`.

### Generating Sample Test Fixtures

Generate extra test documents (including reordered PPTX slide/notes mappings, RTL Arabic speaker notes, malformed XML, and multi-line CSV) locally with:

```bash
python3 scripts/generate_test_documents.py --out ./test_samples
```

---

## GitHub Actions CI & Signed APK Releases

The included workflow (`.github/workflows/release.yml`) uses commit-SHA-pinned `node24` actions with two jobs:

- **`ci` (`contents: read`)**: Runs on every push, pull request, and manual dispatch to build debug, run unit tests, and run Android Lint without exposing signing secrets.
- **`release` (`contents: write`)**: Runs automatically on pushes to `main`/`master` (or manual dispatch) only when `versionName` in `app/build.gradle.kts` is newer than existing `v*` tags. It signs with your keystore, verifies the APK certificate fingerprint (`apksigner`), checks metadata/debuggable/no-`INTERNET` (`aapt2`), runs a heuristic credential scan, generates a `.sha256` checksum, creates the Git tag, publishes the GitHub Release from `CHANGELOG.md`, and verifies uploaded assets.

> **Important**: **Do not create manual Git tags** (`v*`). Bump `versionCode` and `versionName` in `app/build.gradle.kts` (and update `CHANGELOG.md`), then push to `main`/`master` — the workflow automatically skips unchanged versions and fails on downgrades.

Add these exact repository secrets in **Settings → Secrets and variables → Actions**:

| Secret Name | Description |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded release `.jks` / `.keystore` file |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore store password |
| `ANDROID_KEY_ALIAS` | Signing key alias |
| `ANDROID_KEY_PASSWORD` | Signing key password |

### Installing & Verifying Downloaded Release APKs

Requires **Android 8.0 (API 26)** or newer. Before installing a downloaded APK (`documents-viewer-v<version>-release.apk`), verify its SHA-256 checksum against the attached `.sha256` file:

```bash
# Linux
sha256sum -c documents-viewer-v1.1.0-release.apk.sha256

# macOS
shasum -a 256 -c documents-viewer-v1.1.0-release.apk.sha256
```

```powershell
# Windows (PowerShell)
Get-FileHash .\documents-viewer-v1.1.0-release.apk -Algorithm SHA256
Get-Content .\documents-viewer-v1.1.0-release.apk.sha256
```

---

## Keywords & Topics

`android` · `document-viewer` · `offline-document-reader` · `pdf-reader` · `docx-viewer` · `xlsx-viewer` · `pptx-viewer` · `epub-reader` · `markdown-viewer` · `code-viewer` · `csv-viewer` · `jetpack-compose` · `kotlin` · `material-3` · `privacy-first` · `open-source-android` · `zero-permission` · `sora-editor` · `readium`

---

## Third-Party Licenses

See [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) for open-source attributions and license details.

## Support

Found this useful? A coffee goes a long way ☕

<a href='https://ko-fi.com/P5P21ZQGK2' target='_blank'><img height='72' style='border:0px;height:72px;' src='https://storage.ko-fi.com/cdn/kofi6.png?v=6' border='0' alt='Buy Me a Coffee at ko-fi.com' /></a>
