package io.starsign.app.data.dorm

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedReader
import java.io.EOFException
import java.io.IOException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class DormApiClientTest {

    private lateinit var server: HttpServer
    private lateinit var client: DormApiClient
    private val auth = DormAuthCredentials(
        memberId = "mem_0123456789abcdef01234567",
        authSecret = "test_secret_value_1234567890abcdef"
    )

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.start()
        val port = server.address.port
        client = DormApiClient(
            rawEndpoint = "http://127.0.0.1:$port",
            appToken = "test-token",
            certPem = "",
            isAllowCleartextLoopbackForTests = true
        )
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `getMyState handles 304 NotModified headers and query params`() = runBlocking {
        var capturedQuery = ""
        var capturedToken = ""
        server.createContext("/v2/me/state") { exchange ->
            capturedQuery = exchange.requestURI.rawQuery.orEmpty()
            capturedToken = exchange.requestHeaders.getFirst("X-App-Token").orEmpty()
            exchange.responseHeaders.add("X-Dorm-Epoch", "7")
            exchange.responseHeaders.add("X-Server-Time-Ms", "1700000000123")
            exchange.sendResponseHeaders(304, -1)
            exchange.close()
        }

        val result = client.getMyState(
            auth = auth,
            ifEpoch = 7L,
            ifDormId = "dorm_0123456789abcdef01234567"
        )
        assertTrue(result is DormStateFetchResult.NotModified)
        val notMod = result as DormStateFetchResult.NotModified
        assertEquals(7L, notMod.epoch)
        assertEquals(1700000000123L, notMod.serverTimeMs)
        assertEquals("test-token", capturedToken)
        assertTrue(capturedQuery.contains("ifEpoch=7"))
        assertTrue(capturedQuery.contains("ifDormId=dorm_0123456789abcdef01234567"))
    }

    @Test
    fun `getMyState coerces explicit null fields in 200 response`() = runBlocking {
        val body = """
            {
              "status": "ACTIVE",
              "serverTimeMs": 1700000000000,
              "dorm": {
                "dormId": "dorm_0123456789abcdef01234567",
                "dormName": "302",
                "ownerMemberId": "mem_0123456789abcdef01234567",
                "myRole": "OWNER",
                "maxMembers": 6,
                "isLocked": false,
                "membershipEpoch": 3,
                "memberCount": 1,
                "activeAccountCount": 1,
                "createdAtMs": 1,
                "updatedAtMs": 2
              },
              "activeInvite": {
                "inviteId": "inv_123456789012",
                "requiresApproval": false,
                "maxUses": null,
                "usedCount": 0,
                "expiresAtMs": 1700003600000,
                "createdAtMs": 1700000000000
              },
              "events": [
                {
                  "eventId": "evt_1",
                  "eventType": "CREATED",
                  "actorName": null,
                  "summary": "创建成功",
                  "createdAtMs": 1
                }
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        server.createContext("/v2/me/state") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        val result = client.getMyState(auth)
        assertTrue(result is DormStateFetchResult.Full)
        val state = (result as DormStateFetchResult.Full).state
        assertEquals(DormRules.STATUS_ACTIVE, state.status)
        assertEquals(0, state.activeInvite?.maxUses)
        assertEquals("", state.events.single().actorName)
    }

    @Test
    fun `maps 410 UPGRADE_REQUIRED and 401 AUTH_FAILED to DormApiException`() = runBlocking {
        val callIndex = AtomicInteger(0)
        server.createContext("/v2/me/state") { exchange ->
            val idx = callIndex.getAndIncrement()
            val (code, payload) = if (idx == 0) {
                410 to """{"error":"UPGRADE_REQUIRED","message":"请更新客户端"}"""
            } else {
                401 to """{"error":"AUTH_FAILED","message":"认证失败"}"""
            }
            val bytes = payload.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        val err410 = runCatching { client.getMyState(auth) }.exceptionOrNull()
        assertTrue(err410 is DormApiException)
        assertEquals(410, (err410 as DormApiException).httpCode)
        assertEquals(DormRules.ERROR_UPGRADE_REQUIRED, err410.errorCode)

        val err401 = runCatching { client.getMyState(auth) }.exceptionOrNull()
        assertTrue(err401 is DormApiException)
        assertEquals(401, (err401 as DormApiException).httpCode)
        assertEquals(DormRules.ERROR_AUTH_FAILED, err401.errorCode)
    }

    @Test
    fun `does not follow HTTP 302 redirects`() = runBlocking {
        val redirectTargetHits = AtomicInteger(0)
        server.createContext("/v2/me/state") { exchange ->
            exchange.responseHeaders.add("Location", "/secret-target")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/secret-target") { exchange ->
            redirectTargetHits.incrementAndGet()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }

        val err = runCatching { client.getMyState(auth) }.exceptionOrNull()
        assertTrue(err is DormApiException)
        assertEquals(302, (err as DormApiException).httpCode)
        assertEquals(0, redirectTargetHits.get())
    }

    @Test
    fun `cancelling coroutine converts OkHttp cancel to CancellationException`() = runBlocking {
        val reachedServer = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        val thrownRef = AtomicReference<Throwable?>(null)
        server.createContext("/v2/me/state") { exchange ->
            reachedServer.countDown()
            releaseServer.await(5, TimeUnit.SECONDS)
            runCatching {
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
        }

        val job = launch(Dispatchers.IO) {
            runCatching { client.getMyState(auth) }
                .onFailure { err ->
                    thrownRef.set(err)
                    if (err is CancellationException) throw err
                }
        }
        assertTrue(reachedServer.await(3, TimeUnit.SECONDS))
        job.cancel()
        job.join()
        releaseServer.countDown()

        assertTrue("Expected CancellationException but got ${thrownRef.get()}", thrownRef.get() is CancellationException)
    }

    @Test
    fun `upsertSelfStats sends PUT to stats self route and parses member signStats`() = runBlocking {
        val dormId = "dorm_0123456789abcdef01234567"
        var capturedMethod = ""
        var capturedBody = ""
        val responseBody = """
            {
              "status": "ACTIVE",
              "serverTimeMs": 1700000001000,
              "dorm": {
                "dormId": "$dormId",
                "dormName": "302",
                "ownerMemberId": "${auth.memberId}",
                "myRole": "OWNER",
                "maxMembers": 6,
                "isLocked": false,
                "membershipEpoch": 4,
                "memberCount": 1,
                "activeAccountCount": 1,
                "createdAtMs": 1,
                "updatedAtMs": 2
              },
              "members": [
                {
                  "memberId": "${auth.memberId}",
                  "role": "OWNER",
                  "displayName": "张三",
                  "maskedPhone": "138****0001",
                  "joinedAtMs": 1,
                  "signStats": {
                    "otherUserSign": 9,
                    "photoSign": 2,
                    "locationSign": 6,
                    "qrcodeSign": 3,
                    "clickSign": 1,
                    "gestureSign": 0,
                    "passwordSign": 4,
                    "updatedAtMs": 1700000001000
                  }
                }
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        server.createContext("/v2/dorms/$dormId/stats/self") { exchange ->
            capturedMethod = exchange.requestMethod
            capturedBody = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, responseBody.size.toLong())
            exchange.responseBody.use { it.write(responseBody) }
        }

        val state = client.upsertSelfStats(
            auth = auth,
            dormId = dormId,
            stats = UpsertDormSignStatsRequest(
                otherUserSign = 9,
                photoSign = 2,
                locationSign = 6,
                qrcodeSign = 3,
                clickSign = 1,
                gestureSign = 0,
                passwordSign = 4
            )
        )
        assertEquals("PUT", capturedMethod)
        assertTrue(capturedBody.contains("\"otherUserSign\":9"))
        assertTrue(capturedBody.contains("\"locationSign\":6"))
        val memberStats = state.members.single().signStats
        assertEquals(9, memberStats?.otherUserSign)
        assertEquals(16, memberStats?.totalSignCount)
    }

    @Test
    fun `getMyState retries once when pooled keep-alive socket is closed by server`() = runBlocking {
        val body = """{"status":"NONE","serverTimeMs":1700000000000}""".toByteArray(Charsets.UTF_8)
        val firstSocketClosed = CountDownLatch(1)
        val acceptedConnections = AtomicInteger(0)

        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { rawServer ->
            val serverThread = thread(isDaemon = true) {
                repeat(2) { idx ->
                    val sock = runCatching { rawServer.accept() }.getOrNull() ?: return@thread
                    acceptedConnections.incrementAndGet()
                    sock.soTimeout = 3000
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                    // 读完 HTTP 请求头
                    var line = reader.readLine()
                    while (!line.isNullOrEmpty()) {
                        line = reader.readLine()
                    }
                    val respHeaders = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: application/json; charset=utf-8\r\n")
                        append("Content-Length: ${body.size}\r\n")
                        append("Connection: keep-alive\r\n")
                        append("\r\n")
                    }.toByteArray(Charsets.UTF_8)
                    sock.getOutputStream().apply {
                        write(respHeaders)
                        write(body)
                        flush()
                    }
                    if (idx == 0) {
                        // 模拟服务端空闲超时后静默断开 Keep-Alive 连接
                        Thread.sleep(60)
                        sock.close()
                        firstSocketClosed.countDown()
                    } else {
                        Thread.sleep(60)
                        sock.close()
                    }
                }
            }

            // 故意拉长空闲驱逐阈值，迫使第 2 次 GET 复用已关闭连接以验证陈旧连接自动重试
            val retryClient = DormApiClient(
                rawEndpoint = "http://127.0.0.1:${rawServer.localPort}",
                appToken = "test-token",
                certPem = "",
                isAllowCleartextLoopbackForTests = true,
                idlePoolEvictThresholdMs = 60_000L
            )

            val first = retryClient.getMyState(auth)
            assertTrue(first is DormStateFetchResult.Full)
            assertTrue(firstSocketClosed.await(3, TimeUnit.SECONDS))
            Thread.sleep(40)

            val second = retryClient.getMyState(auth)
            assertTrue(second is DormStateFetchResult.Full)
            assertEquals(DormRules.STATUS_NONE, (second as DormStateFetchResult.Full).state.status)
            assertEquals(2, acceptedConnections.get())
            serverThread.join(2000)
        }
    }

    @Test
    fun `proactive idle eviction opens fresh connection before POST after idle window`() = runBlocking {
        val body = """{"status":"NONE","serverTimeMs":1700000000000}""".toByteArray(Charsets.UTF_8)
        val firstSocketClosed = CountDownLatch(1)
        val acceptedConnections = AtomicInteger(0)

        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { rawServer ->
            val serverThread = thread(isDaemon = true) {
                repeat(2) { idx ->
                    val sock = runCatching { rawServer.accept() }.getOrNull() ?: return@thread
                    acceptedConnections.incrementAndGet()
                    sock.soTimeout = 3000
                    val input = sock.getInputStream()
                    // 按字节读取请求头与请求体，避免 UTF-8 多字节字符导致 Content-Length 计数偏差
                    val headerBytes = ByteArray(4096)
                    var headerLen = 0
                    var headerEnd = -1
                    while (headerEnd < 0 && headerLen < headerBytes.size) {
                        val b = input.read()
                        if (b < 0) break
                        headerBytes[headerLen++] = b.toByte()
                        if (headerLen >= 4 &&
                            headerBytes[headerLen - 4] == '\r'.code.toByte() &&
                            headerBytes[headerLen - 3] == '\n'.code.toByte() &&
                            headerBytes[headerLen - 2] == '\r'.code.toByte() &&
                            headerBytes[headerLen - 1] == '\n'.code.toByte()
                        ) {
                            headerEnd = headerLen
                        }
                    }
                    val headerText = String(headerBytes, 0, headerLen, Charsets.ISO_8859_1)
                    val contentLength = headerText.lineSequence()
                        .firstOrNull { it.lowercase().startsWith("content-length:") }
                        ?.substringAfter(":")
                        ?.trim()
                        ?.toIntOrNull()
                        ?: 0
                    var remaining = contentLength
                    val bodyBuf = ByteArray(1024)
                    while (remaining > 0) {
                        val n = input.read(bodyBuf, 0, minOf(remaining, bodyBuf.size))
                        if (n < 0) break
                        remaining -= n
                    }
                    val respHeaders = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: application/json; charset=utf-8\r\n")
                        append("Content-Length: ${body.size}\r\n")
                        append("Connection: keep-alive\r\n")
                        append("\r\n")
                    }.toByteArray(Charsets.UTF_8)
                    sock.getOutputStream().apply {
                        write(respHeaders)
                        write(body)
                        flush()
                    }
                    if (idx == 0) {
                        Thread.sleep(30)
                        sock.close()
                        firstSocketClosed.countDown()
                    } else {
                        Thread.sleep(30)
                        sock.close()
                    }
                }
            }

            val evictingClient = DormApiClient(
                rawEndpoint = "http://127.0.0.1:${rawServer.localPort}",
                appToken = "test-token",
                certPem = "",
                isAllowCleartextLoopbackForTests = true,
                idlePoolEvictThresholdMs = 40L
            )

            assertTrue(evictingClient.getMyState(auth) is DormStateFetchResult.Full)
            assertTrue(firstSocketClosed.await(3, TimeUnit.SECONDS))
            Thread.sleep(60)

            // 非幂等 POST 不会触发自动重试，但在超窗驱逐空闲连接后应直接建新连并成功
            val reg = evictingClient.registerIdentity(
                auth = auth,
                profile = DormIdentityProfileRequest(displayName = "测试", maskedPhone = "138****0001")
            )
            assertEquals(DormRules.STATUS_NONE, reg.status)
            assertEquals(2, acceptedConnections.get())
            serverThread.join(2000)
        }
    }

    @Test
    fun `isStaleSocketFailure matches EOF and connection abort but excludes connect and timeout`() {
        assertTrue(DormApiClient.isStaleSocketFailure(EOFException("eof")))
        assertTrue(DormApiClient.isStaleSocketFailure(IOException("unexpected end of stream", EOFException())))
        assertTrue(DormApiClient.isStaleSocketFailure(SocketException("Software caused connection abort")))
        assertFalse(DormApiClient.isStaleSocketFailure(ConnectException("Connection refused")))
        assertFalse(DormApiClient.isStaleSocketFailure(SocketTimeoutException("timeout")))
        assertFalse(DormApiClient.isStaleSocketFailure(DormApiException(401, "AUTH_FAILED", "denied")))
    }
}
