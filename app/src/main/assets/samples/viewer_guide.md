# Documents Viewer — Inspection Guide

> **100% Offline & Read-Only** — Inspect PDFs, Markdown, HTML, structured data, spreadsheets, e-books, source code, and presentation notes directly on-device.

## Supported Inspection Modes

| Category | Formats | Key Features |
|---|---|---|
| PDF | `.pdf` | Page thumbnails, pinch zoom, text search, jump to page |
| E-books | `.epub` | Chapter TOC drawer, reflowable reader, font & theme |
| Presentations | `.pptx`, `.odp` | Slide navigation & synced Speaker Notes pane |
| Spreadsheets | `.csv`, `.tsv` | Header-frozen table, delimiter switch, cell search |
| Data & Config | `.json`, `.jsonl`, `.xml`, `.yaml`, `.toml` | Interactive collapsible Tree View & raw source toggle |
| Source Code | `.kt`, `.py`, `.js`, `.ts`, `.java`, `.sql` | TextMate highlighting, line numbers, sparse streaming |

## Quick Checklist

- [x] Tap any sample card on **Home** to open its native viewer
- [x] Use the **Search** icon inside the viewer to jump to matches
- [x] Star important files to pin them in **Favorites**
- [x] Add page, line, or chapter **Bookmarks** from the top bar

### Sample Code Snippet

```kotlin
sealed interface ViewerResult {
    data class Ready(val format: String, val readOnly: Boolean = true) : ViewerResult
    data class Error(val reason: String) : ViewerResult
}
```

~~Legacy cloud sync~~ is intentionally omitted — every byte stays locally on your device.
