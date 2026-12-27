package io.starsign.app.data.dorm

import io.starsign.app.utilities.ChaoxingPredictableException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class DormModelsTest {

    private val sampleDormId = "dorm_0123456789abcdef01234567"
    private val sampleCode = "inviteCode_AbCdEf123456"
    private val sampleKey = DormCrypto.encodeRoomKey(DormCrypto.generateRoomKey())

    @Test
    fun `SuperLink builds https URL when configured and starsign fallback otherwise`() {
        val httpsUrl = DormSuperLink.buildInviteUrl(
            dormId = sampleDormId,
            inviteCode = sampleCode,
            roomKeyB64Url = sampleKey,
            superlinkBaseUrl = "https://dorm.example.com/dorm/join/"
        )
        assertEquals(
            "https://dorm.example.com/dorm/join?d=$sampleDormId&c=$sampleCode#k=$sampleKey",
            httpsUrl
        )

        val fallbackUrl = DormSuperLink.buildInviteUrl(
            dormId = sampleDormId,
            inviteCode = sampleCode,
            roomKeyB64Url = sampleKey,
            superlinkBaseUrl = ""
        )
        assertEquals(
            "starsign://dorm-join?d=$sampleDormId&c=$sampleCode#k=$sampleKey",
            fallbackUrl
        )
    }

    @Test
    fun `SuperLink parses https, starsign, and mixed Chinese share text`() {
        val httpsUrl = DormSuperLink.buildInviteUrl(
            sampleDormId, sampleCode, sampleKey, "https://dorm.example.com/dorm/join"
        )
        val shareText = "邀请你加入 StarSign 寝室「302」\n点击加入：$httpsUrl。"

        val parsedFromShare = DormSuperLink.parseInviteInput(shareText)
        assertNotNull(parsedFromShare)
        assertEquals(sampleDormId, parsedFromShare!!.dormId)
        assertEquals(sampleCode, parsedFromShare.inviteCode)
        assertEquals(sampleKey, parsedFromShare.roomKeyB64Url)

        val fallbackUrl = DormSuperLink.buildInviteUrl(sampleDormId, sampleCode, sampleKey, "")
        val parsedFallback = DormSuperLink.parseInviteInput("复制这段打开 $fallbackUrl）")
        assertNotNull(parsedFallback)
        assertEquals(sampleDormId, parsedFallback!!.dormId)
        assertEquals(sampleCode, parsedFallback.inviteCode)
        assertEquals(sampleKey, parsedFallback.roomKeyB64Url)
    }

    @Test
    fun `SuperLink rejects missing fragment key, wrong scheme, or invalid ids`() {
        assertNull(DormSuperLink.parseInviteInput("https://dorm.example.com/dorm/join?d=$sampleDormId&c=$sampleCode"))
        assertNull(DormSuperLink.parseInviteInput("http://dorm.example.com/dorm/join?d=$sampleDormId&c=$sampleCode#k=$sampleKey"))
        assertNull(DormSuperLink.parseInviteInput("starsign://other-host?d=$sampleDormId&c=$sampleCode#k=$sampleKey"))
        assertNull(DormSuperLink.parseInviteInput("starsign://dorm-join?d=short&c=$sampleCode#k=$sampleKey"))
        assertNull(DormSuperLink.parseInviteInput("starsign://dorm-join?d=$sampleDormId&c=$sampleCode#k=invalidKey"))
    }

    @Test
    fun `DormApiClient validates base URL and Base64 config fail-closed`() {
        assertNotNull(DormApiClient.parseAndValidateBaseUrl("https://1.2.3.4:52236/"))
        assertNull(DormApiClient.parseAndValidateBaseUrl("http://1.2.3.4:52236"))
        assertNotNull(DormApiClient.parseAndValidateBaseUrl("http://127.0.0.1:52236", isAllowCleartextLoopbackForTests = true))
        assertNull(DormApiClient.parseAndValidateBaseUrl("https://1.2.3.4:52236/?foo=bar"))

        val unconfigured = DormApiClient.fromBase64Config("", "", "")
        assertEquals(DormServerConfigStatus.UNCONFIGURED, unconfigured.configStatus)

        val malformed = DormApiClient.fromBase64Config("!!!not-base64!!!", "", "")
        assertEquals(DormServerConfigStatus.MISCONFIGURED, malformed.configStatus)

        val validEndpoint = Base64.getEncoder().encodeToString("https://127.0.0.1:52236".toByteArray())
        val validSuperlink = Base64.getEncoder().encodeToString("https://dorm.example.com/dorm/join".toByteArray())
        val ready = DormApiClient.fromBase64Config(validEndpoint, "", "", validSuperlink)
        assertEquals(DormServerConfigStatus.READY, ready.configStatus)
        assertEquals("https://dorm.example.com/dorm/join", ready.superlinkBaseUrl)
    }

    @Test(expected = ChaoxingPredictableException::class)
    fun `DormApiClient buildRequestUrl blocks path traversal segments`() {
        DormApiClient.buildRequestUrl("https://127.0.0.1:52236".toHttpUrl(), listOf("v2", "dorms", "..", "leave"))
    }

    @Test
    fun `DormDiagnosticLog normalizes v2 routes and redacts endpoints`() {
        assertEquals("/v2/me/state", DormDiagnosticLog.normalizeApiPath(listOf("v2", "me", "state")))
        assertEquals(
            "/v2/dorms/{dormId}/members/{memberId}/kick",
            DormDiagnosticLog.normalizeApiPath(listOf("v2", "dorms", sampleDormId, "members", "mem_1234", "kick"))
        )
        assertEquals(
            "/v2/dorms/{dormId}/accounts/self",
            DormDiagnosticLog.normalizeApiPath(listOf("v2", "dorms", sampleDormId, "accounts", "self"))
        )
        assertEquals(
            "/v2/dorms/{dormId}/accounts/{accountId}",
            DormDiagnosticLog.normalizeApiPath(listOf("v2", "dorms", sampleDormId, "accounts", "acc_9999"))
        )
        assertEquals(
            "/v2/dorms/requests/{requestId}/cancel",
            DormDiagnosticLog.normalizeApiPath(listOf("v2", "dorms", "requests", "req_9999", "cancel"))
        )

        val sanitized = DormDiagnosticLog.sanitizeDormErrorReason("Failed to connect to https://1.2.3.4:52236/v2/me")
        assertTrue(!sanitized.contains("1.2.3.4"))
        assertTrue(sanitized.contains("<redacted-endpoint>"))
    }

    @Test
    fun `DormRules formats remaining time cleanly`() {
        val now = 1_000_000L
        assertEquals("已过期", DormRules.formatRemainingTime(now - 1000L, now))
        assertEquals("45秒", DormRules.formatRemainingTime(now + 45_000L, now))
        assertEquals("10分5秒", DormRules.formatRemainingTime(now + 605_000L, now))
        assertEquals("2小时30分", DormRules.formatRemainingTime(now + 9_000_000L, now))
        assertEquals("1天2小时", DormRules.formatRemainingTime(now + 93_600_000L, now))
    }
}
