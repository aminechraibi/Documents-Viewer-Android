package com.example.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "recent_documents")
data class RecentDocumentEntity(
    @PrimaryKey val uriString: String,
    val displayName: String,
    val mimeType: String?,
    val formatId: String,
    val sizeBytes: Long,
    val lastOpenedMillis: Long,
    val pageIndex: Int = 0,
    val scrollOffset: Int = 0,
    val lineNumber: Int = 1,
    val sheetIndex: Int = 0,
    val locatorJson: String? = null,
    val zoomFactor: Float = 1f,
    val speakerNotesEnabled: Boolean = false
)

@Entity(tableName = "favorite_documents")
data class FavoriteDocumentEntity(
    @PrimaryKey val uriString: String,
    val displayName: String,
    val mimeType: String?,
    val formatId: String,
    val sizeBytes: Long,
    val addedMillis: Long
)

@Entity(
    tableName = "bookmarks",
    indices = [Index(value = ["uriString"])]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uriString: String,
    val label: String,
    val pageIndex: Int = 0,
    val scrollOffset: Int = 0,
    val lineNumber: Int = 1,
    val sheetIndex: Int = 0,
    val locatorJson: String? = null,
    val createdMillis: Long
)

@Entity(tableName = "authorized_folders")
data class AuthorizedFolderEntity(
    @PrimaryKey val treeUriString: String,
    val displayName: String,
    val addedMillis: Long,
    val lastScannedMillis: Long = 0L,
    val documentCount: Int = 0
)
