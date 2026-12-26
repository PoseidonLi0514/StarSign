package io.starsign.app.data.dorm

import io.starsign.app.utilities.ChaoxingPredictableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class DormModelsTest {

    @Test
    fun `approval threshold enforces strict majority and min 2 for 2+ voters`() {
        assertEquals(1, DormRules.approvalThreshold(1))
        assertEquals(2, DormRules.approvalThreshold(2))
        assertEquals(2, DormRules.approvalThreshold(3))
        assertEquals(3, DormRules.approvalThreshold(4))
        assertEquals(4, DormRules.approvalThreshold(6))
        assertEquals(5, DormRules.approvalThreshold(8))
        assertEquals(6, DormRules.approvalThreshold(11))
        assertEquals(7, DormRules.approvalThreshold(12))
    }

    @Test
    fun `parse invite input supports raw url and strips chinese or english punctuation cleanly`() {
        val raw = "starsign://dorm-join?dormId=dorm_abc&token=tok_123_XYZ"
        val parsed = DormRules.parseInviteInput(raw)
        assertEquals("dorm_abc", parsed?.dormId)
        assertEquals("tok_123_XYZ", parsed?.inviteToken)

        val wrappedCases = listOf(
            "快来加入 5栋302 寝室：starsign://dorm-join?dormId=dorm_302&token=abc%2Bdef，15分钟内有效。",
            "点此加入（starsign://dorm-join?dormId=dorm_302&token=abc%2Bdef）！",
            "【starsign://dorm-join?dormId=dorm_302&token=abc%2Bdef】",
            "「starsign://dorm-join?dormId=dorm_302&token=abc%2Bdef」",
            "(starsign://dorm-join?dormId=dorm_302&token=abc%2Bdef)!",
            "Link: starsign://dorm-join?dormId=dorm_302&token=abc%2Bdef."
        )
        wrappedCases.forEach { text ->
            val result = DormRules.parseInviteInput(text)
            assertEquals("Failed for: $text", "dorm_302", result?.dormId)
            assertEquals("Failed for: $text", "abc+def", result?.inviteToken)
        }

        assertNull(DormRules.parseInviteInput("starsign://import?phone=13800138000"))
        assertNull(DormRules.parseInviteInput("starsign://dorm-join?dormId=only"))
    }

    @Test
    fun `api client enforces https rejects dot segments and fails closed on malformed base64 cert`() {
        assertNotNull(DormApiClient.parseAndValidateBaseUrl("https://dorm.example.com:52236"))
        assertNull(DormApiClient.parseAndValidateBaseUrl("http://1.2.3.4:52236"))
        assertNull(DormApiClient.parseAndValidateBaseUrl("http://127.0.0.1:52236", isAllowCleartextLoopbackForTests = false))
        assertNotNull(DormApiClient.parseAndValidateBaseUrl("http://127.0.0.1:52236", isAllowCleartextLoopbackForTests = true))
        assertNull(DormApiClient.parseAndValidateBaseUrl("http://192.168.1.2:52236", isAllowCleartextLoopbackForTests = true))
        assertNull(DormApiClient.parseAndValidateBaseUrl("https://dorm.example.com:52236/?k=v"))
        assertNull(DormApiClient.parseAndValidateBaseUrl("https://dorm.example.com:52236/#frag"))

        val base = DormApiClient.parseAndValidateBaseUrl("https://dorm.example.com:52236")!!
        val safeUrl = DormApiClient.buildRequestUrl(base, listOf("v1", "dorms", "../admin?x=1", "leave"))
        assertEquals(listOf("v1", "dorms", "../admin?x=1", "leave"), safeUrl.pathSegments)
        assertTrue(safeUrl.encodedPath.contains("..%2Fadmin%3Fx"))
        assertEquals(null, safeUrl.query)

        // 纯 "." / ".." / "%2e" 路径段必须被显式拦截，防止 OkHttp addPathSegment 弹出上层路径
        listOf(".", "..", "%2e", "%2e%2e", "%2E%2E").forEach { badSegment ->
            val res = runCatching {
                DormApiClient.buildRequestUrl(base, listOf("v1", "dorms", badSegment, "leave"))
            }
            assertTrue("Expected failure for $badSegment", res.exceptionOrNull() is ChaoxingPredictableException)
        }

        // Fail-Closed 配置状态校验：空端点为 UNCONFIGURED，非法 Base64 证书绝不能降级为 READY
        val validEndpointB64 = Base64.getEncoder().encodeToString("https://dorm.example.com:52236".toByteArray())
        assertEquals(DormServerConfigStatus.UNCONFIGURED, DormApiClient.fromBase64Config("").configStatus)
        assertEquals(
            DormServerConfigStatus.MISCONFIGURED,
            DormApiClient.fromBase64Config(Base64.getEncoder().encodeToString("/".toByteArray())).configStatus
        )
        val badCertClient = DormApiClient.fromBase64Config(
            endpointB64 = validEndpointB64,
            certPemB64 = "!!!not-valid-base64!!!"
        )
        assertEquals(DormServerConfigStatus.MISCONFIGURED, badCertClient.configStatus)
        assertFalse(badCertClient.isConfigured)
        assertEquals(DormServerConfigStatus.READY, DormApiClient.fromBase64Config(validEndpointB64).configStatus)
    }
}
