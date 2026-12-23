package com.example.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RecentDocumentDao {
    @Query("SELECT * FROM recent_documents ORDER BY lastOpenedMillis DESC")
    fun observeAll(): Flow<List<RecentDocumentEntity>>

    @Query("SELECT * FROM recent_documents ORDER BY lastOpenedMillis DESC")
    suspend fun getAll(): List<RecentDocumentEntity>

    @Query("SELECT * FROM recent_documents WHERE uriString = :uriString LIMIT 1")
    suspend fun getByUri(uriString: String): RecentDocumentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RecentDocumentEntity)

    @Query(
        """
        UPDATE recent_documents
        SET pageIndex = :pageIndex,
            scrollOffset = :scrollOffset,
            lineNumber = :lineNumber,
            sheetIndex = :sheetIndex,
            locatorJson = :locatorJson,
            zoomFactor = :zoomFactor,
            speakerNotesEnabled = :speakerNotesEnabled,
            lastOpenedMillis = :timestamp
        WHERE uriString = :uriString
        """
    )
    suspend fun updateReadingPosition(
        uriString: String,
        pageIndex: Int,
        scrollOffset: Int,
        lineNumber: Int,
        sheetIndex: Int,
        locatorJson: String?,
        zoomFactor: Float,
        speakerNotesEnabled: Boolean,
        timestamp: Long
    )

    @Query("DELETE FROM recent_documents WHERE uriString = :uriString")
    suspend fun deleteByUri(uriString: String)

    @Query("DELETE FROM recent_documents")
    suspend fun clearAll()
}

@Dao
interface FavoriteDocumentDao {
    @Query("SELECT * FROM favorite_documents ORDER BY addedMillis DESC")
    fun observeAll(): Flow<List<FavoriteDocumentEntity>>

    @Query("SELECT * FROM favorite_documents ORDER BY addedMillis DESC")
    suspend fun getAll(): List<FavoriteDocumentEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_documents WHERE uriString = :uriString)")
    fun observeIsFavorite(uriString: String): Flow<Boolean>

    @Query("SELECT * FROM favorite_documents WHERE uriString = :uriString LIMIT 1")
    suspend fun getByUri(uriString: String): FavoriteDocumentEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_documents WHERE uriString = :uriString)")
    suspend fun isFavorite(uriString: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FavoriteDocumentEntity)

    @Query("DELETE FROM favorite_documents WHERE uriString = :uriString")
    suspend fun deleteByUri(uriString: String)

    @Query("DELETE FROM favorite_documents")
    suspend fun clearAll()
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE uriString = :uriString ORDER BY createdMillis DESC")
    fun observeForDocument(uriString: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks ORDER BY createdMillis DESC")
    suspend fun getAll(): List<BookmarkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: BookmarkEntity): Long

    @Query("UPDATE bookmarks SET uriString = :newUri WHERE uriString = :oldUri")
    suspend fun updateUri(oldUri: String, newUri: String)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM bookmarks")
    suspend fun clearAll()
}

@Dao
interface AuthorizedFolderDao {
    @Query("SELECT * FROM authorized_folders ORDER BY addedMillis DESC")
    fun observeAll(): Flow<List<AuthorizedFolderEntity>>

    @Query("SELECT * FROM authorized_folders ORDER BY addedMillis DESC")
    suspend fun getAll(): List<AuthorizedFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AuthorizedFolderEntity)

    @Query("UPDATE authorized_folders SET lastScannedMillis = :scannedAt, documentCount = :count WHERE treeUriString = :treeUriString")
    suspend fun updateScanSummary(treeUriString: String, scannedAt: Long, count: Int)

    @Query("DELETE FROM authorized_folders WHERE treeUriString = :treeUriString")
    suspend fun deleteByUri(treeUriString: String)

    @Query("DELETE FROM authorized_folders")
    suspend fun clearAll()
}
