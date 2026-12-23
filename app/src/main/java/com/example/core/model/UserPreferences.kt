package com.example.core.model

enum class AppLanguage(val code: String, val label: String) {
    ENGLISH("en", "English"),
    FRENCH("fr", "Français"),
    ARABIC("ar", "العربية")
}

enum class ThemeMode(val label: String) {
    LIGHT("Light"),
    DARK("Dark"),
    SYSTEM("System default")
}

enum class OrientationPreference(val label: String) {
    AUTO("Follow device"),
    PORTRAIT("Portrait"),
    LANDSCAPE("Landscape")
}

enum class SyntaxThemePreference(val id: String, val label: String) {
    AUTO("auto", "Match app theme"),
    LIGHT("quietlight", "Quiet Light"),
    DARK("darcula", "Darcula Dark")
}

enum class ThumbnailQuality(val label: String, val scaleFactor: Float) {
    COMPACT("Compact (low RAM)", 0.25f),
    BALANCED("Balanced", 0.4f),
    SHARP("Sharp", 0.6f)
}

data class UserPreferences(
    val language: AppLanguage = AppLanguage.ENGLISH,
    val defaultSortOrder: SortOrder = SortOrder.LAST_OPENED,
    val defaultViewMode: ViewMode = ViewMode.LIST,
    val historyEnabled: Boolean = true,
    val askToSaveSharedCopy: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val useDynamicColor: Boolean = false,
    val fontScaleMultiplier: Float = 1.0f,
    val defaultZoom: Float = 1.0f,
    val orientationPreference: OrientationPreference = OrientationPreference.AUTO,
    val keepScreenAwake: Boolean = false,
    val restoreReadingPosition: Boolean = true,
    val speakerNotesDefaultOn: Boolean = false,
    val speakerNotesFontSizeSp: Int = 15,
    val syntaxTheme: SyntaxThemePreference = SyntaxThemePreference.AUTO,
    val showLineNumbers: Boolean = true,
    val wordWrap: Boolean = false,
    val tabWidth: Int = 4,
    val showWhitespace: Boolean = false,
    val codeFontSizeSp: Int = 14,
    val preferredEncoding: String = "AUTO",
    val memoryCacheLimitMb: Int = 32,
    val diskCacheLimitMb: Int = 128,
    val thumbnailQuality: ThumbnailQuality = ThumbnailQuality.BALANCED,
    val prefetchAdjacentPages: Boolean = true,
    val largeFileThresholdMb: Int = 2
)

data class RecentDocumentItem(
    val uriString: String,
    val displayName: String,
    val mimeType: String?,
    val format: DocumentFormat,
    val sizeBytes: Long,
    val lastOpenedMillis: Long,
    val readingPosition: ReadingPosition,
    val isFavorite: Boolean,
    val hasValidGrant: Boolean = true
)

data class FavoriteDocumentItem(
    val uriString: String,
    val displayName: String,
    val mimeType: String?,
    val format: DocumentFormat,
    val sizeBytes: Long,
    val addedMillis: Long,
    val hasValidGrant: Boolean = true
)

data class BookmarkEntry(
    val id: Long = 0,
    val uriString: String,
    val label: String,
    val position: ReadingPosition,
    val createdMillis: Long
)

data class AuthorizedFolderItem(
    val treeUriString: String,
    val displayName: String,
    val addedMillis: Long,
    val lastScannedMillis: Long,
    val documentCount: Int,
    val hasValidGrant: Boolean = true
)

data class FolderScannedDocument(
    val uriString: String,
    val displayName: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val format: DocumentFormat,
    val isFavorite: Boolean = false
)
