package com.example.core.model

import kotlinx.serialization.Serializable

enum class DocumentCategory(
    val displayLabel: String,
    val badgeLabel: String
) {
    PDF("PDF", "PDF"),
    WORD("Word & RTF", "DOC"),
    SPREADSHEET("Spreadsheets", "XLS"),
    PRESENTATION("Presentations", "PPT"),
    OPENDOCUMENT("OpenDocument", "ODF"),
    TEXT("Text", "TXT"),
    MARKDOWN("Markdown", "MD"),
    WEB("Web", "HTML"),
    STRUCTURED_DATA("Structured Data", "DATA"),
    CONFIGURATION("Configuration", "CFG"),
    SOURCE_CODE("Source Code", "CODE"),
    SCRIPT("Scripts", "SH"),
    BUILD_FILE("Build Files", "BUILD"),
    OTHER_TEXT("Other Text", "TEXT"),
    EBOOK("E-books", "EPUB"),
    UNSUPPORTED("Unsupported", "BIN")
}

enum class DocumentFormat(
    val id: String,
    val displayName: String,
    val shortBadge: String,
    val category: DocumentCategory,
    val extensions: Set<String>,
    val mimeTypes: Set<String>,
    val exactFileNames: Set<String> = emptySet(),
    val textMateScope: String? = null
) {
    PDF(
        id = "pdf",
        displayName = "PDF Document",
        shortBadge = "PDF",
        category = DocumentCategory.PDF,
        extensions = setOf("pdf"),
        mimeTypes = setOf("application/pdf")
    ),
    DOC(
        id = "doc",
        displayName = "Word 97–2003",
        shortBadge = "DOC",
        category = DocumentCategory.WORD,
        extensions = setOf("doc"),
        mimeTypes = setOf("application/msword")
    ),
    DOCX(
        id = "docx",
        displayName = "Word Document",
        shortBadge = "DOCX",
        category = DocumentCategory.WORD,
        extensions = setOf("docx"),
        mimeTypes = setOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
    ),
    RTF(
        id = "rtf",
        displayName = "Rich Text Format",
        shortBadge = "RTF",
        category = DocumentCategory.WORD,
        extensions = setOf("rtf"),
        mimeTypes = setOf("application/rtf", "text/rtf")
    ),
    XLS(
        id = "xls",
        displayName = "Excel 97–2003",
        shortBadge = "XLS",
        category = DocumentCategory.SPREADSHEET,
        extensions = setOf("xls"),
        mimeTypes = setOf("application/vnd.ms-excel")
    ),
    XLSX(
        id = "xlsx",
        displayName = "Excel Workbook",
        shortBadge = "XLSX",
        category = DocumentCategory.SPREADSHEET,
        extensions = setOf("xlsx"),
        mimeTypes = setOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ),
    CSV(
        id = "csv",
        displayName = "CSV Table",
        shortBadge = "CSV",
        category = DocumentCategory.SPREADSHEET,
        extensions = setOf("csv"),
        mimeTypes = setOf("text/csv", "text/comma-separated-values", "application/csv")
    ),
    TSV(
        id = "tsv",
        displayName = "TSV Table",
        shortBadge = "TSV",
        category = DocumentCategory.SPREADSHEET,
        extensions = setOf("tsv"),
        mimeTypes = setOf("text/tab-separated-values")
    ),
    PPT(
        id = "ppt",
        displayName = "PowerPoint 97–2003",
        shortBadge = "PPT",
        category = DocumentCategory.PRESENTATION,
        extensions = setOf("ppt"),
        mimeTypes = setOf("application/vnd.ms-powerpoint")
    ),
    PPTX(
        id = "pptx",
        displayName = "PowerPoint Presentation",
        shortBadge = "PPTX",
        category = DocumentCategory.PRESENTATION,
        extensions = setOf("pptx"),
        mimeTypes = setOf("application/vnd.openxmlformats-officedocument.presentationml.presentation")
    ),
    ODT(
        id = "odt",
        displayName = "OpenDocument Text",
        shortBadge = "ODT",
        category = DocumentCategory.OPENDOCUMENT,
        extensions = setOf("odt"),
        mimeTypes = setOf("application/vnd.oasis.opendocument.text")
    ),
    ODS(
        id = "ods",
        displayName = "OpenDocument Spreadsheet",
        shortBadge = "ODS",
        category = DocumentCategory.OPENDOCUMENT,
        extensions = setOf("ods"),
        mimeTypes = setOf("application/vnd.oasis.opendocument.spreadsheet")
    ),
    ODP(
        id = "odp",
        displayName = "OpenDocument Presentation",
        shortBadge = "ODP",
        category = DocumentCategory.OPENDOCUMENT,
        extensions = setOf("odp"),
        mimeTypes = setOf("application/vnd.oasis.opendocument.presentation")
    ),
    EPUB(
        id = "epub",
        displayName = "EPUB E-book",
        shortBadge = "EPUB",
        category = DocumentCategory.EBOOK,
        extensions = setOf("epub"),
        mimeTypes = setOf("application/epub+zip")
    ),
    MARKDOWN(
        id = "markdown",
        displayName = "Markdown",
        shortBadge = "MD",
        category = DocumentCategory.MARKDOWN,
        extensions = setOf("md", "markdown"),
        mimeTypes = setOf("text/markdown", "text/x-markdown"),
        textMateScope = "text.html.markdown"
    ),
    HTML(
        id = "html",
        displayName = "HTML Document",
        shortBadge = "HTML",
        category = DocumentCategory.WEB,
        extensions = setOf("html", "htm"),
        mimeTypes = setOf("text/html", "application/xhtml+xml"),
        textMateScope = "text.html.basic"
    ),
    CSS(
        id = "css",
        displayName = "CSS Stylesheet",
        shortBadge = "CSS",
        category = DocumentCategory.WEB,
        extensions = setOf("css"),
        mimeTypes = setOf("text/css"),
        textMateScope = "source.css"
    ),
    JSON(
        id = "json",
        displayName = "JSON Data",
        shortBadge = "JSON",
        category = DocumentCategory.STRUCTURED_DATA,
        extensions = setOf("json"),
        mimeTypes = setOf("application/json", "text/json"),
        textMateScope = "source.json"
    ),
    JSONL(
        id = "jsonl",
        displayName = "JSON Lines",
        shortBadge = "JSONL",
        category = DocumentCategory.STRUCTURED_DATA,
        extensions = setOf("jsonl", "ndjson"),
        mimeTypes = setOf("application/x-ndjson", "application/jsonl"),
        textMateScope = "source.json"
    ),
    XML(
        id = "xml",
        displayName = "XML Document",
        shortBadge = "XML",
        category = DocumentCategory.STRUCTURED_DATA,
        extensions = setOf("xml"),
        mimeTypes = setOf("application/xml", "text/xml"),
        textMateScope = "text.xml"
    ),
    YAML(
        id = "yaml",
        displayName = "YAML Document",
        shortBadge = "YAML",
        category = DocumentCategory.STRUCTURED_DATA,
        extensions = setOf("yaml", "yml"),
        mimeTypes = setOf("application/yaml", "text/yaml", "application/x-yaml", "text/x-yaml"),
        textMateScope = "source.yaml"
    ),
    TOML(
        id = "toml",
        displayName = "TOML Document",
        shortBadge = "TOML",
        category = DocumentCategory.STRUCTURED_DATA,
        extensions = setOf("toml"),
        mimeTypes = setOf("application/toml", "text/toml"),
        textMateScope = "source.ini"
    ),
    CONFIG(
        id = "config",
        displayName = "Configuration",
        shortBadge = "CFG",
        category = DocumentCategory.CONFIGURATION,
        extensions = setOf("ini", "cfg", "conf", "properties", "env"),
        mimeTypes = setOf("text/x-properties", "text/x-ini"),
        textMateScope = "source.ini"
    ),
    PLAIN_TEXT(
        id = "txt",
        displayName = "Plain Text",
        shortBadge = "TXT",
        category = DocumentCategory.TEXT,
        extensions = setOf("txt", "log", "readme", "license"),
        mimeTypes = setOf("text/plain"),
        exactFileNames = setOf("readme", "license", "copying", "notice", "changelog"),
        textMateScope = "text.plain"
    ),
    C_CPP(
        id = "cpp",
        displayName = "C / C++ Source",
        shortBadge = "C++",
        category = DocumentCategory.SOURCE_CODE,
        extensions = setOf("c", "h", "cpp", "cc", "cxx", "hpp"),
        mimeTypes = setOf("text/x-c", "text/x-c++src", "text/x-csrc", "text/x-chdr"),
        textMateScope = "source.cpp"
    ),
    JAVA(
        id = "java",
        displayName = "Java Source",
        shortBadge = "JAVA",
        category = DocumentCategory.SOURCE_CODE,
        extensions = setOf("java"),
        mimeTypes = setOf("text/x-java-source", "text/x-java"),
        textMateScope = "source.java"
    ),
    KOTLIN(
        id = "kotlin",
        displayName = "Kotlin Source",
        shortBadge = "KT",
        category = DocumentCategory.SOURCE_CODE,
        extensions = setOf("kt", "kts"),
        mimeTypes = setOf("text/x-kotlin"),
        textMateScope = "source.kotlin"
    ),
    PYTHON(
        id = "python",
        displayName = "Python Source",
        shortBadge = "PY",
        category = DocumentCategory.SOURCE_CODE,
        extensions = setOf("py"),
        mimeTypes = setOf("text/x-python", "application/x-python-code"),
        textMateScope = "source.python"
    ),
    JAVASCRIPT_TYPESCRIPT(
        id = "jsts",
        displayName = "JS / TS Source",
        shortBadge = "JS/TS",
        category = DocumentCategory.SOURCE_CODE,
        extensions = setOf("js", "mjs", "cjs", "ts", "jsx", "tsx", "vue", "svelte"),
        mimeTypes = setOf("application/javascript", "text/javascript", "application/typescript", "text/typescript"),
        textMateScope = "source.js"
    ),
    SQL(
        id = "sql",
        displayName = "SQL Script",
        shortBadge = "SQL",
        category = DocumentCategory.SOURCE_CODE,
        extensions = setOf("sql"),
        mimeTypes = setOf("application/sql", "text/x-sql"),
        textMateScope = "source.sql"
    ),
    OTHER_CODE(
        id = "code",
        displayName = "Source Code",
        shortBadge = "CODE",
        category = DocumentCategory.SOURCE_CODE,
        extensions = setOf(
            "php", "cs", "rs", "go", "dart", "swift", "rb", "lua", "r", "m",
            "scala", "groovy", "gradle", "asm"
        ),
        mimeTypes = setOf("text/x-php", "text/x-go", "text/x-rust", "text/x-ruby", "text/x-swift", "text/x-scala"),
        textMateScope = "source.kotlin"
    ),
    SCRIPT(
        id = "script",
        displayName = "Shell / Script",
        shortBadge = "SH",
        category = DocumentCategory.SCRIPT,
        extensions = setOf("sh", "bash", "bat", "cmd", "ps1"),
        mimeTypes = setOf("application/x-sh", "text/x-shellscript", "application/x-bat"),
        textMateScope = "source.shell"
    ),
    BUILD_FILE(
        id = "build",
        displayName = "Build Configuration",
        shortBadge = "BUILD",
        category = DocumentCategory.BUILD_FILE,
        extensions = setOf("gitignore", "editorconfig", "cmake"),
        mimeTypes = emptySet(),
        exactFileNames = setOf("dockerfile", "makefile", "cmakelists.txt", ".gitignore", ".editorconfig"),
        textMateScope = "source.shell"
    ),
    OTHER_TEXT(
        id = "other_text",
        displayName = "Text / Diff / Subtitles",
        shortBadge = "TEXT",
        category = DocumentCategory.OTHER_TEXT,
        extensions = setOf("tex", "bib", "srt", "vtt", "diff", "patch"),
        mimeTypes = setOf("text/x-diff", "text/vtt", "application/x-subrip", "application/x-tex"),
        textMateScope = "source.diff"
    ),
    UNSUPPORTED(
        id = "unsupported",
        displayName = "Unsupported Binary",
        shortBadge = "BIN",
        category = DocumentCategory.UNSUPPORTED,
        extensions = emptySet(),
        mimeTypes = emptySet()
    );

    companion object {
        fun fromId(id: String): DocumentFormat =
            entries.firstOrNull { it.id == id } ?: UNSUPPORTED
    }
}

