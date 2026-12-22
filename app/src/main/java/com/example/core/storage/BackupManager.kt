package com.example.core.storage

import android.content.Context
import android.net.Uri
import com.example.core.database.AuthorizedFolderEntity
import com.example.core.database.BookmarkEntity
import com.example.core.database.DocumentLibraryRepository
import com.example.core.database.FavoriteDocumentEntity
import com.example.core.database.RecentDocumentEntity
import com.example.core.model.AppLanguage
import com.example.core.model.DocumentFormat
import com.example.core.model.OrientationPreference
import com.example.core.model.SortOrder
import com.example.core.model.SyntaxThemePreference
import com.example.core.model.ThemeMode
import com.example.core.model.ThumbnailQuality
import com.example.core.model.UserPreferences
import com.example.core.model.ViewMode
import com.example.core.security.UriSecurityValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

data class BackupSnapshotSummary(
    val recentsCount: Int,
    val favoritesCount: Int,
    val bookmarksCount: Int,
    val foldersCount: Int
)

sealed class BackupImportResult {
    data class Success(val summary: BackupSnapshotSummary) : BackupImportResult()
    data class Error(val message: String) : BackupImportResult()
}

/**
 * Exports and imports local app settings, favorites, bookmarks, recents, and folder references
 * as validated JSON via Storage Access Framework. Credentials and document contents are excluded.
 */
