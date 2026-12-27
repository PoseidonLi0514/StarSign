package io.starsign.app.data.dorm

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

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
}
