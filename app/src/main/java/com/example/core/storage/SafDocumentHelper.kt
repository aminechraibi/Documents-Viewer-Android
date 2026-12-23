package com.example.core.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContract
import androidx.documentfile.provider.DocumentFile
import com.example.core.model.DocumentSource
import com.example.core.model.FolderScannedDocument
import com.example.core.rendering.DocumentTypeDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

class OpenDocumentWithInitialUriContract : ActivityResultContract<Uri?, Uri?>() {
    override fun createIntent(context: Context, input: Uri?): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            if (input != null && input.scheme == ContentResolver.SCHEME_CONTENT) {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, input)
            }
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
    }
}

class SafDocumentHelper(
    private val context: Context,
    private val typeDetector: DocumentTypeDetector
) {
    fun resolveDocumentSource(uri: Uri, intentFlags: Int = 0): DocumentSource? {
        val resolver = context.contentResolver
        var displayName: String? = null
        var sizeBytes = -1L

        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val file = uri.path?.let { File(it) } ?: return null
            if (!file.exists() || !file.canRead()) return null
            return DocumentSource(
                uriString = uri.toString(),
                displayName = file.name,
                mimeType = resolver.getType(uri),
                sizeBytes = file.length(),
                lastModifiedMillis = file.lastModified(),
                isPersistable = false
            )
        }

        try {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: SecurityException) {
            return null
        } catch (_: Exception) {
            // Fall through to path fallback if stream is still readable
        }

        val resolvedName = displayName?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "document"

        val persistable = tryTakePersistableReadPermission(uri, intentFlags)
        val mime = runCatching { resolver.getType(uri) }.getOrNull()

        return DocumentSource(
            uriString = uri.toString(),
            displayName = resolvedName,
            mimeType = mime,
            sizeBytes = sizeBytes,
            lastModifiedMillis = System.currentTimeMillis(),
            isPersistable = persistable
        )
    }

    fun tryTakePersistableReadPermission(uri: Uri, intentFlags: Int = 0): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        val hasPersistedAlready = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission
        }
        if (hasPersistedAlready) return true
        val canPersist = (intentFlags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0 ||
            intentFlags == 0
        if (!canPersist) return false
        return try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            true
        } catch (_: SecurityException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun hasReadAccess(uriString: String): Boolean {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val path = uri.path ?: return false
            val file = File(path)
            return file.exists() && file.canRead()
        }
        val afdReadable = try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
        if (afdReadable) return true
        // Some virtual/cloud providers (e.g. Google Drive pipes) reject AFD but allow streaming reads.
        return try {
            context.contentResolver.openInputStream(uri)?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    fun getTreeDisplayName(treeUri: Uri): String {
        return runCatching {
            DocumentFile.fromTreeUri(context, treeUri)?.name
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: treeUri.lastPathSegment ?: "Folder"
    }

    suspend fun scanFolderIncrementally(
        treeUri: Uri,
        maxFiles: Int = 500,
        onBatch: (List<FolderScannedDocument>) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext 0
        val queue = ArrayDeque<DocumentFile>()
        queue.addLast(root)
        var totalScanned = 0
        val batch = mutableListOf<FolderScannedDocument>()

        while (queue.isNotEmpty() && totalScanned < maxFiles) {
            coroutineContext.ensureActive()
            val current = queue.removeFirst()
            val children = try {
                current.listFiles()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyArray()
            }
            for (child in children) {
                coroutineContext.ensureActive()
                if (totalScanned >= maxFiles) break
                if (child.isDirectory) {
                    queue.addLast(child)
                } else if (child.isFile) {
                    val name = child.name ?: continue
                    val mime = child.type
                    val detection = typeDetector.detectQuick(name, mime)
                    batch.add(
                        FolderScannedDocument(
                            uriString = child.uri.toString(),
                            displayName = name,
                            mimeType = mime,
                            sizeBytes = child.length(),
                            lastModifiedMillis = child.lastModified(),
                            format = detection
                        )
                    )
                    totalScanned++
                    if (batch.size >= 15) {
                        onBatch(batch.toList())
                        batch.clear()
                    }
                }
            }
        }
        if (batch.isNotEmpty()) {
            onBatch(batch.toList())
        }
        totalScanned
    }
}
