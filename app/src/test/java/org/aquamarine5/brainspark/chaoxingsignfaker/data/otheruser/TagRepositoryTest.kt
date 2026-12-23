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
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingOtherUserSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.ChaoxingPredictableException
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.DataStoreSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TagRepositoryTest {
    @Test
    fun reopensSavedOrderAndAssociationsWithoutOverwritingOtherFields() = runBlocking {
        withTestFile { file ->
            // 模拟旧版文件，写入与标签无关的字段，重开时再次检查。
            val original = ChaoxingSignFakerDataStore.newBuilder()
                .setAgreeTerms(true)
                .addOtherUsers(ChaoxingOtherUserSession.newBuilder().setPhoneNumber("A").setName("甲"))
                .addOtherUsers(ChaoxingOtherUserSession.newBuilder().setPhoneNumber("B").setName("乙"))
                .build()
            file.writeBytes(original.toByteArray())
            val saved = openStore(file) { store ->
                val repository = TagRepository(store)
                val a = repository.add("课程", -1, setOf("A")).getTagsLibrary(0).id
                val b = repository.add("考试", -1, setOf("B")).getTagsLibrary(0).id
                repository.move(a, 0)
                repository.setUsers(a, setOf("A", "B"), setOf("B"))
                store.updateData { it.toBuilder().setOtherUsers(1, it.getOtherUsers(1).toBuilder().setName("乙二")).build() }
                val updated = repository.replaceUserTags("B", listOf(b, a))
                assertEquals(listOf(a, b), updated.tagsLibraryList.map { it.id })
                assertEquals(listOf(b, a), updated.getOtherUsers(1).tagsList)
                assertEquals("乙二", updated.getOtherUsers(1).name)
                assertTrue(updated.agreeTerms)
                updated
            }
            openStore(file) { store ->
                assertEquals(saved, store.data.first())
                TagRepository(store).remove(saved.getTagsLibrary(1).id)
            }
            openStore(file) { store ->
                val final = store.data.first()
                assertEquals(listOf(saved.getTagsLibrary(0)), final.tagsLibraryList)
                assertEquals(listOf(saved.getTagsLibrary(0).id), final.getOtherUsers(1).tagsList)
                assertEquals(original.getOtherUsers(0), final.getOtherUsers(0))
            }
        }
    }

    @Test
    fun rejectedWritesAreNotReportedAsSuccessOrPartiallyPersisted() = runBlocking {
        withTestFile { file ->
            openStore(file) { store ->
                val repo = TagRepository(store)
                val before = repo.add("已有", -1, emptySet())
                val invalid = listOf<suspend () -> Unit>(
                    { repo.add("已有", -1, emptySet()) },
                    { repo.add("  ", -1, emptySet()) },
                    { repo.setUsers(-1, emptySet(), emptySet()) },
                    { repo.move(before.getTagsLibrary(0).id, 1) },
                    { repo.replaceUserTags("已删除", emptyList()) }
                )
                invalid.forEach { action ->
                    val failure = runCatching { action() }.exceptionOrNull()
                    if (failure is CancellationException) throw failure
                    assertTrue(failure is ChaoxingPredictableException)
                    assertEquals(before, store.data.first())
                }
            }
        }
    }

    private suspend fun withTestFile(block: suspend (File) -> Unit) {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle").exists() }
        val temp = File(root, ".temp").apply { mkdirs() }
        val directory = Files.createTempDirectory(temp.toPath(), "tag-test-").toFile()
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
