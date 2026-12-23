/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.shell

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.LoginDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.SignGraphDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.WelcomeDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.update.AppUpdateApkInfo
import org.aquamarine5.brainspark.chaoxingsignfaker.update.AppUpdateCheckResult
import org.aquamarine5.brainspark.chaoxingsignfaker.update.AppUpdateManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppStartupTest {
    @Test
    fun routesToWelcomeWithoutInitializingPrivacySdkWhenTermsNotAgreed() = runBlocking {
        val steps = mutableListOf<String>()
        val outcome = resolveAppStartup(
            isTermsAgreed = false,
            hasLoginSession = true,
            loginPhoneNumber = "13800000000",
            onPrivacyAgreed = { steps.add("privacy") },
            loadHttpClient = { steps.add("loadClient") },
            onClientLoaded = { steps.add("analyser") }
        )

        assertEquals(AppStartupOutcome.NeedAgreement, outcome)
        assertEquals(WelcomeDestination, outcome.startDestination)
        assertNull(outcome.errorToastMessage)
        assertTrue(steps.isEmpty())
    }

    @Test
    fun initializesPrivacySdkAndRoutesToLoginWhenNoSessionExists() = runBlocking {
        val steps = mutableListOf<String>()
        val outcome = resolveAppStartup(
            isTermsAgreed = true,
            hasLoginSession = false,
            loginPhoneNumber = null,
            onPrivacyAgreed = { steps.add("privacy") },
            loadHttpClient = { steps.add("loadClient") },
            onClientLoaded = { steps.add("analyser") }
        )

        assertEquals(AppStartupOutcome.NeedLogin(), outcome)
        assertEquals(LoginDestination(), outcome.startDestination)
        assertNull(outcome.errorToastMessage)
        assertEquals(listOf("privacy"), steps)
    }

    @Test
    fun initializesPrivacySdkBeforeLoadingClientAndRoutesToSignGraphOnSuccess() = runBlocking {
        val steps = mutableListOf<String>()
        val outcome = resolveAppStartup(
            isTermsAgreed = true,
            hasLoginSession = true,
            loginPhoneNumber = "13800000000",
            onPrivacyAgreed = { steps.add("privacy") },
            loadHttpClient = { steps.add("loadClient") },
            onClientLoaded = { steps.add("analyser") }
        )

        assertEquals(AppStartupOutcome.Ready, outcome)
        assertEquals(SignGraphDestination, outcome.startDestination)
        assertNull(outcome.errorToastMessage)
        assertEquals(listOf("privacy", "loadClient", "analyser"), steps)
    }

    @Test
    fun fallsBackToLoginWithPhoneAndToastMessageWhenClientLoadFails() = runBlocking {
        val steps = mutableListOf<String>()
        var capturedError: Throwable? = null
        val outcome = resolveAppStartup(
            isTermsAgreed = true,
            hasLoginSession = true,
            loginPhoneNumber = "13800000000",
            onPrivacyAgreed = { steps.add("privacy") },
            loadHttpClient = {
                steps.add("loadClient")
                throw IllegalStateException("network timeout")
            },
            onClientLoaded = { steps.add("analyser") },
            onLoadFailure = { capturedError = it }
        )

        assertEquals(
            AppStartupOutcome.NeedLogin(
                failurePhoneNumber = "13800000000",
                errorToastMessage = STARTUP_CLIENT_INIT_FAILED_MESSAGE
            ),
            outcome
        )
        assertEquals(
            LoginDestination(failureNetworkRedirectPhoneNumber = "13800000000"),
            outcome.startDestination
        )
        assertEquals(STARTUP_CLIENT_INIT_FAILED_MESSAGE, outcome.errorToastMessage)
        assertEquals("network timeout", capturedError?.message)
        assertEquals(listOf("privacy", "loadClient"), steps)
    }

    @Test
    fun rethrowsCancellationExceptionDuringClientLoad() = runBlocking {
        val failure = runCatching {
            resolveAppStartup(
                isTermsAgreed = true,
                hasLoginSession = true,
                loginPhoneNumber = "13800000000",
                onPrivacyAgreed = {},
                loadHttpClient = { throw CancellationException("cancelled") },
                onClientLoaded = {}
            )
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }

    @Test
    fun autoUpdateGateOnlyOpensOnceOutsideWelcomeDestination() {
        assertFalse(shouldEnterAutoUpdateGate(hasCheckedAutoUpdate = false, startDestination = null))
        assertFalse(shouldEnterAutoUpdateGate(hasCheckedAutoUpdate = false, startDestination = WelcomeDestination))
        assertTrue(shouldEnterAutoUpdateGate(hasCheckedAutoUpdate = false, startDestination = SignGraphDestination))
        assertTrue(shouldEnterAutoUpdateGate(hasCheckedAutoUpdate = false, startDestination = LoginDestination()))
        assertFalse(shouldEnterAutoUpdateGate(hasCheckedAutoUpdate = true, startDestination = SignGraphDestination))

        assertTrue(shouldRunAutoUpdateCheck(isUpdateConfigured = true, isAutoCheckEnabled = true))
        assertFalse(shouldRunAutoUpdateCheck(isUpdateConfigured = false, isAutoCheckEnabled = true))
        assertFalse(shouldRunAutoUpdateCheck(isUpdateConfigured = true, isAutoCheckEnabled = false))
    }

    @Test
    fun startupAutoUpdateStateSaverRoundTripsPendingForceUpdateAndDismissedState() {
        val manifest = AppUpdateManifest(
            versionCode = 12,
            versionName = "0.2.0",
            minSupportedVersionCode = 10,
            forceUpdate = true,
            changelog = "修复关键问题",
            apk = AppUpdateApkInfo(
                url = "https://example.com/starsign-0.2.0.apk",
                size = 123456L,
                sha256 = "abcdef"
            )
        )
        val pendingState = StartupAutoUpdateState(
            isCheckCompleted = true,
            pendingUpdate = AppUpdateCheckResult.UpdateAvailable(
                manifest = manifest,
                cachedApkFile = File("updates/starsign-0.2.0.apk")
            )
        )
        val restoredPending = decodeStartupAutoUpdateState(encodeStartupAutoUpdateState(pendingState))
        assertTrue(restoredPending.isCheckCompleted)
        assertEquals(manifest, restoredPending.pendingUpdate?.manifest)
        assertEquals(
            File("updates/starsign-0.2.0.apk").path,
            restoredPending.pendingUpdate?.cachedApkFile?.path
        )

        val dismissedState = pendingState.copy(pendingUpdate = null)
        val restoredDismissed = decodeStartupAutoUpdateState(encodeStartupAutoUpdateState(dismissedState))
        assertTrue(restoredDismissed.isCheckCompleted)
        assertNull(restoredDismissed.pendingUpdate)

        val corrupted = decodeStartupAutoUpdateState(listOf(true, "{invalid-json", null))
        assertFalse(corrupted.isCheckCompleted)
        assertNull(corrupted.pendingUpdate)
    }
}
