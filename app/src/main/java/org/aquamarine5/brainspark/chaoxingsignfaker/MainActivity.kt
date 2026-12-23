/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.SettingsRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.ExternalEventQueue
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.StarSignApp
import org.aquamarine5.brainspark.chaoxingsignfaker.shell.enqueueIntent
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.SignRouteDebugLogger
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.UaHeaderDebugLogger
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore

class MainActivity : ComponentActivity() {
    companion object {
        const val INTENT_EXTRA_EXIT_FLAG = "intent_extra_exit_flag"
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
        enqueueExternalIntent(intent)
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

    override fun onNewIntent(intent: Intent) {
        if (intent.getBooleanExtra(INTENT_EXTRA_EXIT_FLAG, false)) {
            finish()
        }
        enqueueExternalIntent(intent)
        super.onNewIntent(intent)
    }

    private fun enqueueExternalIntent(intent: Intent?) {
        externalEventQueue = externalEventQueue.enqueueIntent(intent)
    }
}
