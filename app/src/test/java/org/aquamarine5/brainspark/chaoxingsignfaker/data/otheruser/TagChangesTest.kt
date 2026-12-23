/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.otheruser

import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType
import org.junit.Assert.assertEquals
import org.junit.Test

class TagChangesTest {
    @Test
    fun addsTagAndInitialAssignmentsFromCurrentSnapshot() {
        val existing = tag(1, "现有")
        val newTag = tag(2, "新建")
        val dataStore = dataStore(
            tags = listOf(existing),
            users = listOf(user("100", 1), user("200"))
        ).toBuilder().setAgreeTerms(true).build()

        val updated = addTag(dataStore, newTag, setOf("200"))

        assertEquals(listOf(newTag, existing), updated.tagsLibraryList)
        assertEquals(listOf(1), updated.getOtherUsers(0).tagsList)
        assertEquals(listOf(2), updated.getOtherUsers(1).tagsList)
        assertEquals(true, updated.agreeTerms)
    }

    @Test
    fun removesTagFromDirectoryAndEveryUser() {
        val keep = tag(1, "保留")
        val remove = tag(2, "删除")
        val dataStore = dataStore(
            tags = listOf(keep, remove),
            users = listOf(user("100", 1, 2, 2), user("200", 2))
        )

        val updated = removeTag(dataStore, 2)

        assertEquals(listOf(keep), updated.tagsLibraryList)
        assertEquals(listOf(1), updated.getOtherUsers(0).tagsList)
        assertEquals(emptyList<Int>(), updated.getOtherUsers(1).tagsList)
    }

    @Test
    fun changesAssignmentsOnlyForVisibleUsers() {
        val course = tag(1, "课程")
        val exam = tag(2, "考试")
        val dataStore = dataStore(
            tags = listOf(course, exam),
            users = listOf(user("100", 1), user("200"), user("300", 1, 2))
        )

        val updated = setTagUsers(
            dataStore,
            tagId = 1,
            visiblePhoneNumbers = setOf("100", "200"),
            selectedPhoneNumbers = setOf("200")
        )

        assertEquals(emptyList<Int>(), updated.getOtherUsers(0).tagsList)
        assertEquals(listOf(1), updated.getOtherUsers(1).tagsList)
        assertEquals(listOf(1, 2), updated.getOtherUsers(2).tagsList)
    }

    @Test
    fun movesTagWithoutChangingAssignments() {
        val first = tag(1, "第一")
        val second = tag(2, "第二")
        val dataStore = dataStore(listOf(first, second), listOf(user("100", 2)))

        val updated = moveTag(dataStore, tagId = 2, toIndex = 0)

        assertEquals(listOf(second, first), updated.tagsLibraryList)
        assertEquals(listOf(2), updated.getOtherUsers(0).tagsList)
    }

    @Test
    fun rejectsDuplicateTagIdOrName() {
        val existing = tag(1, "现有")
        val dataStore = dataStore(listOf(existing), emptyList())

        val duplicateId = runCatching { addTag(dataStore, tag(1, "其他"), emptySet()) }
        val duplicateName = runCatching { addTag(dataStore, tag(2, "现有"), emptySet()) }

        assertEquals(true, duplicateId.isFailure)
        assertEquals(true, duplicateName.isFailure)
    }

    @Test
    fun replacesAssignmentsForOneUserAndKeepsOtherUsers() {
        val dataStore = dataStore(
            tags = listOf(tag(1, "课程"), tag(2, "考试")),
            users = listOf(user("100", 1), user("200", 2))
        )

        val updated = replaceUserTags(dataStore, "100", listOf(2))

        assertEquals(listOf(2), updated.getOtherUsers(0).tagsList)
        assertEquals(listOf(2), updated.getOtherUsers(1).tagsList)
        assertEquals(dataStore.tagsLibraryList, updated.tagsLibraryList)
    }

    private fun dataStore(
        tags: List<OtherUserTagType>,
        users: List<ChaoxingOtherUserSession>
    ): ChaoxingSignFakerDataStore =
        ChaoxingSignFakerDataStore.newBuilder()
            .addAllTagsLibrary(tags)
            .addAllOtherUsers(users)
            .build()

    private fun user(phoneNumber: String, vararg tagIds: Int) =
        ChaoxingOtherUserSession.newBuilder()
            .setPhoneNumber(phoneNumber)
            .addAllTags(tagIds.toList())
            .build()

    private fun tag(id: Int, name: String): OtherUserTagType =
        OtherUserTagType.newBuilder().setId(id).setName(name).build()
}
