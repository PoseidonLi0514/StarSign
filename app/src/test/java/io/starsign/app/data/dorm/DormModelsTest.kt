package io.starsign.app.data.dorm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun `api client enforces https by default and safely encodes path segments`() {
        assertNotNull(DormApiClient.parseAndValidateBaseUrl("https://dorm.example.com:52236"))
        assertNull(DormApiClient.parseAndValidateBaseUrl("http://1.2.3.4:52236"))
        assertNull(DormApiClient.parseAndValidateBaseUrl("http://127.0.0.1:52236", allowCleartextLoopbackForTests = false))
        assertNotNull(DormApiClient.parseAndValidateBaseUrl("http://127.0.0.1:52236", allowCleartextLoopbackForTests = true))
        assertNull(DormApiClient.parseAndValidateBaseUrl("http://192.168.1.2:52236", allowCleartextLoopbackForTests = true))

        val base = DormApiClient.parseAndValidateBaseUrl("https://dorm.example.com:52236")!!
        val safeUrl = DormApiClient.buildRequestUrl(base, listOf("v1", "dorms", "../admin?x=1", "leave"))
        assertEquals(listOf("v1", "dorms", "../admin?x=1", "leave"), safeUrl.pathSegments)
        assertTrue(safeUrl.encodedPath.contains("..%2Fadmin%3Fx"))
        assertEquals(null, safeUrl.query)
    }
}
