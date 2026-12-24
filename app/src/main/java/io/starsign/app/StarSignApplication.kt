package io.starsign.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.starsign.app.logging.DiagnosticLogger
import io.starsign.app.utilities.SignRouteDebugLogger
import io.starsign.app.utilities.UaHeaderDebugLogger

/**
 * 应用进程级入口：在最早时机挂载崩溃捕获与诊断日志系统，并通过 Activity 计数追踪前后台切换。
 */
class StarSignApplication : Application() {
    private var startedActivityCount = 0
    private var isChangingConfigurations = false

    override fun onCreate() {
        super.onCreate()
        SignRouteDebugLogger.init(this)
        UaHeaderDebugLogger.init(this)
        DiagnosticLogger.init(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) {
                val wasBackground = startedActivityCount == 0 && !isChangingConfigurations
                startedActivityCount += 1
                isChangingConfigurations = false
                if (wasBackground) {
                    DiagnosticLogger.onAppForeground()
                }
            }

            override fun onActivityResumed(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) {
                isChangingConfigurations = activity.isChangingConfigurations
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                if (startedActivityCount == 0 && !isChangingConfigurations) {
                    DiagnosticLogger.onAppBackground()
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
