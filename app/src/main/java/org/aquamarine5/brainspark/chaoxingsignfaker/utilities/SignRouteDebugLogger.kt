package org.aquamarine5.brainspark.chaoxingsignfaker.utilities

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class SignRouteLogExportResult(
    val displayPath: String,
    val lineCount: Int,
    val byteCount: Long
)

object SignRouteDebugLogger {
    private const val TAG = "SignRouteDebug"
    private const val LOG_FILE_NAME = "sign_route_debug.log"
    private const val EXPORT_SUB_DIR = "ChaoxingSignFaker"
    private const val MAX_MEMORY_LINES = 2000
    private const val MAX_LOG_FILE_BYTES = 2 * 1024 * 1024L
    private const val TRIM_KEEP_BYTES = 1024 * 1024

    private val timeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val exportNameFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val lock = Any()
    private val memoryLines = ArrayDeque<String>(MAX_MEMORY_LINES)
    private val requestSequence = AtomicLong(0L)

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        val targetFile = File(context.applicationContext.filesDir, LOG_FILE_NAME)
        synchronized(lock) {
            if (logFile == null) {
                logFile = targetFile
                if (memoryLines.isNotEmpty()) {
                    val snapshot = memoryLines.joinToString("\n") + "\n"
                    runCatching {
                        targetFile.appendText(snapshot, Charsets.UTF_8)
                        trimFileIfNeeded(targetFile)
                    }
                }
            }
        }
    }

    fun nextRequestId(): Long = requestSequence.incrementAndGet()

    fun maskPhoneNumber(phoneNumber: String): String {
        if (phoneNumber.length <= 4) return phoneNumber.ifEmpty { "unknown" }
        return "****${phoneNumber.takeLast(4)}"
    }

    fun poolIdOf(connectionPool: ConnectionPool): String =
        Integer.toHexString(System.identityHashCode(connectionPool))

    fun log(category: String, message: String) {
        val timestamp = LocalDateTime.now().format(timeFormatter)
        val threadName = Thread.currentThread().name
        val line = "$timestamp [$threadName] [$category] $message"
        Log.d(TAG, line)
        synchronized(lock) {
            if (memoryLines.size >= MAX_MEMORY_LINES) {
                memoryLines.removeFirst()
            }
            memoryLines.addLast(line)
            val file = logFile
            if (file != null) {
                runCatching {
                    file.appendText(line + "\n", Charsets.UTF_8)
                    trimFileIfNeeded(file)
                }
            }
        }
    }

    fun createEventListenerFactory(
        ownerLabel: String,
        connectionPool: ConnectionPool
    ): EventListener.Factory {
        val poolId = poolIdOf(connectionPool)
        val knownConnectionIds = ConcurrentHashMap.newKeySet<Int>()
        return EventListener.Factory { call ->
            SignRouteEventListener(
                ownerLabel = ownerLabel,
                poolId = poolId,
                knownConnectionIds = knownConnectionIds,
                callUrl = call.request().url.let { "${it.host}${it.encodedPath}" },
                callMethod = call.request().method
            )
        }
    }

    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        init(context)
        synchronized(lock) {
            memoryLines.clear()
            val file = logFile
            if (file != null && file.exists()) {
                runCatching { file.writeText("", Charsets.UTF_8) }
            }
        }
    }

    suspend fun exportToDownloads(context: Context): SignRouteLogExportResult =
        withContext(Dispatchers.IO) {
            init(context)
            val content = readAllLogText()
            val lineCount = if (content.isBlank()) 0 else content.lineSequence().count { it.isNotEmpty() }
            val header = buildString {
                appendLine("# ChaoxingSignFaker SignRoute & ConnectionPool Debug Log")
                appendLine("# ExportedAt: ${LocalDateTime.now().format(timeFormatter)}")
                appendLine("# Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), Device: ${Build.BRAND} ${Build.MODEL}")
                appendLine("# Lines: $lineCount")
                appendLine()
            }
            val payload = (header + content).toByteArray(Charsets.UTF_8)
            val fileName = "sign_route_debug_${LocalDateTime.now().format(exportNameFormatter)}.log"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$EXPORT_SUB_DIR"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                checkPredictable(uri != null) { "无法在 Download 目录创建日志文件" }
                val writeResult = runCatching {
                    val outputStream = resolver.openOutputStream(uri)
                    checkPredictable(outputStream != null) { "无法打开日志输出流" }
                    outputStream.use { stream ->
                        stream.write(payload)
                        stream.flush()
                    }
                    val finishValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(uri, finishValues, null, null)
                }
                writeResult.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    runCatching { resolver.delete(uri, null, null) }
                    throw throwable
                }
                return@withContext SignRouteLogExportResult(
                    displayPath = "Download/$EXPORT_SUB_DIR/$fileName",
                    lineCount = lineCount,
                    byteCount = payload.size.toLong()
                )
            }

            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir
            val exportDir = File(baseDir, EXPORT_SUB_DIR).apply { mkdirs() }
            val exportFile = File(exportDir, fileName)
            exportFile.writeBytes(payload)
            SignRouteLogExportResult(
                displayPath = exportFile.absolutePath,
                lineCount = lineCount,
                byteCount = payload.size.toLong()
            )
        }

    private fun readAllLogText(): String = synchronized(lock) {
        val file = logFile
        if (file != null && file.exists()) {
            val fileText = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            if (!fileText.isNullOrEmpty()) {
                return@synchronized fileText
            }
        }
        if (memoryLines.isEmpty()) "" else memoryLines.joinToString("\n") + "\n"
    }

    private fun trimFileIfNeeded(file: File) {
        if (file.length() <= MAX_LOG_FILE_BYTES) return
        val bytes = file.readBytes()
        if (bytes.size <= TRIM_KEEP_BYTES) return
        val start = bytes.size - TRIM_KEEP_BYTES
        var lineStart = start
        while (lineStart < bytes.size && bytes[lineStart] != '\n'.code.toByte()) {
            lineStart++
        }
        val offset = if (lineStart + 1 < bytes.size) lineStart + 1 else start
        file.writeBytes(bytes.copyOfRange(offset, bytes.size))
    }

    private class SignRouteEventListener(
        private val ownerLabel: String,
        private val poolId: String,
        private val knownConnectionIds: MutableSet<Int>,
        private val callUrl: String,
        private val callMethod: String
    ) : EventListener() {
        private var dnsStartNs: Long = 0L
        private var dnsMs: Long = -1L
        private var connectStartNs: Long = 0L
        private var tlsStartNs: Long = 0L
        private var tlsMs: Long = -1L
        private var tcpMs: Long = -1L

        override fun dnsStart(call: Call, domainName: String) {
            dnsStartNs = System.nanoTime()
        }

        override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
            if (dnsStartNs > 0L) {
                dnsMs = (System.nanoTime() - dnsStartNs) / 1_000_000L
            }
        }

        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            connectStartNs = System.nanoTime()
        }

        override fun secureConnectStart(call: Call) {
            tlsStartNs = System.nanoTime()
            if (connectStartNs > 0L) {
                tcpMs = (tlsStartNs - connectStartNs) / 1_000_000L
            }
        }

        override fun secureConnectEnd(call: Call, handshake: Handshake?) {
            if (tlsStartNs > 0L) {
                tlsMs = (System.nanoTime() - tlsStartNs) / 1_000_000L
            }
        }

        override fun connectEnd(
            call: Call,
            inetSocketAddress: InetSocketAddress,
            proxy: Proxy,
            protocol: Protocol?
        ) {
            val totalMs = if (connectStartNs > 0L) {
                (System.nanoTime() - connectStartNs) / 1_000_000L
            } else -1L
            log(
                "CONN_NEW",
                "owner=$ownerLabel pool=$poolId method=$callMethod url=$callUrl " +
                    "remote=${inetSocketAddress.address?.hostAddress}:${inetSocketAddress.port} " +
                    "protocol=${protocol?.toString() ?: "unknown"} dnsMs=$dnsMs tcpMs=$tcpMs tlsMs=$tlsMs totalMs=$totalMs"
            )
        }

        override fun connectFailed(
            call: Call,
            inetSocketAddress: InetSocketAddress,
            proxy: Proxy,
            protocol: Protocol?,
            ioe: IOException
        ) {
            val totalMs = if (connectStartNs > 0L) {
                (System.nanoTime() - connectStartNs) / 1_000_000L
            } else -1L
            log(
                "CONN_FAIL",
                "owner=$ownerLabel pool=$poolId method=$callMethod url=$callUrl " +
                    "remote=${inetSocketAddress.address?.hostAddress}:${inetSocketAddress.port} " +
                    "totalMs=$totalMs err=${ioe.javaClass.simpleName}:${ioe.message}"
            )
        }

        override fun connectionAcquired(call: Call, connection: Connection) {
            val connHash = System.identityHashCode(connection)
            val isNewConnection = knownConnectionIds.add(connHash)
            val socket = connection.socket()
            val localEndpoint = "${socket.localAddress?.hostAddress ?: "?"}:${socket.localPort}"
            val remoteEndpoint = "${socket.inetAddress?.hostAddress ?: "?"}:${socket.port}"
            val tlsVersion = connection.handshake()?.tlsVersion?.javaName ?: "none"
            log(
                "CONN_ACQ",
                "owner=$ownerLabel pool=$poolId conn=${Integer.toHexString(connHash)} " +
                    "isNew=$isNewConnection method=$callMethod url=$callUrl " +
                    "local=$localEndpoint remote=$remoteEndpoint protocol=${connection.protocol()} tls=$tlsVersion"
            )
        }
    }
}