class BackupManager(
    private val context: Context,
    private val preferencesRepository: UserPreferencesRepository,
    private val libraryRepository: DocumentLibraryRepository
) {
    suspend fun buildBackupJson(): String = withContext(Dispatchers.IO) {
        val prefs = preferencesRepository.preferencesFlow.first()
        val data = libraryRepository.exportAllEntities()

        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("appId", context.packageName)
            put("exportedAt", Instant.now().toString())
            put("preferences", encodePreferences(prefs))
            put("recents", encodeRecents(data.recents))
            put("favorites", encodeFavorites(data.favorites))
            put("bookmarks", encodeBookmarks(data.bookmarks))
            put("authorizedFolders", encodeFolders(data.folders))
        }
        root.toString(2)
    }

    suspend fun exportToUri(uri: Uri): Result<BackupSnapshotSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val data = libraryRepository.exportAllEntities()
            val json = buildBackupJson()
            context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: throw IllegalStateException("Unable to open destination file for backup.")
            BackupSnapshotSummary(
                recentsCount = data.recents.size,
                favoritesCount = data.favorites.size,
                bookmarksCount = data.bookmarks.size,
                foldersCount = data.folders.size
            )
        }
    }

    suspend fun importFromUri(uri: Uri): BackupImportResult = withContext(Dispatchers.IO) {
        try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_BACKUP_BYTES) {
                        return@withContext BackupImportResult.Error("Backup file exceeds the 5 MiB safety limit.")
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: return@withContext BackupImportResult.Error("Unable to open selected backup file.")

            importFromJson(String(bytes, Charsets.UTF_8))
        } catch (e: Exception) {
            BackupImportResult.Error("Failed to read backup file: ${e.message ?: "unknown error"}")
        }
    }

    suspend fun importFromJson(rawJson: String): BackupImportResult = withContext(Dispatchers.IO) {
        try {
            if (rawJson.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
                return@withContext BackupImportResult.Error("Backup data exceeds the 5 MiB safety limit.")
            }
            val root = JSONObject(rawJson)
            val schema = root.optInt("schemaVersion", -1)
            if (schema != SCHEMA_VERSION) {
                return@withContext BackupImportResult.Error("Unsupported backup schema version ($schema).")
            }
            val appId = root.optString("appId", "")
            if (appId.isNotEmpty() && appId != context.packageName) {
                return@withContext BackupImportResult.Error("Backup belongs to a different app ($appId).")
            }

            val prefsObj = root.optJSONObject("preferences")
            val parsedPrefs = prefsObj?.let { decodePreferences(it) }

            val recents = decodeRecents(root.optJSONArray("recents"))
            val favorites = decodeFavorites(root.optJSONArray("favorites"))
            val bookmarks = decodeBookmarks(root.optJSONArray("bookmarks"))
            val folders = decodeFolders(root.optJSONArray("authorizedFolders"))

            if (parsedPrefs != null) {
                preferencesRepository.update { parsedPrefs }
            }
            libraryRepository.restoreEntities(
                recents = recents,
                favorites = favorites,
                bookmarks = bookmarks,
                folders = folders
            )

            BackupImportResult.Success(
                BackupSnapshotSummary(
                    recentsCount = recents.size,
                    favoritesCount = favorites.size,
                    bookmarksCount = bookmarks.size,
                    foldersCount = folders.size
                )
            )
        } catch (e: Exception) {
            BackupImportResult.Error("Invalid backup JSON: ${e.message ?: "parse error"}")
        }
    }

    private fun encodePreferences(p: UserPreferences): JSONObject = JSONObject().apply {
        put("language", p.language.code)
        put("defaultSortOrder", p.defaultSortOrder.name)
        put("defaultViewMode", p.defaultViewMode.name)
        put("historyEnabled", p.historyEnabled)
        put("themeMode", p.themeMode.name)
        put("useDynamicColor", p.useDynamicColor)
        put("fontScaleMultiplier", p.fontScaleMultiplier.toDouble())
        put("defaultZoom", p.defaultZoom.toDouble())
        put("orientationPreference", p.orientationPreference.name)
        put("keepScreenAwake", p.keepScreenAwake)
        put("restoreReadingPosition", p.restoreReadingPosition)
        put("speakerNotesDefaultOn", p.speakerNotesDefaultOn)
        put("speakerNotesFontSizeSp", p.speakerNotesFontSizeSp)
        put("syntaxTheme", p.syntaxTheme.id)
        put("showLineNumbers", p.showLineNumbers)
        put("wordWrap", p.wordWrap)
        put("tabWidth", p.tabWidth)
        put("showWhitespace", p.showWhitespace)
        put("codeFontSizeSp", p.codeFontSizeSp)
        put("preferredEncoding", p.preferredEncoding)
        put("memoryCacheLimitMb", p.memoryCacheLimitMb)
        put("diskCacheLimitMb", p.diskCacheLimitMb)
        put("thumbnailQuality", p.thumbnailQuality.name)
        put("prefetchAdjacentPages", p.prefetchAdjacentPages)
        put("largeFileThresholdMb", p.largeFileThresholdMb)
    }

    private fun decodePreferences(obj: JSONObject): UserPreferences {
        val allowedEncodings = setOf("AUTO", "UTF-8", "UTF-16LE", "UTF-16BE", "ISO-8859-1", "windows-1252")
        val rawEncoding = obj.optString("preferredEncoding", "AUTO")
        return UserPreferences(
            language = obj.optString("language", "en").let { code ->
                AppLanguage.entries.firstOrNull { it.code == code } ?: AppLanguage.ENGLISH
            },
            defaultSortOrder = obj.optString("defaultSortOrder", SortOrder.LAST_OPENED.name).let {
                runCatching { SortOrder.valueOf(it) }.getOrDefault(SortOrder.LAST_OPENED)
            },
            defaultViewMode = obj.optString("defaultViewMode", ViewMode.LIST.name).let {
                runCatching { ViewMode.valueOf(it) }.getOrDefault(ViewMode.LIST)
            },
            historyEnabled = obj.optBoolean("historyEnabled", true),
            themeMode = obj.optString("themeMode", ThemeMode.LIGHT.name).let {
                runCatching { ThemeMode.valueOf(it) }.getOrDefault(ThemeMode.LIGHT)
            },
            useDynamicColor = obj.optBoolean("useDynamicColor", false),
            fontScaleMultiplier = obj.optDouble("fontScaleMultiplier", 1.0).toFloat().coerceIn(0.8f, 1.5f),
            defaultZoom = obj.optDouble("defaultZoom", 1.0).toFloat().coerceIn(0.75f, 3.0f),
            orientationPreference = obj.optString("orientationPreference", OrientationPreference.AUTO.name).let {
                runCatching { OrientationPreference.valueOf(it) }.getOrDefault(OrientationPreference.AUTO)
            },
            keepScreenAwake = obj.optBoolean("keepScreenAwake", false),
            restoreReadingPosition = obj.optBoolean("restoreReadingPosition", true),
            speakerNotesDefaultOn = obj.optBoolean("speakerNotesDefaultOn", false),
            speakerNotesFontSizeSp = obj.optInt("speakerNotesFontSizeSp", 15).coerceIn(11, 28),
            syntaxTheme = obj.optString("syntaxTheme", SyntaxThemePreference.AUTO.id).let { id ->
                SyntaxThemePreference.entries.firstOrNull { it.id == id } ?: SyntaxThemePreference.AUTO
            },
            showLineNumbers = obj.optBoolean("showLineNumbers", true),
            wordWrap = obj.optBoolean("wordWrap", false),
            tabWidth = obj.optInt("tabWidth", 4).coerceIn(2, 8),
            showWhitespace = obj.optBoolean("showWhitespace", false),
            codeFontSizeSp = obj.optInt("codeFontSizeSp", 14).coerceIn(10, 24),
            preferredEncoding = if (rawEncoding in allowedEncodings) rawEncoding else "AUTO",
            memoryCacheLimitMb = obj.optInt("memoryCacheLimitMb", 32).coerceIn(16, 128),
            diskCacheLimitMb = obj.optInt("diskCacheLimitMb", 128).coerceIn(32, 512),
            thumbnailQuality = obj.optString("thumbnailQuality", ThumbnailQuality.BALANCED.name).let {
                runCatching { ThumbnailQuality.valueOf(it) }.getOrDefault(ThumbnailQuality.BALANCED)
            },
            prefetchAdjacentPages = obj.optBoolean("prefetchAdjacentPages", true),
            largeFileThresholdMb = obj.optInt("largeFileThresholdMb", 2).coerceIn(1, 16)
        )
    }

    private fun encodeRecents(list: List<RecentDocumentEntity>): JSONArray = JSONArray().apply {
        list.forEach { e ->
            put(JSONObject().apply {
                put("uriString", e.uriString)
                put("displayName", e.displayName)
                if (e.mimeType != null) put("mimeType", e.mimeType)
                put("formatId", e.formatId)
                put("sizeBytes", e.sizeBytes)
                put("lastOpenedMillis", e.lastOpenedMillis)
                put("pageIndex", e.pageIndex)
                put("scrollOffset", e.scrollOffset)
                put("lineNumber", e.lineNumber)
                put("sheetIndex", e.sheetIndex)
                if (e.locatorJson != null) put("locatorJson", e.locatorJson)
                put("zoomFactor", e.zoomFactor.toDouble())
                put("speakerNotesEnabled", e.speakerNotesEnabled)
            })
        }
    }

    private fun decodeRecents(arr: JSONArray?): List<RecentDocumentEntity> {
        if (arr == null) return emptyList()
        val out = mutableListOf<RecentDocumentEntity>()
        val limit = arr.length().coerceAtMost(MAX_ITEMS_PER_LIST)
        for (i in 0 until limit) {
            val o = arr.optJSONObject(i) ?: continue
            val uriStr = o.optString("uriString", "").take(MAX_URI_LEN)
            if (!isSafeUriString(uriStr)) continue
            val displayName = o.optString("displayName", "").take(MAX_NAME_LEN)
            if (displayName.isBlank()) continue
            out.add(
                RecentDocumentEntity(
                    uriString = uriStr,
                    displayName = displayName,
                    mimeType = o.optNullableString("mimeType")?.take(128),
                    formatId = DocumentFormat.fromId(o.optString("formatId", "unknown")).id,
                    sizeBytes = o.optLong("sizeBytes", -1L).coerceAtLeast(-1L),
                    lastOpenedMillis = o.optLong("lastOpenedMillis", 0L).coerceAtLeast(0L),
                    pageIndex = o.optInt("pageIndex", 0).coerceAtLeast(0),
                    scrollOffset = o.optInt("scrollOffset", 0).coerceAtLeast(0),
                    lineNumber = o.optInt("lineNumber", 1).coerceAtLeast(1),
                    sheetIndex = o.optInt("sheetIndex", 0).coerceAtLeast(0),
                    locatorJson = o.optNullableString("locatorJson")?.take(4096),
                    zoomFactor = o.optDouble("zoomFactor", 1.0).toFloat().coerceIn(0.5f, 5.0f),
                    speakerNotesEnabled = o.optBoolean("speakerNotesEnabled", false)
                )
            )
        }
        return out
    }

    private fun encodeFavorites(list: List<FavoriteDocumentEntity>): JSONArray = JSONArray().apply {
        list.forEach { e ->
            put(JSONObject().apply {
                put("uriString", e.uriString)
                put("displayName", e.displayName)
                if (e.mimeType != null) put("mimeType", e.mimeType)
                put("formatId", e.formatId)
                put("sizeBytes", e.sizeBytes)
                put("addedMillis", e.addedMillis)
            })
        }
    }

    private fun decodeFavorites(arr: JSONArray?): List<FavoriteDocumentEntity> {
        if (arr == null) return emptyList()
        val out = mutableListOf<FavoriteDocumentEntity>()
        val limit = arr.length().coerceAtMost(MAX_ITEMS_PER_LIST)
        for (i in 0 until limit) {
            val o = arr.optJSONObject(i) ?: continue
            val uriStr = o.optString("uriString", "").take(MAX_URI_LEN)
            if (!isSafeUriString(uriStr)) continue
            val displayName = o.optString("displayName", "").take(MAX_NAME_LEN)
            if (displayName.isBlank()) continue
            out.add(
                FavoriteDocumentEntity(
                    uriString = uriStr,
                    displayName = displayName,
                    mimeType = o.optNullableString("mimeType")?.take(128),
                    formatId = DocumentFormat.fromId(o.optString("formatId", "unknown")).id,
                    sizeBytes = o.optLong("sizeBytes", -1L).coerceAtLeast(-1L),
                    addedMillis = o.optLong("addedMillis", 0L).coerceAtLeast(0L)
                )
            )
        }
        return out
    }

    private fun encodeBookmarks(list: List<BookmarkEntity>): JSONArray = JSONArray().apply {
        list.forEach { e ->
            put(JSONObject().apply {
                put("uriString", e.uriString)
                put("label", e.label)
                put("pageIndex", e.pageIndex)
                put("scrollOffset", e.scrollOffset)
                put("lineNumber", e.lineNumber)
                put("sheetIndex", e.sheetIndex)
                if (e.locatorJson != null) put("locatorJson", e.locatorJson)
                put("createdMillis", e.createdMillis)
            })
        }
    }

    private fun decodeBookmarks(arr: JSONArray?): List<BookmarkEntity> {
        if (arr == null) return emptyList()
        val out = mutableListOf<BookmarkEntity>()
        val limit = arr.length().coerceAtMost(MAX_ITEMS_PER_LIST)
        for (i in 0 until limit) {
            val o = arr.optJSONObject(i) ?: continue
            val uriStr = o.optString("uriString", "").take(MAX_URI_LEN)
            if (!isSafeUriString(uriStr)) continue
            val label = o.optString("label", "Bookmark").take(MAX_NAME_LEN)
            out.add(
                BookmarkEntity(
                    uriString = uriStr,
                    label = label.ifBlank { "Bookmark" },
                    pageIndex = o.optInt("pageIndex", 0).coerceAtLeast(0),
                    scrollOffset = o.optInt("scrollOffset", 0).coerceAtLeast(0),
                    lineNumber = o.optInt("lineNumber", 1).coerceAtLeast(1),
                    sheetIndex = o.optInt("sheetIndex", 0).coerceAtLeast(0),
                    locatorJson = o.optNullableString("locatorJson")?.take(4096),
                    createdMillis = o.optLong("createdMillis", 0L).coerceAtLeast(0L)
                )
            )
        }
        return out
    }

    private fun encodeFolders(list: List<AuthorizedFolderEntity>): JSONArray = JSONArray().apply {
        list.forEach { e ->
            put(JSONObject().apply {
                put("treeUriString", e.treeUriString)
                put("displayName", e.displayName)
                put("addedMillis", e.addedMillis)
                put("lastScannedMillis", e.lastScannedMillis)
                put("documentCount", e.documentCount)
            })
        }
    }

    private fun decodeFolders(arr: JSONArray?): List<AuthorizedFolderEntity> {
        if (arr == null) return emptyList()
        val out = mutableListOf<AuthorizedFolderEntity>()
        val limit = arr.length().coerceAtMost(MAX_ITEMS_PER_LIST)
        for (i in 0 until limit) {
            val o = arr.optJSONObject(i) ?: continue
            val uriStr = o.optString("treeUriString", "").take(MAX_URI_LEN)
            if (!isSafeUriString(uriStr)) continue
            val name = o.optString("displayName", "").take(MAX_NAME_LEN)
            if (name.isBlank()) continue
            out.add(
                AuthorizedFolderEntity(
                    treeUriString = uriStr,
                    displayName = name,
                    addedMillis = o.optLong("addedMillis", 0L).coerceAtLeast(0L),
                    lastScannedMillis = o.optLong("lastScannedMillis", 0L).coerceAtLeast(0L),
                    documentCount = o.optInt("documentCount", 0).coerceAtLeast(0)
                )
            )
        }
        return out
    }

    private fun isSafeUriString(uriStr: String): Boolean {
        if (uriStr.isBlank()) return false
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return false
        return UriSecurityValidator.isSupportedUri(uri)
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotEmpty() }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        private const val MAX_BACKUP_BYTES = 5 * 1024 * 1024
        private const val MAX_ITEMS_PER_LIST = 1000
        private const val MAX_URI_LEN = 2048
        private const val MAX_NAME_LEN = 256
    }
}
