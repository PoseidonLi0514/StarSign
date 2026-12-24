/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.api

import androidx.datastore.core.DataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.SettingsRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingClientInfo
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.AppClientConfig
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.DataStoreSerializer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ChaoxingClientConfigTest {
    @After
    fun tearDown() {
        ChaoxingClientConfig.resetToDefault()
    }

    @Test
    fun appClientConfigBindsReadOnlyProviderAndPersistsViaSettingsRepository() = runBlocking {
        val dir = Files.createTempDirectory("client-config-test").toFile()
        val file = dir.resolve("test.pb")
        val job = Job()
        try {
            val store = DataStoreFactory.create(
                serializer = DataStoreSerializer,
                scope = CoroutineScope(Dispatchers.IO + job),
                produceFile = { file }
            )
            val repository = SettingsRepository(store)

            val savedPreset = repository.setCustomizedClient(
                userAgentPreference = ChaoxingClientInfo.DEFAULT.identity,
                packageNamePreference = ChaoxingClientInfo.DEFAULT.packageName
            )
            AppClientConfig.bind(savedPreset)
            assertEquals(ChaoxingClientInfo.DEFAULT, ChaoxingClientConfig.current)
            assertFalse(ChaoxingClientConfig.current.isCustom)

            val savedCustom = repository.setCustomizedClient(
                userAgentPreference = "CustomAgent/1.0 (Android 14)",
                packageNamePreference = "com.example.custom"
            )
            AppClientConfig.bind(savedCustom)
            assertTrue(ChaoxingClientConfig.current.isCustom)
            assertEquals("com.example.custom", ChaoxingClientConfig.current.packageName)
            assertEquals("CustomAgent/1.0 (Android 14)", ChaoxingClientConfig.current.userAgentTemplate)

            val snapshot = repository.readSnapshot()
            ChaoxingClientConfig.resetToDefault()
            assertEquals(ChaoxingClientInfo.XUEZAIXIDIAN, ChaoxingClientConfig.current)

            AppClientConfig.bindFromPreferences(snapshot.preferences)
            assertTrue(ChaoxingClientConfig.current.isCustom)
            assertEquals("com.example.custom", ChaoxingClientConfig.current.packageName)
        } finally {
            job.cancelAndJoin()
            dir.deleteRecursively()
        }
    }
}
