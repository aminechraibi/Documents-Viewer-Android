package com.example.core.logging

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.util.Locale

enum class DiagnosticLevel { WARN, ERROR, CRASH }

data class DiagnosticEntry(
    val key: String,
    val level: DiagnosticLevel,
    val tag: String,
    val message: String,
    val stackTrace: String?,
    val firstSeenIso: String,
    val lastSeenIso: String,
    val count: Int
)

data class AppVersionInfo(
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val packageName: String
)

class DiagnosticLogger(
    private val context: Context,
    private val maxBytes: Long = MAX_LOG_BYTES
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val fileLock = Any()
    private val logDir: File get() = File(context.filesDir, "diagnostics")
    private val logFile: File get() = File(logDir, "app_diagnostics.jsonl")

    @Volatile
    private var crashHandlerInstalled = false

    fun getAppVersionInfo(): AppVersionInfo {
        val pm = context.packageManager
        val pkgName = context.packageName
        val appLabel = runCatching {
            context.applicationInfo.loadLabel(pm).toString()
        }.getOrNull().takeIf { !it.isNullOrBlank() } ?: pkgName

        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkgName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkgName, 0)
            }
        }.getOrNull()

        val versionName = pkgInfo?.versionName?.takeIf { it.isNotBlank() } ?: "Unknown"
        val versionCode = if (pkgInfo == null) {
            0L
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }

        return AppVersionInfo(
            appName = appLabel,
            versionName = versionName,
            versionCode = versionCode,
            packageName = pkgName
        )
    }

    fun installUncaughtExceptionHandler() {
        if (crashHandlerInstalled) return
        synchronized(fileLock) {
            if (crashHandlerInstalled) return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    recordSynchronously(
                        level = DiagnosticLevel.CRASH,
                        tag = "UncaughtException",
                        message = "Thread '${thread.name}': ${throwable.javaClass.simpleName}: ${throwable.message ?: "No message"}",
                        throwable = throwable
                    )
                }
                previous?.uncaughtException(thread, throwable)
            }
            crashHandlerInstalled = true
        }
    }

    fun logWarn(tag: String, message: String, throwable: Throwable? = null) {
        enqueue(DiagnosticLevel.WARN, tag, message, throwable)
    }

    fun logError(tag: String, message: String, throwable: Throwable? = null) {
        enqueue(DiagnosticLevel.ERROR, tag, message, throwable)
    }

    suspend fun recordNow(
        level: DiagnosticLevel,
        tag: String,
        message: String,
        throwable: Throwable? = null
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            recordSynchronously(level, tag, message, throwable)
        }
    }

    private fun enqueue(
        level: DiagnosticLevel,
        tag: String,
        message: String,
        throwable: Throwable?
    ) {
        val safeTag = sanitize(tag).take(MAX_TAG_CHARS)
        val safeMessage = sanitize(message).take(MAX_MESSAGE_CHARS)
        val stack = throwable?.let { formatStackTrace(it) }
        val nowIso = Instant.now().toString()
        scope.launch {
            mutex.withLock {
                writeEntryLocked(level, safeTag, safeMessage, stack, nowIso)
            }
        }
    }

    private fun recordSynchronously(
        level: DiagnosticLevel,
        tag: String,
        message: String,
        throwable: Throwable?
    ) {
        val safeTag = sanitize(tag).take(MAX_TAG_CHARS)
        val safeMessage = sanitize(message).take(MAX_MESSAGE_CHARS)
        val stack = throwable?.let { formatStackTrace(it) }
        val nowIso = Instant.now().toString()
        writeEntryLocked(level, safeTag, safeMessage, stack, nowIso)
    }

    private fun writeEntryLocked(
        level: DiagnosticLevel,
        tag: String,
        message: String,
        stackTrace: String?,
        nowIso: String
    ) {
        synchronized(fileLock) {
            runCatching {
                if (!logDir.exists()) logDir.mkdirs()
                val existing = readEntriesInternal().toMutableList()
                val topFrame = stackTrace?.lineSequence()?.drop(1)?.firstOrNull()?.trim().orEmpty()
                val dedupKey = "${level.name}|$tag|${message.take(200)}|$topFrame"

                val existingIndex = existing.indexOfFirst { it.key == dedupKey }
                if (existingIndex >= 0) {
                    val prev = existing.removeAt(existingIndex)
                    existing.add(
                        prev.copy(
                            lastSeenIso = nowIso,
                            count = (prev.count + 1).coerceAtMost(Int.MAX_VALUE),
                            stackTrace = stackTrace ?: prev.stackTrace
                        )
                    )
                } else {
                    existing.add(
                        DiagnosticEntry(
                            key = dedupKey,
                            level = level,
                            tag = tag,
                            message = message,
                            stackTrace = stackTrace,
                            firstSeenIso = nowIso,
                            lastSeenIso = nowIso,
                            count = 1
                        )
                    )
                }

                // Serialize and enforce strict total byte limit by dropping oldest entries first.
                val encodedLines = existing.map { serializeEntry(it) }.toMutableList()
                var totalBytes = encodedLines.sumOf { it.toByteArray(Charsets.UTF_8).size.toLong() + 1L }
                while (totalBytes > maxBytes && encodedLines.isNotEmpty()) {
                    val removed = encodedLines.removeAt(0)
                    totalBytes -= (removed.toByteArray(Charsets.UTF_8).size.toLong() + 1L)
                }

                val tmpFile = File(logDir, "${logFile.name}.tmp")
                tmpFile.writeText(
                    if (encodedLines.isEmpty()) "" else encodedLines.joinToString("\n", postfix = "\n"),
                    Charsets.UTF_8
                )
                if (logFile.exists()) logFile.delete()
                if (!tmpFile.renameTo(logFile)) {
                    tmpFile.copyTo(logFile, overwrite = true)
                    tmpFile.delete()
                }
            }
        }
    }

    suspend fun getEntries(): List<DiagnosticEntry> = withContext(Dispatchers.IO) {
        mutex.withLock {
            synchronized(fileLock) {
                readEntriesInternal().asReversed() // newest first
            }
        }
    }

    suspend fun getStorageSizeBytes(): Long = withContext(Dispatchers.IO) {
        synchronized(fileLock) {
            if (logFile.exists()) logFile.length() else 0L
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            synchronized(fileLock) {
                runCatching {
                    if (logFile.exists()) logFile.delete()
                }
            }
        }
    }

    suspend fun formatReportForAi(): String = withContext(Dispatchers.IO) {
        val entries = getEntries()
        val info = getAppVersionInfo()
        val sizeBytes = getStorageSizeBytes()
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")

        buildString {
            appendLine("=== Diagnostics Report ===")
            appendLine("App: ${info.appName} (${info.packageName})")
            appendLine("Version: ${info.versionName} (code ${info.versionCode})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} [$abis]")
            appendLine("Locale: ${Locale.getDefault().toLanguageTag()}")
            appendLine("Generated: ${Instant.now()}")
            appendLine("Log Usage: $sizeBytes / $maxBytes bytes (${entries.size} unique entries)")
            appendLine()
            if (entries.isEmpty()) {
                appendLine("No warnings, errors, or crashes recorded.")
            } else {
                entries.forEachIndexed { idx, entry ->
                    appendLine("--- [${idx + 1}] ${entry.level.name} | ${entry.tag} (x${entry.count}) ---")
                    appendLine("First seen: ${entry.firstSeenIso}")
                    appendLine("Last seen : ${entry.lastSeenIso}")
                    appendLine("Message   : ${entry.message}")
                    if (!entry.stackTrace.isNullOrBlank()) {
                        appendLine("StackTrace:")
                        appendLine(entry.stackTrace)
                    }
                    appendLine()
                }
            }
        }
    }

    suspend fun exportToUri(targetUri: Uri): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val report = formatReportForAi()
            val bytes = report.toByteArray(Charsets.UTF_8)
            context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: throw IllegalStateException("Unable to open destination file for writing.")
            bytes.size.toLong()
        }
    }

    suspend fun writeShareableReportFile(): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val report = formatReportForAi()
            val outFile = File(context.cacheDir, "documents_viewer_diagnostics.txt")
            outFile.writeText(report, Charsets.UTF_8)
            outFile
        }
    }

    private fun readEntriesInternal(): List<DiagnosticEntry> {
        if (!logFile.exists()) return emptyList()
        val entries = mutableListOf<DiagnosticEntry>()
        runCatching {
            logFile.forEachLine(Charsets.UTF_8) { line ->
                if (line.isBlank()) return@forEachLine
                parseEntry(line)?.let { entries.add(it) }
            }
        }
        return entries
    }

    private fun serializeEntry(entry: DiagnosticEntry): String {
        return JSONObject().apply {
            put("key", entry.key)
            put("level", entry.level.name)
            put("tag", entry.tag)
            put("message", entry.message)
            if (entry.stackTrace != null) put("stackTrace", entry.stackTrace)
            put("firstSeen", entry.firstSeenIso)
            put("lastSeen", entry.lastSeenIso)
            put("count", entry.count)
        }.toString()
    }

    private fun parseEntry(raw: String): DiagnosticEntry? {
        return runCatching {
            val obj = JSONObject(raw)
            val level = runCatching {
                DiagnosticLevel.valueOf(obj.optString("level", "ERROR"))
            }.getOrDefault(DiagnosticLevel.ERROR)
            DiagnosticEntry(
                key = obj.getString("key"),
                level = level,
                tag = obj.optString("tag", "App"),
                message = obj.optString("message", ""),
                stackTrace = if (obj.has("stackTrace") && !obj.isNull("stackTrace")) obj.getString("stackTrace") else null,
                firstSeenIso = obj.optString("firstSeen", ""),
                lastSeenIso = obj.optString("lastSeen", ""),
                count = obj.optInt("count", 1).coerceAtLeast(1)
            )
        }.getOrNull()
    }

    private fun formatStackTrace(throwable: Throwable): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return sanitize(sw.toString()).take(MAX_STACK_CHARS)
    }

    companion object {
        const val MAX_LOG_BYTES = 500L * 1024L
        private const val MAX_TAG_CHARS = 80
        private const val MAX_MESSAGE_CHARS = 1000
        private const val MAX_STACK_CHARS = 4096

        private val SECRET_REGEXES = listOf(
            Regex("""AIza[0-9A-Za-z\-_]{20,}""") to "[REDACTED_KEY]",
            Regex("""sk-[0-9A-Za-z\-_]{16,}""") to "[REDACTED_KEY]",
            Regex("""ghp_[0-9A-Za-z]{20,}""") to "[REDACTED_TOKEN]",
            Regex("""(?i)Bearer\s+[A-Za-z0-9._\-+/=]+""") to "Bearer [REDACTED]",
            Regex("""(?i)(password|passwd|secret|api[_-]?key|token)\s*[:=]\s*[^\s,;"']+""") to "$1=[REDACTED]",
            Regex("""[a-zA-Z0-9._%+\-]+@[a-zA-Z0-9.\-]+\.[a-zA-Z]{2,}""") to "[REDACTED_EMAIL]",
            Regex("""(content://[^\s?]+)\?[^\s"']+""") to "$1?[REDACTED_QUERY]"
        )

        fun sanitize(input: String): String {
            var out = input
            for ((regex, replacement) in SECRET_REGEXES) {
                out = regex.replace(out, replacement)
            }
            return out
        }
    }
}
