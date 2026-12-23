/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.course

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.DataStoreSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CourseRepositoryTest {
    @Test
    fun addsRemovesPreferredClassIdsAndMarksTooltipWithoutCorruptingOtherFields() = runBlocking {
        withTestFile { file ->
            val original = ChaoxingSignFakerDataStore.newBuilder()
                .setAgreeTerms(true)
                .addOtherUsers(ChaoxingOtherUserSession.newBuilder().setPhoneNumber("13800000000"))
                .addPreferClassId(101)
                .build()
            file.writeBytes(original.toByteArray())

            openStore(file) { store ->
                val repository = CourseRepository(store)
                val initial = repository.readPreferencesSnapshot()
                assertEquals(setOf(101), initial.preferredClassIds)
                assertTrue(initial.isCaptchaAutoResolveTipVisible)

                val afterAdd = repository.addPreferredClassIds(listOf(101, 202, 303))
                assertEquals(setOf(101, 202, 303), afterAdd)

                val afterRemove = repository.removePreferredClassIds(listOf(202))
                assertEquals(setOf(101, 303), afterRemove)

                repository.markCaptchaAutoResolveTipRead()
            }

            openStore(file) { store ->
                val repository = CourseRepository(store)
                val reopened = repository.readPreferencesSnapshot()
                assertEquals(setOf(101, 303), reopened.preferredClassIds)
                assertFalse(reopened.isCaptchaAutoResolveTipVisible)

                val raw = store.data.first()
                assertTrue(raw.agreeTerms)
                assertEquals(1, raw.otherUsersCount)
                assertEquals(listOf(101, 303), raw.preferClassIdList)
            }
        }
    }

    private suspend fun withTestFile(block: suspend (File) -> Unit) {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle").exists() }
        val temp = File(root, ".temp").apply { mkdirs() }
        val directory = Files.createTempDirectory(temp.toPath(), "course-repo-test-").toFile()
        try {
            block(File(directory, "datastore.pb"))
        } finally {
            directory.deleteRecursively()
        }
    }

    private suspend fun <T> openStore(
        file: File,
        block: suspend (DataStore<ChaoxingSignFakerDataStore>) -> T
    ): T {
        val job = Job()
        val store = DataStoreFactory.create(
            DataStoreSerializer,
            scope = CoroutineScope(Dispatchers.IO + job)
        ) { file }
        return try {
            block(store)
        } finally {
            job.cancelAndJoin()
        }
    }
}
