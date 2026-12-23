package com.example.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.model.AppLanguage
import com.example.core.model.OrientationPreference
import com.example.core.model.SortOrder
import com.example.core.model.SyntaxThemePreference
import com.example.core.model.ThemeMode
import com.example.core.model.ThumbnailQuality
import com.example.core.model.UserPreferences
import com.example.core.model.ViewMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "documents_viewer_prefs")

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val DEFAULT_SORT = stringPreferencesKey("default_sort")
        val DEFAULT_VIEW_MODE = stringPreferencesKey("default_view_mode")
        val HISTORY_ENABLED = booleanPreferencesKey("history_enabled")
        val ASK_TO_SAVE_SHARED_COPY = booleanPreferencesKey("ask_to_save_shared_copy")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val DEFAULT_ZOOM = floatPreferencesKey("default_zoom")
        val ORIENTATION = stringPreferencesKey("orientation")
        val KEEP_AWAKE = booleanPreferencesKey("keep_awake")
        val RESTORE_POSITION = booleanPreferencesKey("restore_position")
        val SPEAKER_NOTES_DEFAULT = booleanPreferencesKey("speaker_notes_default")
        val SPEAKER_NOTES_FONT_SP = intPreferencesKey("speaker_notes_font_sp")
        val SYNTAX_THEME = stringPreferencesKey("syntax_theme")
        val SHOW_LINE_NUMBERS = booleanPreferencesKey("show_line_numbers")
        val WORD_WRAP = booleanPreferencesKey("word_wrap")
        val TAB_WIDTH = intPreferencesKey("tab_width")
        val SHOW_WHITESPACE = booleanPreferencesKey("show_whitespace")
        val CODE_FONT_SIZE_SP = intPreferencesKey("code_font_size_sp")
        val PREFERRED_ENCODING = stringPreferencesKey("preferred_encoding")
        val MEMORY_CACHE_MB = intPreferencesKey("memory_cache_mb")
        val DISK_CACHE_MB = intPreferencesKey("disk_cache_mb")
        val THUMBNAIL_QUALITY = stringPreferencesKey("thumbnail_quality")
        val PREFETCH_ADJACENT = booleanPreferencesKey("prefetch_adjacent")
        val LARGE_FILE_MB = intPreferencesKey("large_file_mb")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        UserPreferences(
            language = prefs[Keys.LANGUAGE]?.let { code ->
                AppLanguage.entries.firstOrNull { it.code == code }
            } ?: AppLanguage.ENGLISH,
            defaultSortOrder = prefs[Keys.DEFAULT_SORT]?.let { name ->
                runCatching { SortOrder.valueOf(name) }.getOrNull()
            } ?: SortOrder.LAST_OPENED,
            defaultViewMode = prefs[Keys.DEFAULT_VIEW_MODE]?.let { name ->
                runCatching { ViewMode.valueOf(name) }.getOrNull()
            } ?: ViewMode.LIST,
            historyEnabled = prefs[Keys.HISTORY_ENABLED] ?: true,
            askToSaveSharedCopy = prefs[Keys.ASK_TO_SAVE_SHARED_COPY] ?: true,
            themeMode = prefs[Keys.THEME_MODE]?.let { name ->
                runCatching { ThemeMode.valueOf(name) }.getOrNull()
            } ?: ThemeMode.LIGHT,
            useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: false,
            fontScaleMultiplier = prefs[Keys.FONT_SCALE] ?: 1.0f,
            defaultZoom = prefs[Keys.DEFAULT_ZOOM] ?: 1.0f,
            orientationPreference = prefs[Keys.ORIENTATION]?.let { name ->
                runCatching { OrientationPreference.valueOf(name) }.getOrNull()
            } ?: OrientationPreference.AUTO,
            keepScreenAwake = prefs[Keys.KEEP_AWAKE] ?: false,
            restoreReadingPosition = prefs[Keys.RESTORE_POSITION] ?: true,
            speakerNotesDefaultOn = prefs[Keys.SPEAKER_NOTES_DEFAULT] ?: false,
            speakerNotesFontSizeSp = prefs[Keys.SPEAKER_NOTES_FONT_SP] ?: 15,
            syntaxTheme = prefs[Keys.SYNTAX_THEME]?.let { id ->
                SyntaxThemePreference.entries.firstOrNull { it.id == id }
            } ?: SyntaxThemePreference.AUTO,
            showLineNumbers = prefs[Keys.SHOW_LINE_NUMBERS] ?: true,
            wordWrap = prefs[Keys.WORD_WRAP] ?: false,
            tabWidth = prefs[Keys.TAB_WIDTH] ?: 4,
            showWhitespace = prefs[Keys.SHOW_WHITESPACE] ?: false,
            codeFontSizeSp = prefs[Keys.CODE_FONT_SIZE_SP] ?: 14,
            preferredEncoding = prefs[Keys.PREFERRED_ENCODING] ?: "AUTO",
            memoryCacheLimitMb = prefs[Keys.MEMORY_CACHE_MB] ?: 32,
            diskCacheLimitMb = prefs[Keys.DISK_CACHE_MB] ?: 128,
            thumbnailQuality = prefs[Keys.THUMBNAIL_QUALITY]?.let { name ->
                runCatching { ThumbnailQuality.valueOf(name) }.getOrNull()
            } ?: ThumbnailQuality.BALANCED,
            prefetchAdjacentPages = prefs[Keys.PREFETCH_ADJACENT] ?: true,
            largeFileThresholdMb = prefs[Keys.LARGE_FILE_MB] ?: 2
        )
    }

    suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        context.dataStore.edit { prefs ->
            val current = UserPreferences(
                language = prefs[Keys.LANGUAGE]?.let { c -> AppLanguage.entries.firstOrNull { it.code == c } } ?: AppLanguage.ENGLISH,
                defaultSortOrder = prefs[Keys.DEFAULT_SORT]?.let { runCatching { SortOrder.valueOf(it) }.getOrNull() } ?: SortOrder.LAST_OPENED,
                defaultViewMode = prefs[Keys.DEFAULT_VIEW_MODE]?.let { runCatching { ViewMode.valueOf(it) }.getOrNull() } ?: ViewMode.LIST,
                historyEnabled = prefs[Keys.HISTORY_ENABLED] ?: true,
                askToSaveSharedCopy = prefs[Keys.ASK_TO_SAVE_SHARED_COPY] ?: true,
                themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.LIGHT,
                useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: false,
                fontScaleMultiplier = prefs[Keys.FONT_SCALE] ?: 1.0f,
                defaultZoom = prefs[Keys.DEFAULT_ZOOM] ?: 1.0f,
                orientationPreference = prefs[Keys.ORIENTATION]?.let { runCatching { OrientationPreference.valueOf(it) }.getOrNull() } ?: OrientationPreference.AUTO,
                keepScreenAwake = prefs[Keys.KEEP_AWAKE] ?: false,
                restoreReadingPosition = prefs[Keys.RESTORE_POSITION] ?: true,
                speakerNotesDefaultOn = prefs[Keys.SPEAKER_NOTES_DEFAULT] ?: false,
                speakerNotesFontSizeSp = prefs[Keys.SPEAKER_NOTES_FONT_SP] ?: 15,
                syntaxTheme = prefs[Keys.SYNTAX_THEME]?.let { id -> SyntaxThemePreference.entries.firstOrNull { it.id == id } } ?: SyntaxThemePreference.AUTO,
                showLineNumbers = prefs[Keys.SHOW_LINE_NUMBERS] ?: true,
                wordWrap = prefs[Keys.WORD_WRAP] ?: false,
                tabWidth = prefs[Keys.TAB_WIDTH] ?: 4,
                showWhitespace = prefs[Keys.SHOW_WHITESPACE] ?: false,
                codeFontSizeSp = prefs[Keys.CODE_FONT_SIZE_SP] ?: 14,
                preferredEncoding = prefs[Keys.PREFERRED_ENCODING] ?: "AUTO",
                memoryCacheLimitMb = prefs[Keys.MEMORY_CACHE_MB] ?: 32,
                diskCacheLimitMb = prefs[Keys.DISK_CACHE_MB] ?: 128,
                thumbnailQuality = prefs[Keys.THUMBNAIL_QUALITY]?.let { runCatching { ThumbnailQuality.valueOf(it) }.getOrNull() } ?: ThumbnailQuality.BALANCED,
                prefetchAdjacentPages = prefs[Keys.PREFETCH_ADJACENT] ?: true,
                largeFileThresholdMb = prefs[Keys.LARGE_FILE_MB] ?: 2
            )
            val updated = transform(current)
            prefs[Keys.LANGUAGE] = updated.language.code
            prefs[Keys.DEFAULT_SORT] = updated.defaultSortOrder.name
            prefs[Keys.DEFAULT_VIEW_MODE] = updated.defaultViewMode.name
            prefs[Keys.HISTORY_ENABLED] = updated.historyEnabled
            prefs[Keys.ASK_TO_SAVE_SHARED_COPY] = updated.askToSaveSharedCopy
            prefs[Keys.THEME_MODE] = updated.themeMode.name
            prefs[Keys.USE_DYNAMIC_COLOR] = updated.useDynamicColor
            prefs[Keys.FONT_SCALE] = updated.fontScaleMultiplier
            prefs[Keys.DEFAULT_ZOOM] = updated.defaultZoom
            prefs[Keys.ORIENTATION] = updated.orientationPreference.name
            prefs[Keys.KEEP_AWAKE] = updated.keepScreenAwake
            prefs[Keys.RESTORE_POSITION] = updated.restoreReadingPosition
            prefs[Keys.SPEAKER_NOTES_DEFAULT] = updated.speakerNotesDefaultOn
            prefs[Keys.SPEAKER_NOTES_FONT_SP] = updated.speakerNotesFontSizeSp
            prefs[Keys.SYNTAX_THEME] = updated.syntaxTheme.id
            prefs[Keys.SHOW_LINE_NUMBERS] = updated.showLineNumbers
            prefs[Keys.WORD_WRAP] = updated.wordWrap
            prefs[Keys.TAB_WIDTH] = updated.tabWidth
            prefs[Keys.SHOW_WHITESPACE] = updated.showWhitespace
            prefs[Keys.CODE_FONT_SIZE_SP] = updated.codeFontSizeSp
            prefs[Keys.PREFERRED_ENCODING] = updated.preferredEncoding
            prefs[Keys.MEMORY_CACHE_MB] = updated.memoryCacheLimitMb
            prefs[Keys.DISK_CACHE_MB] = updated.diskCacheLimitMb
            prefs[Keys.THUMBNAIL_QUALITY] = updated.thumbnailQuality.name
            prefs[Keys.PREFETCH_ADJACENT] = updated.prefetchAdjacentPages
            prefs[Keys.LARGE_FILE_MB] = updated.largeFileThresholdMb
        }
    }
}