@Serializable
data class DocumentSource(
    val uriString: String,
    val displayName: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val lastModifiedMillis: Long = 0L,
    val isPersistable: Boolean = false
)

@Serializable
data class RendererCapabilities(
    val supportsPageNavigation: Boolean = false,
    val supportsContinuousScroll: Boolean = false,
    val supportsZoom: Boolean = false,
    val supportsSearch: Boolean = false,
    val supportsTextSelection: Boolean = false,
    val supportsThumbnails: Boolean = false,
    val supportsSpeakerNotes: Boolean = false,
    val supportsPrint: Boolean = false,
    val supportsGoToLine: Boolean = false,
    val supportsWordWrap: Boolean = false,
    val supportsSheetTabs: Boolean = false,
    val supportsTreeView: Boolean = false,
    val supportsSourceToggle: Boolean = false,
    val supportsTableOfContents: Boolean = false,
    val supportsEncodingSelection: Boolean = false
)

@Serializable
data class ReadingPosition(
    val pageIndex: Int = 0,
    val scrollOffset: Int = 0,
    val lineNumber: Int = 1,
    val sheetIndex: Int = 0,
    val locatorJson: String? = null,
    val zoomFactor: Float = 1f,
    val speakerNotesEnabled: Boolean = false
)

data class DocumentMetadataInfo(
    val displayName: String,
    val uriString: String,
    val format: DocumentFormat,
    val detectedMimeType: String?,
    val detectionReason: String,
    val sizeBytes: Long,
    val pageCount: Int? = null,
    val encoding: String? = null,
    val isLargeFileMode: Boolean = false,
    val extraDetails: Map<String, String> = emptyMap()
)

enum class SortOrder(val label: String) {
    LAST_OPENED("Last opened"),
    NAME_ASC("Name (A–Z)"),
    SIZE_DESC("Size (largest)"),
    TYPE("File type")
}

enum class ViewMode {
    LIST,
    GRID
}

enum class SupportLevel(val label: String) {
    TESTED("Tested"),
    PARTIAL("Partial"),
    BLOCKED("Blocked (Native Office)"),
    UNSUPPORTED("Unsupported")
}
