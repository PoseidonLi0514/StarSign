/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.group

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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class GroupRepositoryTest {
    @Test
    fun setPreferredGroupPersistsAcrossReopenAndDeduplicatesWithoutOverwritingUnrelatedFields() =
        runBlocking {
            withTestFile { file ->
                val initial = ChaoxingSignFakerDataStore.newBuilder()
                    .setAgreeTerms(true)
                    .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000000"))
                    .addPreferClassId(2026)
                    .build()
                file.writeBytes(initial.toByteArray())

                openStore(file) { store ->
                    val repository = GroupRepository(store)
                    assertEquals(emptyList<String>(), repository.readPreferredGroupIds())

                    assertEquals(
                        listOf("group-a"),
                        repository.setPreferredGroup("group-a", isPreferred = true)
                    )
                    assertEquals(
                        listOf("group-a"),
                        repository.setPreferredGroup("group-a", isPreferred = true)
                    )
                    assertEquals(
                        listOf("group-a", "group-b"),
                        repository.setPreferredGroup("group-b", isPreferred = true)
                    )
                    assertEquals(
                        listOf("group-b"),
                        repository.setPreferredGroup("group-a", isPreferred = false)
                    )
                }

                openStore(file) { store ->
                    val repository = GroupRepository(store)
                    assertEquals(listOf("group-b"), repository.readPreferredGroupIds())
                    val raw = store.data.first()
                    assertTrue(raw.agreeTerms)
                    assertEquals("13800000000", raw.loginSession.phoneNumber)
                    assertEquals(listOf(2026), raw.preferClassIdList)
                }
            }
        }

    private suspend fun withTestFile(block: suspend (File) -> Unit) {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle").exists() }
        val temp = File(root, ".temp").apply { mkdirs() }
        val directory = Files.createTempDirectory(temp.toPath(), "group-repo-test-").toFile()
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
