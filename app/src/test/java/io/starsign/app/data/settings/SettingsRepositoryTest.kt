/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import io.starsign.app.datastore.ChaoxingLoginSession
import io.starsign.app.datastore.ChaoxingOtherUserSession
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.LearntTooltip
import io.starsign.app.utilities.DataStoreSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SettingsRepositoryTest {
    @Test
    fun persistsPreferencesAcrossReopenWithoutOverwritingUnrelatedFields() = runBlocking {
        withTestFile { file ->
            val original = ChaoxingSignFakerDataStore.newBuilder()
                .setAgreeTerms(true)
                .setLoginSession(
                    ChaoxingLoginSession.newBuilder()
                        .setPhoneNumber("13800000000")
                        .setName("测试账号")
                )
                .addOtherUsers(
                    ChaoxingOtherUserSession.newBuilder()
                        .setPhoneNumber("13900000000")
                        .setName("代签甲")
                )
                .addPreferClassId(1001)
                .build()
            file.writeBytes(original.toByteArray())

            openStore(file) { store ->
                val repository = SettingsRepository(store)
                repository.setUseDynamicColor(true)
                repository.setAutoCheckUpdateEnabled(false)
                repository.setIgnoreConsistentDeviceCodeComponents(true)
                repository.setAllowExternalProviderFetchInformation(true)
                repository.setDevelopedMode(true)
                repository.setAlwaysForceSign(true)

                val prefs = repository.preferences.first()
                assertTrue(prefs.isUseDynamicColor)
                assertFalse(prefs.isAutoCheckUpdateEnabled)
                assertTrue(prefs.isIgnoreAllConsistentDeviceCodeComponents)
                assertTrue(prefs.isAllowExternalProviderFetchInformation)
                assertTrue(prefs.isDevelopedMode)
                assertTrue(prefs.isAlwaysForceSign)
            }

            openStore(file) { store ->
                val repository = SettingsRepository(store)
                val reopened = repository.readSnapshot()
                assertTrue(reopened.agreeTerms)
                assertEquals("13800000000", reopened.loginSession.phoneNumber)
                assertEquals(1, reopened.otherUsersCount)
                assertEquals(listOf(1001), reopened.preferClassIdList)
                assertTrue(reopened.preferences.isUseDynamicColor)
                assertTrue(reopened.preferences.isDisableAutoCheckUpdate)
                assertTrue(reopened.preferences.isIgnoreAllConsistentDeviceCodeComponents)
                assertTrue(reopened.preferences.isAllowExternalProviderFetchInformation)
                assertTrue(reopened.preferences.isDevelopedMode)
                assertTrue(reopened.preferences.alwaysForceSign)
            }
        }
    }

    @Test
    fun clearLoginSessionAndLearntTooltipsKeepOtherUsersAndPreferences() = runBlocking {
        withTestFile { file ->
            val initial = ChaoxingSignFakerDataStore.newBuilder()
                .setAgreeTerms(true)
                .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000000"))
                .addOtherUsers(ChaoxingOtherUserSession.newBuilder().setPhoneNumber("13900000000"))
                .setLearntTooltips(
                    LearntTooltip.newBuilder().setSliderCaptchaAutoResolveByModel(true)
                )
                .build()
            file.writeBytes(initial.toByteArray())

            openStore(file) { store ->
                val repository = SettingsRepository(store)
                repository.setUseDynamicColor(true)
                repository.clearLearntTooltips()
                repository.clearLoginSession()

                val snapshot = repository.readSnapshot()
                assertFalse(snapshot.hasLoginSession())
                assertFalse(snapshot.learntTooltips.sliderCaptchaAutoResolveByModel)
                assertTrue(snapshot.agreeTerms)
                assertEquals(1, snapshot.otherUsersCount)
                assertTrue(snapshot.preferences.isUseDynamicColor)
            }
        }
    }

    @Test
    fun setTermsAgreedPersistsWithoutOverwritingUnrelatedFields() = runBlocking {
        withTestFile { file ->
            val initial = ChaoxingSignFakerDataStore.newBuilder()
                .setAgreeTerms(false)
                .setLoginSession(ChaoxingLoginSession.newBuilder().setPhoneNumber("13800000000"))
                .build()
            file.writeBytes(initial.toByteArray())

            openStore(file) { store ->
                SettingsRepository(store).setTermsAgreed(true)
            }

            openStore(file) { store ->
                val snapshot = SettingsRepository(store).readSnapshot()
                assertTrue(snapshot.agreeTerms)
                assertEquals("13800000000", snapshot.loginSession.phoneNumber)
            }
        }
    }

    @Test
    fun customThemeColorAndBackgroundPreferencesPersistAndClampCorrectly() = runBlocking {
        withTestFile { file ->
            openStore(file) { store ->
                val repository = SettingsRepository(store)
                repository.setUseDynamicColor(true)
                assertTrue(repository.preferences.first().isUseDynamicColor)

                // 选择手动主题色后自动关闭动态取色，且补全不透明 Alpha 通道
                repository.setCustomThemeSeedColor(0x001E6FD9)
                val afterTheme = repository.preferences.first()
                assertFalse(afterTheme.isUseDynamicColor)
                assertEquals(0xFF1E6FD9.toInt(), afterTheme.customThemeSeedColorArgb)

                // 设置背景路径、遮罩与模糊，并验证越界值自动裁剪
                repository.setCustomBackgroundImagePath(" appearance/app_background_1.jpg ")
                repository.setCustomBackgroundScrimAlpha(0.02f)
                repository.setCustomBackgroundBlurDp(99f)
                val afterBg = repository.preferences.first()
                assertTrue(afterBg.hasCustomBackground)
                assertEquals("appearance/app_background_1.jpg", afterBg.customBackgroundImagePath)
                assertEquals(MIN_BACKGROUND_SCRIM_ALPHA, afterBg.customBackgroundScrimAlpha, 0.0001f)
                assertEquals(MAX_BACKGROUND_BLUR_DP, afterBg.customBackgroundBlurDp, 0.0001f)
            }

            // 重新打开 DataStore 验证持久化，再测试恢复默认
            openStore(file) { store ->
                val repository = SettingsRepository(store)
                val reopened = repository.preferences.first()
                assertEquals(0xFF1E6FD9.toInt(), reopened.customThemeSeedColorArgb)
                assertEquals("appearance/app_background_1.jpg", reopened.customBackgroundImagePath)

                repository.setCustomThemeSeedColor(null)
                repository.clearCustomBackground()
                val cleared = repository.preferences.first()
                assertEquals(null, cleared.customThemeSeedColorArgb)
                assertFalse(cleared.isUseDynamicColor)
                assertFalse(cleared.hasCustomBackground)
                assertEquals("", cleared.customBackgroundImagePath)
                assertEquals(DEFAULT_BACKGROUND_SCRIM_ALPHA, cleared.customBackgroundScrimAlpha, 0.0001f)
                assertEquals(0f, cleared.customBackgroundBlurDp, 0.0001f)
            }
        }
    }

    private suspend fun withTestFile(block: suspend (File) -> Unit) {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle").exists() }
        val temp = File(root, ".temp").apply { mkdirs() }
        val directory = Files.createTempDirectory(temp.toPath(), "settings-test-").toFile()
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
