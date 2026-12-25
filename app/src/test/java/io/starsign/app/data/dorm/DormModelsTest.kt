package io.starsign.app.data.dorm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun `parse invite input supports raw url and wrapped chat text`() {
        val raw = "starsign://dorm-join?dormId=dorm_abc&token=tok_123_XYZ"
        val parsed = DormRules.parseInviteInput(raw)
        assertEquals("dorm_abc", parsed?.dormId)
        assertEquals("tok_123_XYZ", parsed?.inviteToken)

        val wrapped = "快来加入 5栋302 寝室：starsign://dorm-join?dormId=dorm_302&token=abc%2Bdef，15分钟内有效。"
        val parsedWrapped = DormRules.parseInviteInput(wrapped)
        assertEquals("dorm_302", parsedWrapped?.dormId)
        assertEquals("abc+def", parsedWrapped?.inviteToken)

        assertNull(DormRules.parseInviteInput("starsign://import?phone=13800138000"))
        assertNull(DormRules.parseInviteInput("starsign://dorm-join?dormId=only"))
    }
}
