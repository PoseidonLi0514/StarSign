package io.starsign.app.logging

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * 诊断日志本地持久化队列：
 * - 常规事件顺序写入 active.jsonl，满条数/体积或手动触发时封口移入 pending/
 * - 崩溃报告同步直写 crashes/，附带崩溃前最近 60 条内存面包屑
 * - 强制总容量上限，超限时优先淘汰最旧普通分片，防止占满存储
 */
internal class DiagnosticLogStore(
    baseDir: File
) {
    companion object {
        private const val ACTIVE_FILE_NAME = "active.jsonl"
        private const val LAST_EXIT_TS_FILE_NAME = "last_exit_ts.txt"
        private const val PENDING_DIR_NAME = "pending"
        private const val CRASHES_DIR_NAME = "crashes"
        private const val MAX_ACTIVE_LINES = 50
        private const val MAX_ACTIVE_BYTES = 128 * 1024L
        private const val MAX_TOTAL_PENDING_BYTES = 10 * 1024 * 1024L
        private const val MAX_BREADCRUMBS = 60
    }

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val rootDir = File(baseDir, "diagnostic_logs").apply { mkdirs() }
    private val pendingDir = File(rootDir, PENDING_DIR_NAME).apply { mkdirs() }
    private val crashesDir = File(rootDir, CRASHES_DIR_NAME).apply { mkdirs() }
    private val activeFile = File(rootDir, ACTIVE_FILE_NAME)
    private val lastExitTsFile = File(rootDir, LAST_EXIT_TS_FILE_NAME)

    private val fileLock = Any()
    private val breadcrumbLock = Any()
    private val breadcrumbs = ArrayDeque<String>(MAX_BREADCRUMBS)

    @Volatile
    private var activeLineCount: Int = 0

    init {
        synchronized(fileLock) {
            if (activeFile.exists() && activeFile.length() > 0L) {
                sealActiveLocked()
            }
        }
    }

    fun recordBreadcrumb(event: DiagnosticLogEvent) {
        val tracePart = if (event.traceId.isNotEmpty()) " trace=${event.traceId}" else ""
        val line = "${event.time} [${event.level}] [${event.category}/${event.subCategory}]$tracePart ${event.message.take(200)}"
        synchronized(breadcrumbLock) {
            if (breadcrumbs.size >= MAX_BREADCRUMBS) {
                breadcrumbs.removeFirst()
            }
            breadcrumbs.addLast(line)
        }
    }

    fun snapshotBreadcrumbs(): List<String> = synchronized(breadcrumbLock) {
        breadcrumbs.toList()
    }

    /**
     * 追加一条结构化日志到 active.jsonl，若达到分片阈值则自动封口并返回 true。
     */
    fun appendEvent(event: DiagnosticLogEvent): Boolean {
        val encoded = runCatching { json.encodeToString(event) }.getOrNull() ?: return false
        synchronized(fileLock) {
            runCatching {
                rootDir.mkdirs()
                activeFile.appendText(encoded + "\n", Charsets.UTF_8)
                activeLineCount += 1
            }
            val isShouldSeal = activeLineCount >= MAX_ACTIVE_LINES || activeFile.length() >= MAX_ACTIVE_BYTES
            if (isShouldSeal) {
                sealActiveLocked()
                enforceCapacityLocked()
            }
            return isShouldSeal
        }
    }

    fun sealActiveIfNotEmpty(): File? = synchronized(fileLock) {
        val sealed = sealActiveLocked()
        if (sealed != null) {
            enforceCapacityLocked()
        }
        sealed
    }

    /**
     * 崩溃瞬间同步直写磁盘（不使用主文件锁，避免主线程异常时因 IO 线程持有锁而阻塞）。
     */
    fun writeCrashSync(payload: DiagnosticCrashPayload): File? = runCatching {
        crashesDir.mkdirs()
        val fileName = "crash_${payload.ts}_${payload.crashId.take(12)}.json"
        val target = File(crashesDir, fileName)
        val tmp = File(crashesDir, "$fileName.tmp")
        tmp.writeText(json.encodeToString(payload), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmp.delete()
        }
        target
    }.getOrNull()

    fun listPendingCrashFiles(): List<File> =
        crashesDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedBy { it.name }
            .orEmpty()

    fun listPendingBatchFiles(): List<File> = synchronized(fileLock) {
        pendingDir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }
            ?.sortedBy { it.name }
            .orEmpty()
    }

    fun readCrashPayload(file: File): DiagnosticCrashPayload? = runCatching {
        json.decodeFromString<DiagnosticCrashPayload>(file.readText(Charsets.UTF_8))
    }.getOrNull()

    fun readBatchEvents(file: File): List<DiagnosticLogEvent> = runCatching {
        file.readLines(Charsets.UTF_8)
            .asSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                runCatching { json.decodeFromString<DiagnosticLogEvent>(line) }.getOrNull()
            }
            .toList()
    }.getOrDefault(emptyList())

    fun deleteFile(file: File) {
        runCatching {
            if (file.exists()) file.delete()
        }
    }

    fun readLastReportedExitTimestamp(): Long = runCatching {
        if (lastExitTsFile.exists()) lastExitTsFile.readText(Charsets.UTF_8).trim().toLongOrNull() ?: 0L else 0L
    }.getOrDefault(0L)

    fun saveLastReportedExitTimestamp(ts: Long) {
        runCatching {
            rootDir.mkdirs()
            lastExitTsFile.writeText(ts.toString(), Charsets.UTF_8)
        }
    }

    fun computeStats(lastSuccessTs: Long, lastError: String?): DiagnosticQueueStats = synchronized(fileLock) {
        val pendingFiles = pendingDir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }.orEmpty()
        val crashFiles = crashesDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
        val totalBytes = pendingFiles.sumOf { it.length() } +
            crashFiles.sumOf { it.length() } +
            if (activeFile.exists()) activeFile.length() else 0L
        DiagnosticQueueStats(
            pendingBatchFiles = pendingFiles.size,
            pendingCrashFiles = crashFiles.size,
            activeBufferedLines = activeLineCount,
            totalPendingBytes = totalBytes,
            lastUploadSuccessTs = lastSuccessTs,
            lastUploadError = lastError
        )
    }

    private fun sealActiveLocked(): File? {
        if (!activeFile.exists() || activeFile.length() == 0L) {
            activeLineCount = 0
            return null
        }
        pendingDir.mkdirs()
        val batchId = "${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
        val target = File(pendingDir, "batch_$batchId.jsonl")
        val isMoved = activeFile.renameTo(target)
        if (!isMoved) {
            runCatching {
                activeFile.copyTo(target, overwrite = true)
                activeFile.writeText("", Charsets.UTF_8)
            }.onFailure {
                return null
            }
        }
        activeLineCount = 0
        return target
    }

    private fun enforceCapacityLocked() {
        val pendingFiles = pendingDir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }
            ?.sortedBy { it.name }
            ?.toMutableList()
            ?: return
        val crashBytes = crashesDir.listFiles { f -> f.isFile }?.sumOf { it.length() } ?: 0L
        var totalBytes = crashBytes + pendingFiles.sumOf { it.length() }
        while (totalBytes > MAX_TOTAL_PENDING_BYTES && pendingFiles.isNotEmpty()) {
            val oldest = pendingFiles.removeAt(0)
            totalBytes -= oldest.length()
            runCatching { oldest.delete() }
        }
    }
}
