package com.example.core.storage

import android.content.Context
import android.net.Uri
import android.os.StatFs
import com.example.core.security.UriSecurityValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Manages optional, user-approved private copies of temporary shared documents
 * (e.g. files opened from WhatsApp/email via non-persistable content:// grants).
 */
class LocalCopyManager(private val context: Context) {
    private val savedDir: File by lazy {
        File(context.filesDir, SAVED_DIR_NAME).apply { mkdirs() }
    }

    fun isSavedCopyUri(uriString: String): Boolean {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
        if (uri.scheme != "file") return false
        val path = uri.path ?: return false
        val file = File(path)
        return UriSecurityValidator.isSafeCacheChild(savedDir, file)
    }

    suspend fun saveCopy(
        sourceUri: Uri,
        displayName: String,
        expectedSizeBytes: Long,
        maxBytes: Long = DEFAULT_MAX_COPY_BYTES
    ): File = withContext(Dispatchers.IO) {
        if (expectedSizeBytes > 0 && expectedSizeBytes > maxBytes) {
            throw InsufficientStorageException(
                "This file (${expectedSizeBytes / (1024 * 1024)} MiB) exceeds the ${maxBytes / (1024 * 1024)} MiB local copy limit."
            )
        }
        savedDir.mkdirs()
        val statFs = runCatching { StatFs(savedDir.absolutePath) }.getOrNull()
        val availableBytes = if (statFs != null && statFs.totalBytes > 0L) {
            statFs.availableBytes
        } else {
            Long.MAX_VALUE
        }
        val minRequired = if (expectedSizeBytes > 0) {
            expectedSizeBytes + (16L * 1024L * 1024L)
        } else {
            32L * 1024L * 1024L
        }
        if (availableBytes < minRequired) {
            throw InsufficientStorageException("Not enough free device storage to save a local copy.")
        }

        val rawExt = displayName.substringAfterLast('.', missingDelimiterValue = "")
            .lowercase()
            .filter { it.isLetterOrDigit() }
            .take(10)
            .ifEmpty { "bin" }
        val target = File(savedDir, "copy_${UUID.randomUUID()}.$rawExt")
        if (!UriSecurityValidator.isSafeCacheChild(savedDir, target)) {
            throw SecurityException("Invalid local copy destination path")
        }

        var copied = 0L
        try {
            val stream = context.contentResolver.openInputStream(sourceUri)
                ?: throw IOException("Unable to read the shared file to save a copy.")
            stream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        copied += read
                        if (copied > maxBytes) {
                            throw InsufficientStorageException(
                                "File exceeded the ${maxBytes / (1024 * 1024)} MiB local copy limit."
                            )
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (copied == 0L) {
                target.delete()
                throw IOException("Shared file appears to be empty.")
            }
            target
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    fun deleteIfSavedCopy(uriString: String): Boolean {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
        if (uri.scheme != "file") return false
        val path = uri.path ?: return false
        val file = File(path)
        if (!UriSecurityValidator.isSafeCacheChild(savedDir, file)) return false
        return file.exists() && file.delete()
    }

    fun clearAllSavedCopies() {
        if (!savedDir.exists()) return
        savedDir.listFiles()?.forEach { child ->
            if (UriSecurityValidator.isSafeCacheChild(savedDir, child)) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    fun getSavedCopiesUsageBytes(): Long {
        if (!savedDir.exists()) return 0L
        return savedDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
    }

    companion object {
        const val SAVED_DIR_NAME = "saved_copies"
        const val DEFAULT_MAX_COPY_BYTES = 100L * 1024L * 1024L
    }
}
