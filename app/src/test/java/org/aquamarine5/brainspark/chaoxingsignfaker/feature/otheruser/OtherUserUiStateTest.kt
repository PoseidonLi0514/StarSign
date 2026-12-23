/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.otheruser

import org.aquamarine5.brainspark.chaoxingsignfaker.data.otheruser.moveUser
import org.aquamarine5.brainspark.chaoxingsignfaker.data.otheruser.removeUser
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingLoginSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.LearntTooltip
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingPredictableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtherUserUiStateTest {
    private val page = OtherUserStateHolder()
    private val state get() = page.uiState.value
    private val data = ChaoxingSignFakerDataStore.newBuilder()
        .setAgreeTerms(true)
        .addTagsLibrary(OtherUserTagType.newBuilder().setId(1).setName("数学"))
        .addTagsLibrary(OtherUserTagType.newBuilder().setId(2).setName("英语"))
        .addOtherUsers(user("A", 2, 99, 1, 2))
        .addOtherUsers(user("B", 1))
        .addOtherUsers(user("C"))
        .build()

    @Test
    fun emptyPageRejectsMissingTargets() {
        page.refresh(ChaoxingSignFakerDataStore.getDefaultInstance())
        page.show(DialogState.Settings("A"))
        assertTrue(state.rows.isEmpty())
        assertNull(state.dialog)
    }

    @Test
    fun sameNamesReorderWithTheirOwnTagsAndSettings() {
        page.refresh(data)
        page.show(DialogState.Settings("A"))
        val moved = moveUser(data, "A", "C")
        page.refresh(moved)
        assertEquals(listOf("B", "C", "A"), state.rows.map { it.id })
        assertEquals(listOf(2, 1, 2), state.rows.last().tags.map { it.id })
        assertEquals(listOf(1), state.rows.first().tags.map { it.id })
        assertEquals(DialogState.Settings("A"), state.dialog)
        assertTrue(moved.agreeTerms)
        page.refresh(removeUser(moved, "A"))
        assertNull(state.dialog)
        assertEquals(listOf("B", "C"), state.rows.map { it.id })
    }

    @Test
    fun hiddenPrefixDoesNotShiftPersistenceIndexes() {
        val source = data.toBuilder().setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("B")).build()
        page.refresh(source)
        assertEquals(listOf("B", "C"), state.rows.map { it.id })
        val moved = moveUser(source, state.rows[1].id, state.rows[0].id)
        assertEquals(listOf("A", "C", "B"), moved.otherUsersList.map { it.phoneNumber })
        page.refresh(moved)
        assertEquals(listOf("C", "B"), state.rows.map { it.id })
        val remaining = removeUser(source, "B")
        page.refresh(remaining)
        assertEquals(listOf("C"), state.rows.map { it.id })
        assertEquals(listOf("A", "C"), remaining.otherUsersList.map { it.phoneNumber })
        assertTrue(runCatching { moveUser(remaining, "C", "B") }.exceptionOrNull() is ChaoxingPredictableException)
        assertTrue(runCatching { removeUser(remaining, "B") }.exceptionOrNull() is ChaoxingPredictableException)
    }

    @Test
    fun cameraReturnsToOriginalTargetOnlyWhilePresent() {
        page.refresh(data)
        val settings = DialogState.Settings("B")
        val camera = DialogState.Camera(settings)
        page.show(settings)
        page.show(camera)
        page.refresh(moveUser(data, "B", "A"))
        page.dismiss(camera)
        assertEquals(settings, state.dialog)
        page.show(camera)
        page.refresh(removeUser(data, "B"))
        page.dismiss(camera)
        assertNull(state.dialog)
        val ownCamera = DialogState.Camera(DialogState.Photos)
        page.show(DialogState.Photos)
        page.show(ownCamera)
        page.dismiss(ownCamera)
        assertEquals(DialogState.Photos, state.dialog)
    }

    @Test
    fun lateEventsCannotCloseOrReplaceAnotherDialog() {
        page.show(DialogState.Scan)
        page.dismiss(DialogState.Scan)
        page.show(DialogState.Tags)
        page.completeScan("迟到的结果")
        page.dismiss(DialogState.Link)
        assertEquals(DialogState.Tags, state.dialog)
        page.show(DialogState.Scan)
        page.completeScan("完成")
        assertEquals(DialogState.ImportResult("完成"), state.dialog)
    }

    @Test
    fun tooltipsAndSessionLookupStayAlignedWithRowsInSingleUiState() {
        assertFalse(state.isDeviceTipVisible)
        assertFalse(state.isListTipVisible)
        assertTrue(state.sessionsById.isEmpty())

        page.refresh(data)
        assertTrue(state.isDeviceTipVisible)
        assertTrue(state.isListTipVisible)
        assertEquals(setOf("A", "B", "C"), state.sessionsById.keys)
        assertEquals("A", state.sessionsById["A"]?.phoneNumber)

        val updated = removeUser(data, "A").toBuilder()
            .setLearntTooltips(
                LearntTooltip.newBuilder()
                    .setSupportConsistentDeviceCodeInOtherSession(true)
                    .setSupportCloneOtherUserSession(false)
            )
            .build()
        page.refresh(updated)
        assertFalse(state.isDeviceTipVisible)
        assertTrue(state.isListTipVisible)
        assertNull(state.sessionsById["A"])
        assertEquals(setOf("B", "C"), state.sessionsById.keys)
    }

    private fun user(id: String, vararg tags: Int) = ChaoxingOtherUserSession.newBuilder()
        .setPhoneNumber(id).setName("同名").addAllTags(tags.toList()).build()
}
