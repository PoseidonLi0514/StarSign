/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.starsign.app.data.settings.SettingsRepository
import io.starsign.app.shell.ExternalEventQueue
import io.starsign.app.shell.StarSignApp
import io.starsign.app.shell.enqueueIntent
import io.starsign.app.shell.restoreOrInitializeExternalEventQueue
import io.starsign.app.utilities.SignRouteDebugLogger
import io.starsign.app.utilities.UaHeaderDebugLogger
import io.starsign.app.utilities.chaoxingDataStore

class MainActivity : ComponentActivity() {
    companion object {
        const val INTENT_EXTRA_EXIT_FLAG = "intent_extra_exit_flag"
        private const val STATE_EXTERNAL_EVENT_QUEUE = "state_external_event_queue"
    }

    private var externalEventQueue by mutableStateOf(ExternalEventQueue())

    private val settingsRepository by lazy {
        SettingsRepository(applicationContext.chaoxingDataStore)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 冷启动后从启动屏主题切换回常规应用主题
        setTheme(R.style.Theme_StarSign)
        super.onCreate(savedInstanceState)
        SignRouteDebugLogger.init(applicationContext)
        UaHeaderDebugLogger.init(applicationContext)
        externalEventQueue = restoreOrInitializeExternalEventQueue(
            hasSavedState = savedInstanceState != null,
            savedQueueJson = savedInstanceState?.getString(STATE_EXTERNAL_EVENT_QUEUE),
            enqueueInitialIntent = { enqueueIntent(intent) }
        )
        enableEdgeToEdge()
        setContent {
            StarSignApp(
                settingsRepository = settingsRepository,
                pendingExternalEvents = externalEventQueue.pendingEvents,
                onConsumeExternalEvent = { eventId ->
                    externalEventQueue = externalEventQueue.consume(eventId)
                },
                onFinishAffinity = { finishAffinity() }
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_EXTERNAL_EVENT_QUEUE, externalEventQueue.encodeToJson())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(INTENT_EXTRA_EXIT_FLAG, false)) {
            finish()
            return
        }
        enqueueExternalIntent(intent)
    }

    private fun enqueueExternalIntent(intent: Intent?) {
        externalEventQueue = externalEventQueue.enqueueIntent(intent)
    }
}
