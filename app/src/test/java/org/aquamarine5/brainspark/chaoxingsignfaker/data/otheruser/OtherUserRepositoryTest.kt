/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.otheruser

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingLoginSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.LearntTooltip
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.OtherUserTagType
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.Preferences
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingPredictableException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.DataStoreSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OtherUserRepositoryTest {
    @Test
    fun persistsMoveRemoveAndTooltipSwitchesWithoutOverwritingUnrelatedFields() = runBlocking {
        withTestFile { file ->
            val original = ChaoxingSignFakerDataStore.newBuilder()
                .setAgreeTerms(true)
                .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("SELF").setName("本人"))
                .addTagsLibrary(OtherUserTagType.newBuilder().setId(7).setName("常用"))
                .addOtherUsers(
                    ChaoxingOtherUserSession.newBuilder()
                        .setPhoneNumber("A")
                        .setName("甲")
                        .addTags(7)
                )
                .addOtherUsers(
                    ChaoxingOtherUserSession.newBuilder()
                        .setPhoneNumber("B")
                        .setName("乙")
                )
                .addOtherUsers(
                    ChaoxingOtherUserSession.newBuilder()
                        .setPhoneNumber("C")
                        .setName("丙")
                )
                .setPreferences(
                    Preferences.newBuilder()
                        .setIsDevelopedMode(true)
                        .setCustomizedUserAgent("custom-ua")
                )
                .setLearntTooltips(
                    LearntTooltip.newBuilder()
                        .setCameraSelectedFromGallery(true)
                )
                .build()
            file.writeBytes(original.toByteArray())

            val saved = openStore(file) { store ->
                val repository = OtherUserRepository(store)
                repository.move("A", "C")
                repository.move("B", "B")
                repository.remove("B")
                repository.setDeviceBadgeHidden(true)
                repository.markDeviceTipRead()
                repository.markListTipRead()
                store.data.first()
            }

            openStore(file) { store ->
                val reopened = store.data.first()
                assertEquals(saved, reopened)
                assertEquals(listOf("C", "A"), reopened.otherUsersList.map { it.phoneNumber })
                assertEquals(listOf(7), reopened.getOtherUsers(1).tagsList)
                assertEquals("甲", reopened.getOtherUsers(1).name)
                assertTrue(reopened.agreeTerms)
                assertEquals(original.loginSession, reopened.loginSession)
                assertEquals(original.tagsLibraryList, reopened.tagsLibraryList)
                assertTrue(reopened.preferences.isIgnoreAllConsistentDeviceCodeComponents)
                assertTrue(reopened.preferences.isDevelopedMode)
                assertEquals("custom-ua", reopened.preferences.customizedUserAgent)
                assertTrue(reopened.learntTooltips.supportConsistentDeviceCodeInOtherSession)
                assertTrue(reopened.learntTooltips.supportCloneOtherUserSession)
                assertTrue(reopened.learntTooltips.cameraSelectedFromGallery)

                OtherUserRepository(store).setDeviceBadgeHidden(false)
            }

            openStore(file) { store ->
                val afterToggleOff = store.data.first()
                assertFalse(afterToggleOff.preferences.isIgnoreAllConsistentDeviceCodeComponents)
                assertTrue(afterToggleOff.preferences.isDevelopedMode)
                assertEquals(listOf("C", "A"), afterToggleOff.otherUsersList.map { it.phoneNumber })
            }
        }
    }

    @Test
    fun rejectedWritesLeavePersistedDataUnchanged() = runBlocking {
        withTestFile { file ->
            val initial = ChaoxingSignFakerDataStore.newBuilder()
                .setAgreeTerms(true)
                .addOtherUsers(ChaoxingOtherUserSession.newBuilder().setPhoneNumber("A").setName("甲"))
                .build()
            file.writeBytes(initial.toByteArray())

            openStore(file) { store ->
                val repository = OtherUserRepository(store)
                val invalid = listOf<suspend () -> Unit>(
                    { repository.move("MISSING", "A") },
                    { repository.move("A", "MISSING") },
                    { repository.remove("MISSING") }
                )
                invalid.forEach { action ->
                    val failure = runCatching { action() }.exceptionOrNull()
                    if (failure is CancellationException) throw failure
                    assertTrue(failure is ChaoxingPredictableException)
                    assertEquals(initial, store.data.first())
                }
            }
        }
    }

    private suspend fun withTestFile(block: suspend (File) -> Unit) {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle").exists() }
        val temp = File(root, ".temp").apply { mkdirs() }
        val directory = Files.createTempDirectory(temp.toPath(), "other-user-test-").toFile()
        try {
            block(File(directory, "datastore.pb"))
        } finally {
            directory.deleteRecursively()
        }
    }

    private suspend fun <T> openStore(file: File, block: suspend (DataStore<ChaoxingSignFakerDataStore>) -> T): T {
        val job = Job()
        val store = DataStoreFactory.create(DataStoreSerializer, scope = CoroutineScope(Dispatchers.IO + job)) { file }
        return try {
            block(store)
        } finally {
            job.cancelAndJoin()
        }
    }
}
