/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingLoginSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.DataStoreSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TooltipRepositoryTest {
    @Test
    fun markLearntPersistsAllKeysWithoutAffectingUnrelatedFields() = runBlocking {
        withTestFile { file ->
            val initial = ChaoxingSignFakerDataStore.newBuilder()
                .setAgreeTerms(true)
                .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000000"))
                .build()
            file.writeBytes(initial.toByteArray())

            openStore(file) { store ->
                val repository = TooltipRepository(store)
                AppTooltipKey.entries.forEach { key ->
                    assertFalse("Expected $key initially false", repository.isLearnt(key))
                }

                repository.markLearnt(
                    AppTooltipKey.CAMERA_SELECTED_FROM_GALLERY,
                    AppTooltipKey.CAMERA_SELECTED_MULTIPLE_IMAGES_FROM_GALLERY
                )
                assertTrue(repository.isLearnt(AppTooltipKey.CAMERA_SELECTED_FROM_GALLERY))
                assertTrue(
                    repository.isLearnt(AppTooltipKey.CAMERA_SELECTED_MULTIPLE_IMAGES_FROM_GALLERY)
                )
                assertFalse(repository.isLearnt(AppTooltipKey.MAP_SUPPORT_NORMAL_SATELLITE_SWITCH))

                AppTooltipKey.entries.forEach { key ->
                    repository.markLearnt(key)
                }
            }

            openStore(file) { store ->
                val repository = TooltipRepository(store)
                val learnt = repository.readLearntTooltips()
                AppTooltipKey.entries.forEach { key ->
                    assertTrue("Expected $key persisted true", learnt.isLearnt(key))
                }
                val raw = store.data.first()
                assertTrue(raw.agreeTerms)
                assertEquals("13800000000", raw.loginSession.phoneNumber)
            }
        }
    }

    private suspend fun withTestFile(block: suspend (File) -> Unit) {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle").exists() }
        val temp = File(root, ".temp").apply { mkdirs() }
        val directory = Files.createTempDirectory(temp.toPath(), "tooltip-repo-test-").toFile()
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
