# Changelog

All notable changes to **Documents Viewer** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.3.1] - 2026-12-24

### Added
- **Excel Cell Coloring & Show/Hide Toggle**: Added offline OOXML style parsing (`theme1.xml` + `styles.xml` via bundled JSZip, with SheetJS `cellStyles` fallback for `.xls`) to display real cell background fills (RGB, theme+tint, indexed), font colors with automatic contrast, bold, and italic styling. Includes an instant **Colors / Colors off** pill toggle in the spreadsheet toolbar whenever a workbook contains cell styling.

### Fixed
- **Excel / Spreadsheet Vertical Text Wrapping Fix**: Fixed wide spreadsheets squeezing all visible columns into the phone screen width and breaking words letter-by-letter vertically. The table now sizes to its natural horizontal width (`width: max-content`) with smooth horizontal scrolling, compact `48px` minimum column width, crisp single-line cells by default, full-width merged `colspan` cells, and sensible wrapping (`110px` minimum width) only for multiline or long text cells.

## [1.3.0] - 2026-12-23

### Added
- **Optional Local Copy for Temporary Shared Files**: When opening a document from a non-persistable `content://` link (such as WhatsApp or another app), the viewer now asks whether to keep a private local copy inside the app so it remains accessible after the sender's temporary grant expires. Includes a "Don't ask again" option, a **Settings → Ask to keep shared files locally** toggle, and a **Save local copy** overflow menu action.
- **Immersive Fullscreen Mode**: Upgraded viewer fullscreen to true sticky immersive mode (`WindowInsetsControllerCompat` hiding status and navigation bars with swipe-to-peek), added `BackHandler` exit-fullscreen-first support, `displayCutout` safe padding, smooth animated chrome transitions, a one-tap fullscreen icon in the top bar (always visible on non-slide documents and wide screens), and an auto-dimming floating exit/rotate control pill with a transient exit hint.
- **Library Migration & Automatic Cleanup**: Keeping a local copy preserves recents, favorites, bookmarks, and reading position, and removes unreferenced saved copies automatically when items are removed, history is cleared, or all local data is wiped.

### Fixed
- **Excel / Spreadsheet Blank Viewer Fix**: Replaced non-standard CSS zoom and `border-collapse: collapse` in `sheet_viewer.html` with CSS-variable scaling, fixed-viewport flex sizing (`min-height: 0`), `border-collapse: separate`, populated-range trimming, row/column paging, first-visible-sheet selection, XHR fallback, and global error reporting. Hardened `OfficeViewerContent` WebView layout, background syncing, `onPageFinished` timeout guard, and `DiagnosticLogger` error reporting.
- **Access Expiration Handling**: Improved SAF persistable-permission handling with `openInputStream` fallback, `ON_RESUME` grant refreshes on Home and Favorites, `EXTRA_INITIAL_URI` when reopening expired files, stale recent replacement, and clearer `"Access expired — tap to reopen"` wording.

## [1.2.0] - 2026-12-22

### Changed
- **Unified Zoom, Pan & Scroll Across All Viewers**: Centralized zoom limits, focal-point pinch math, double-tap toggle, pan clamping, and shared `ZoomControlsBar` (zoom in/out, reset %, fit-to-width, fit-to-page) in `DocumentZoomController`.
- **Controls Strictly Outside Zoomable Content**: Kept toolbars, page/slide navigation, spreadsheet tabs/pagers, and fullscreen exit controls pinned outside scrollable/zoomable viewports in PDF, DOCX, PPTX/ODP, XLSX/XLS/ODS, HTML/Markdown, EPUB, CSV/TSV, JSON/XML/YAML/TOML, and Text/Code viewers, with `.clipToBounds()` preventing overlap.
- **No-Clip Office & Slide Rendering**: Fixed left/top clipping when zoomed in `docx_viewer.html` and `pptx_viewer.html` (flex `margin: auto` + scroll-ratio preservation on rotation/resize) and added pinned toolbar + sticky headers + JS zoom bridge in `sheet_viewer.html`.
- **Smoother PDF Zoom & Rotation Persistence**: Separated 60fps `graphicsLayer` pinch scaling from deferred on-demand `PdfRenderer` re-rendering (raised safe zoom cap to `5.0x` while preserving `2400×3600` bitmap limits), added `rememberSaveable` zoom/pan/view persistence across screen rotation and fullscreen transitions, and prevented redundant PowerPoint speaker-notes reloads on zoom-only changes.
- **Zoom Tests**: Added `ZoomControllerAndViewerTest` verifying focal-point zoom math, fit-to-width/fit-to-page in portrait and landscape, pan clamping, double-tap toggle, and Compose UI controls in both orientations.

## [1.1.0] - 2026-12-22

### Added
- **Local Diagnostics Logging**: Persistent `WARN`/`ERROR`/`CRASH` JSONL logger capped strictly at 500 KB with oldest-entry eviction, deduplication counters with first/last timestamps, automatic secret/PII redaction, uncaught exception capture, and an AI-readable report viewer in **Settings → Engine → Diagnostics** (view, copy, export via SAF, share via `FileProvider`, clear with confirmation).
- **Backup & Restore**: Offline JSON backup and restore via Storage Access Framework in **Settings → About → Backup & Restore** covering preferences, recents, favorites, bookmarks, and authorized folders with schema, app ID, size (5 MiB), and URI scheme validation (credentials and document contents excluded).
- **Clear All Local Data**: One-tap destructive action with confirmation dialog to wipe history, favorites, bookmarks, folder references, and caches.
- **Automated CI & Version-Based Releases**: Hardened `.github/workflows/release.yml` with commit-SHA-pinned `node24` actions, separate `ci` and `release` jobs, concurrency controls, retry logic, automatic version-based tag gating, keystore/APK fingerprint matching, metadata/debuggable/network-permission verification, heuristic credential scanning, `SHA-256` checksum verification, `CHANGELOG.md` release notes, and asset upload verification.
- **Unit Test Coverage**: Added `DiagnosticsAndBackupTest` covering deduplication, 500 KB eviction, secret redaction, AI report generation, backup round-trips, and malformed/disallowed backup rejection.

### Changed
- **Real Version Metadata**: **Settings → About** now reads the app name, `versionName`, and `versionCode` directly from `PackageManager` instead of `BuildConfig`.
- **Startup Theme & System Bars**: Switched window startup theme to a light `#F8FAFC` background with dark system bar icons (`windowLightStatusBar` and API 27+ `windowLightNavigationBar`) and synchronized Compose system bar icon contrast via `WindowCompat.getInsetsController`.
- **Support Copy**: Standardized the **Settings → About → Support** heading (`Support`) and button label (`Buy Me a Coffee`).
- **Repository Hygiene**: Hardened `.gitignore` against `.env.*`, signing properties, keystores, and APK/AAB build outputs.

## [1.0.0] - 2026-12-04

### Added
- Initial offline Android document viewer (`minSdk 26`, `targetSdk 36`) supporting PDF, DOCX, DOC, RTF, XLSX, XLS, ODS, PPTX, PPT, ODP, EPUB, CSV/TSV, Markdown, HTML/CSS, JSON/JSONL, XML, YAML, TOML, and source code with zero `INTERNET` permission.
- Sandboxed local `WebViewAssetLoader` Office rendering (`docx-preview`, SheetJS, `pptxtojson`) with strict CSP, DTD/XXE-disabled XML parsing, ZIP-bomb/path-traversal guards, and PowerPoint/ODP speaker notes toggle with RTL support.
- R8 minification, resource shrinking, adaptive/monochrome launcher icons, Material 3 UI, and categorized Settings.
