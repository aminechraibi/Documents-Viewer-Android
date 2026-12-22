package com.example.core.database

import com.example.core.model.AuthorizedFolderItem
import com.example.core.model.BookmarkEntry
import com.example.core.model.DocumentFormat
import com.example.core.model.DocumentSource
import com.example.core.model.FavoriteDocumentItem
import com.example.core.model.ReadingPosition
import com.example.core.model.RecentDocumentItem
import com.example.core.storage.SafDocumentHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import androidx.room.withTransaction

data class LibraryBackupData(
    val recents: List<RecentDocumentEntity>,
    val favorites: List<FavoriteDocumentEntity>,
    val bookmarks: List<BookmarkEntity>,
    val folders: List<AuthorizedFolderEntity>
)

class DocumentLibraryRepository(
    private val database: AppDatabase,
    private val safHelper: SafDocumentHelper
) {
    private val recentDao = database.recentDocumentDao()
    private val favoriteDao = database.favoriteDocumentDao()
    private val bookmarkDao = database.bookmarkDao()
    private val folderDao = database.authorizedFolderDao()

    val recentDocumentsFlow: Flow<List<RecentDocumentItem>> = combine(
        recentDao.observeAll(),
        favoriteDao.observeAll()
    ) { recents, favorites ->
        val favUris = favorites.mapTo(hashSetOf()) { it.uriString }
        recents.map { entity ->
            RecentDocumentItem(
                uriString = entity.uriString,
                displayName = entity.displayName,
                mimeType = entity.mimeType,
                format = DocumentFormat.fromId(entity.formatId),
                sizeBytes = entity.sizeBytes,
                lastOpenedMillis = entity.lastOpenedMillis,
                readingPosition = ReadingPosition(
                    pageIndex = entity.pageIndex,
                    scrollOffset = entity.scrollOffset,
                    lineNumber = entity.lineNumber,
                    sheetIndex = entity.sheetIndex,
                    locatorJson = entity.locatorJson,
                    zoomFactor = entity.zoomFactor,
                    speakerNotesEnabled = entity.speakerNotesEnabled
                ),
                isFavorite = entity.uriString in favUris,
                hasValidGrant = safHelper.hasReadAccess(entity.uriString)
            )
        }
    }.flowOn(Dispatchers.IO)

    val favoriteDocumentsFlow: Flow<List<FavoriteDocumentItem>> =
        favoriteDao.observeAll().map { entities ->
            entities.map { entity ->
                FavoriteDocumentItem(
                    uriString = entity.uriString,
                    displayName = entity.displayName,
                    mimeType = entity.mimeType,
                    format = DocumentFormat.fromId(entity.formatId),
                    sizeBytes = entity.sizeBytes,
                    addedMillis = entity.addedMillis,
                    hasValidGrant = safHelper.hasReadAccess(entity.uriString)
                )
            }
        }.flowOn(Dispatchers.IO)

    val authorizedFoldersFlow: Flow<List<AuthorizedFolderItem>> =
        folderDao.observeAll().map { entities ->
            entities.map { entity ->
                AuthorizedFolderItem(
                    treeUriString = entity.treeUriString,
                    displayName = entity.displayName,
                    addedMillis = entity.addedMillis,
                    lastScannedMillis = entity.lastScannedMillis,
                    documentCount = entity.documentCount,
                    hasValidGrant = true
                )
            }
        }

    fun observeIsFavorite(uriString: String): Flow<Boolean> =
        favoriteDao.observeIsFavorite(uriString)

    fun observeBookmarks(uriString: String): Flow<List<BookmarkEntry>> =
        bookmarkDao.observeForDocument(uriString).map { list ->
            list.map { entity ->
                BookmarkEntry(
                    id = entity.id,
                    uriString = entity.uriString,
                    label = entity.label,
                    position = ReadingPosition(
                        pageIndex = entity.pageIndex,
                        scrollOffset = entity.scrollOffset,
                        lineNumber = entity.lineNumber,
                        sheetIndex = entity.sheetIndex,
                        locatorJson = entity.locatorJson
                    ),
                    createdMillis = entity.createdMillis
                )
            }
        }

    suspend fun getSavedPosition(uriString: String): ReadingPosition? {
        val existing = recentDao.getByUri(uriString) ?: return null
        return ReadingPosition(
            pageIndex = existing.pageIndex,
            scrollOffset = existing.scrollOffset,
            lineNumber = existing.lineNumber,
            sheetIndex = existing.sheetIndex,
            locatorJson = existing.locatorJson,
            zoomFactor = existing.zoomFactor,
            speakerNotesEnabled = existing.speakerNotesEnabled
        )
    }

    suspend fun recordOpenedDocument(
        source: DocumentSource,
        format: DocumentFormat,
        saveToHistory: Boolean
    ) {
        if (!saveToHistory) return
        val existing = recentDao.getByUri(source.uriString)
        recentDao.upsert(
            RecentDocumentEntity(
                uriString = source.uriString,
                displayName = source.displayName,
                mimeType = source.mimeType,
                formatId = format.id,
                sizeBytes = source.sizeBytes,
                lastOpenedMillis = System.currentTimeMillis(),
                pageIndex = existing?.pageIndex ?: 0,
                scrollOffset = existing?.scrollOffset ?: 0,
                lineNumber = existing?.lineNumber ?: 1,
                sheetIndex = existing?.sheetIndex ?: 0,
                locatorJson = existing?.locatorJson,
                zoomFactor = existing?.zoomFactor ?: 1f,
                speakerNotesEnabled = existing?.speakerNotesEnabled ?: false
            )
        )
    }

    suspend fun updateReadingPosition(uriString: String, position: ReadingPosition) {
        recentDao.updateReadingPosition(
            uriString = uriString,
            pageIndex = position.pageIndex,
            scrollOffset = position.scrollOffset,
            lineNumber = position.lineNumber,
            sheetIndex = position.sheetIndex,
            locatorJson = position.locatorJson,
            zoomFactor = position.zoomFactor,
            speakerNotesEnabled = position.speakerNotesEnabled,
            timestamp = System.currentTimeMillis()
        )
    }

    suspend fun toggleFavorite(source: DocumentSource, format: DocumentFormat): Boolean {
        val currentlyFav = favoriteDao.isFavorite(source.uriString)
        if (currentlyFav) {
            favoriteDao.deleteByUri(source.uriString)
            return false
        } else {
            favoriteDao.upsert(
                FavoriteDocumentEntity(
                    uriString = source.uriString,
                    displayName = source.displayName,
                    mimeType = source.mimeType,
                    formatId = format.id,
                    sizeBytes = source.sizeBytes,
                    addedMillis = System.currentTimeMillis()
                )
            )
            return true
        }
    }

    suspend fun setFavorite(uriString: String, displayName: String, mimeType: String?, format: DocumentFormat, sizeBytes: Long, makeFavorite: Boolean) {
        if (makeFavorite) {
            favoriteDao.upsert(
                FavoriteDocumentEntity(
                    uriString = uriString,
                    displayName = displayName,
                    mimeType = mimeType,
                    formatId = format.id,
                    sizeBytes = sizeBytes,
                    addedMillis = System.currentTimeMillis()
                )
            )
        } else {
            favoriteDao.deleteByUri(uriString)
        }
    }

    suspend fun removeFavorite(uriString: String) {
        favoriteDao.deleteByUri(uriString)
    }

    suspend fun removeRecent(uriString: String) {
        recentDao.deleteByUri(uriString)
    }

    suspend fun addBookmark(uriString: String, label: String, position: ReadingPosition) {
        bookmarkDao.insert(
            BookmarkEntity(
                uriString = uriString,
                label = label,
                pageIndex = position.pageIndex,
                scrollOffset = position.scrollOffset,
                lineNumber = position.lineNumber,
                sheetIndex = position.sheetIndex,
                locatorJson = position.locatorJson,
                createdMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun removeBookmark(id: Long) {
        bookmarkDao.deleteById(id)
    }

    suspend fun addAuthorizedFolder(treeUriString: String, displayName: String) {
        folderDao.upsert(
            AuthorizedFolderEntity(
                treeUriString = treeUriString,
                displayName = displayName,
                addedMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun updateFolderScanSummary(treeUriString: String, count: Int) {
        folderDao.updateScanSummary(treeUriString, System.currentTimeMillis(), count)
    }

    suspend fun removeAuthorizedFolder(treeUriString: String) {
        folderDao.deleteByUri(treeUriString)
    }

    suspend fun clearHistory() {
        recentDao.clearAll()
    }

    suspend fun clearBookmarks() {
        bookmarkDao.clearAll()
    }

    suspend fun clearAllLocalData() {
        database.withTransaction {
            recentDao.clearAll()
            favoriteDao.clearAll()
            bookmarkDao.clearAll()
            folderDao.clearAll()
        }
    }

    suspend fun exportAllEntities(): LibraryBackupData {
        return LibraryBackupData(
            recents = recentDao.getAll(),
            favorites = favoriteDao.getAll(),
            bookmarks = bookmarkDao.getAll(),
            folders = folderDao.getAll()
        )
    }

    suspend fun restoreEntities(
        recents: List<RecentDocumentEntity>,
        favorites: List<FavoriteDocumentEntity>,
        bookmarks: List<BookmarkEntity>,
        folders: List<AuthorizedFolderEntity>
    ) {
        database.withTransaction {
            recentDao.clearAll()
            favoriteDao.clearAll()
            bookmarkDao.clearAll()
            folderDao.clearAll()
            recents.forEach { recentDao.upsert(it) }
            favorites.forEach { favoriteDao.upsert(it) }
            bookmarks.forEach { bookmarkDao.insert(it.copy(id = 0)) }
            folders.forEach { folderDao.upsert(it) }
        }
    }
}
