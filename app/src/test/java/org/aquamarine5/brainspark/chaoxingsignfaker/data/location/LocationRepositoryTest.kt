/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.location

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingLocation
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingLoginSession
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.Preferences
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationSignEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.toChaoxingLocation
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.DataStoreSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocationRepositoryTest {
    @Test
    fun favoriteLocationCrudPersistsAcrossReopenAndPreservesUnrelatedFields() = runBlocking {
        withTestFile { file ->
            val initial = ChaoxingSignFakerDataStore.newBuilder()
                .setAgreeTerms(true)
                .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000000"))
                .build()
            file.writeBytes(initial.toByteArray())

            val library = ChaoxingLocation.newBuilder()
                .setLatitude(34.1234)
                .setLongitude(108.5678)
                .setLabel("图书馆")
                .setAddress("陕西省西安市图书馆")
                .build()
            val teachingBuilding = ChaoxingLocation.newBuilder()
                .setLatitude(34.2222)
                .setLongitude(108.6666)
                .setLabel("教学楼")
                .setAddress("陕西省西安市教学楼")
                .build()

            openStore(file) { store ->
                val repository = LocationRepository(store)
                repository.addFavoriteLocation(library)
                repository.addFavoriteLocation(teachingBuilding)
                repository.addDontSaveNearbyPosition(teachingBuilding)

                val updated = repository.updateFavoriteLocation(
                    target = library,
                    newLabel = "南区图书馆",
                    newAddress = "西安市南区图书馆"
                )
                assertNotNull(updated)
                assertEquals("南区图书馆", updated?.label)
                assertEquals("西安市南区图书馆", updated?.address)

                assertTrue(repository.removeFavoriteLocation(teachingBuilding))
                assertFalse(repository.removeFavoriteLocation(teachingBuilding))
            }

            openStore(file) { store ->
                val repository = LocationRepository(store)
                val snapshot = repository.readFavoriteAndMutedLocations()
                assertEquals(1, snapshot.favoriteLocations.size)
                assertEquals("南区图书馆", snapshot.favoriteLocations[0].label)
                assertEquals("西安市南区图书馆", snapshot.favoriteLocations[0].address)
                assertEquals(1, snapshot.dontSaveNearbyPositions.size)
                assertEquals("教学楼", snapshot.dontSaveNearbyPositions[0].label)

                val raw = store.data.first()
                assertTrue(raw.agreeTerms)
                assertEquals("13800000000", raw.loginSession.phoneNumber)
            }
        }
    }

    @Test
    fun rememberedAndSelectedLocationFollowClassPriorityWithGlobalFallback() = runBlocking {
        withTestFile { file ->
            val globalFallback = ChaoxingLocationSignEntity(30.1, 120.2, "全局上次位置")
                .toChaoxingLocation("全局")
            val initial = ChaoxingSignFakerDataStore.newBuilder()
                .setPreferences(
                    Preferences.newBuilder()
                        .setIsUseDynamicColor(true)
                        .setLastSignedLocation(globalFallback)
                )
                .build()
            file.writeBytes(initial.toByteArray())

            val classLocation = ChaoxingLocationSignEntity(34.5, 108.9, "主楼 101")
            openStore(file) { store ->
                val repository = LocationRepository(store)
                assertNull(repository.readClassSelectedLocation(1001))
                assertEquals("全局上次位置", repository.readRememberedLocation(1001)?.address)

                repository.recordSignedLocation(1001, classLocation)

                val selected = repository.readClassSelectedLocation(1001)
                assertEquals(classLocation, selected)
                assertEquals("主楼 101", repository.readRememberedLocation(1001)?.address)
                // 未记录过位置的班级回退到最新的全局 lastSignedLocation
                assertEquals("主楼 101", repository.readRememberedLocation(2002)?.address)
            }

            openStore(file) { store ->
                val raw = store.data.first()
                assertTrue(raw.preferences.isUseDynamicColor)
                assertEquals("主楼 101", raw.preferences.lastSignedLocation.address)
                assertEquals(
                    "主楼 101",
                    raw.getClassRememberedLocationOrThrow(1001).address
                )
                assertEquals(
                    "主楼 101",
                    raw.getClassSelectedLocationOrThrow(1001).address
                )
            }
        }
    }

    @Test
    fun duplicateCoordinateFavoritesDeduplicateOnAddAndClearAllOnRemoveAndSaveSelectedIsolated() =
        runBlocking {
            withTestFile { file ->
                val dupA = ChaoxingLocation.newBuilder()
                    .setLatitude(34.123456)
                    .setLongitude(108.567890)
                    .setLabel("历史旧条目A")
                    .setAddress("旧地址A")
                    .build()
                val dupB = dupA.toBuilder()
                    .setLabel("历史旧条目B")
                    .setAddress("旧地址B")
                    .build()
                val other = ChaoxingLocation.newBuilder()
                    .setLatitude(34.999999)
                    .setLongitude(108.111111)
                    .setLabel("体育馆")
                    .setAddress("西安体育馆")
                    .build()
                val initial = ChaoxingSignFakerDataStore.newBuilder()
                    .addLocations(dupA)
                    .addLocations(dupB)
                    .addLocations(other)
                    .build()
                file.writeBytes(initial.toByteArray())

                openStore(file) { store ->
                    val repository = LocationRepository(store)
                    assertEquals(3, repository.readFavoriteLocations().size)

                    // 同坐标再次添加会覆盖首条而非无限叠加；更新不存在目标返回 null
                    val nonExistent = ChaoxingLocation.newBuilder()
                        .setLatitude(10.0)
                        .setLongitude(20.0)
                        .setLabel("不存在")
                        .setAddress("不存在")
                        .build()
                    assertNull(repository.updateFavoriteLocation(nonExistent, "新名", "新地址"))

                    val replaced = dupA.toBuilder().setLabel("新标签").setAddress("新地址").build()
                    val afterAdd = repository.addFavoriteLocation(replaced)
                    assertEquals(3, afterAdd.size)
                    assertEquals("新标签", afterAdd[0].label)

                    // 删除同坐标条目会一次性清空历史重复项，保留其他坐标收藏
                    assertTrue(repository.removeFavoriteLocation(dupA))
                    val remaining = repository.readFavoriteLocations()
                    assertEquals(1, remaining.size)
                    assertEquals("体育馆", remaining[0].label)

                    // saveClassSelectedLocation 仅写 classSelectedLocation，不影响 classRememberedLocation / lastSignedLocation
                    val selectedOnly = ChaoxingLocationSignEntity(35.0, 109.0, "实验楼")
                    repository.saveClassSelectedLocation(3003, selectedOnly)
                    assertEquals(selectedOnly, repository.readClassSelectedLocation(3003))
                    assertNull(repository.readRememberedLocation(3003))
                }
            }
        }

    private suspend fun withTestFile(block: suspend (File) -> Unit) {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle").exists() }
        val temp = File(root, ".temp").apply { mkdirs() }
        val directory = Files.createTempDirectory(temp.toPath(), "location-repo-test-").toFile()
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
