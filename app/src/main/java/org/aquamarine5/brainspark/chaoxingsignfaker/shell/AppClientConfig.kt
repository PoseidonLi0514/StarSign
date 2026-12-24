/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.shell

import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingClientConfig
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.Preferences
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingClientInfo
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 应用层维护的客户端配置只读源，统一在冷启动、外部入口与设置保存时刷新并绑定给底层 [ChaoxingClientConfig]。
 */
object AppClientConfig {
    private val activeClientInfo = AtomicReference(ChaoxingClientInfo.XUEZAIXIDIAN)
    private val isBound = AtomicBoolean(false)

    val current: ChaoxingClientInfo
        get() = activeClientInfo.get()

    fun bind(clientInfo: ChaoxingClientInfo) {
        activeClientInfo.set(clientInfo)
        isBound.set(true)
        ChaoxingClientConfig.bindProvider { activeClientInfo.get() }
    }

    fun bindFromPreferences(preferences: Preferences): ChaoxingClientInfo {
        val resolved = ChaoxingClientInfo.resolve(
            preferences.customizedUserAgent,
            preferences.customizedPackageName
        )
        bind(resolved)
        return resolved
    }

    /**
     * 仅在尚未由主进程启动/设置页绑定过时从磁盘快照初始化，避免外部 Provider 并发回写旧配置。
     */
    fun bindIfUnboundFromPreferences(preferences: Preferences): ChaoxingClientInfo {
        if (!isBound.compareAndSet(false, true)) {
            return activeClientInfo.get()
        }
        val resolved = ChaoxingClientInfo.resolve(
            preferences.customizedUserAgent,
            preferences.customizedPackageName
        )
        activeClientInfo.set(resolved)
        ChaoxingClientConfig.bindProvider { activeClientInfo.get() }
        return resolved
    }

    internal fun resetForTest() {
        isBound.set(false)
        activeClientInfo.set(ChaoxingClientInfo.XUEZAIXIDIAN)
        ChaoxingClientConfig.resetToDefault()
    }
}
