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

class InsufficientStorageException(message: String) : IOException(message)

class TempCacheManager(private val context: Context) {
    private val tempDir: File by lazy {
        File(context.cacheDir, "doc_viewer_temp").apply { mkdirs() }
    }

    @Volatile
    var diskCacheLimitBytes: Long = 128L * 1024L * 1024L

    fun cleanupStaleOnStartup() {
        val files = tempDir.listFiles() ?: return
        for (file in files) {
            runCatching { file.deleteRecursively() }
        }
    }

    fun getCurrentCacheUsageBytes(): Long {
        val files = tempDir.listFiles() ?: return 0L
        return files.sumOf { if (it.isFile) it.length() else 0L }
    }

    suspend fun clearAllCache() = withContext(Dispatchers.IO) {
        val files = tempDir.listFiles() ?: return@withContext
        for (file in files) {
            runCatching { file.deleteRecursively() }
        }
    }

    suspend fun copyUriToPrivateTempFile(
        uri: Uri,
        extensionHint: String,
        expectedSizeBytes: Long
    ): File = withContext(Dispatchers.IO) {
        val maxLimit = diskCacheLimitBytes
        if (expectedSizeBytes > 0 && expectedSizeBytes > maxLimit) {
            throw InsufficientStorageException(
                "Document (${expectedSizeBytes / (1024 * 1024)} MiB) exceeds private temporary cache quota (${maxLimit / (1024 * 1024)} MiB)."
            )
        }
        tempDir.mkdirs()
        val statFs = runCatching { StatFs(tempDir.absolutePath) }.getOrNull()
        val availableBytes = if (statFs != null && statFs.totalBytes > 0L) {
            statFs.availableBytes
        } else {
            Long.MAX_VALUE
        }
        val minimumRequired = if (expectedSizeBytes > 0) expectedSizeBytes + (16L * 1024L * 1024L) else 32L * 1024L * 1024L
        if (availableBytes < minimumRequired) {
            throw InsufficientStorageException("Insufficient free device storage for temporary seekable copy.")
        }

        evictIfNeeded(expectedSizeBytes.coerceAtLeast(1024L * 1024L))

        val safeExt = extensionHint.lowercase().filter { it.isLetterOrDigit() }.take(10).ifEmpty { "tmp" }
        val target = File(tempDir, "doc_${UUID.randomUUID()}.$safeExt")
        if (!UriSecurityValidator.isSafeCacheChild(tempDir, target)) {
            throw SecurityException("Invalid temporary file path")
        }

        var copied = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    copied += read
                    if (copied > maxLimit) {
                        target.delete()
                        throw InsufficientStorageException("Stream exceeded temporary cache quota (${maxLimit / (1024 * 1024)} MiB).")
                    }
                    output.write(buffer, 0, read)
                }
            }
        } ?: throw IOException("Unable to open document stream for $uri")

        target
    }

    fun releaseFile(file: File?) {
        if (file == null) return
        if (UriSecurityValidator.isSafeCacheChild(tempDir, file)) {
            runCatching { file.delete() }
        }
    }

    private fun evictIfNeeded(incomingBytes: Long) {
        val limit = diskCacheLimitBytes
        val files = tempDir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total + incomingBytes <= limit) break
            val len = file.length()
            if (file.delete()) {
                total -= len
            }
        }
    }
}
