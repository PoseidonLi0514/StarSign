/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.shell

import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingClientConfig
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.Preferences
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingClientInfo
import java.util.concurrent.atomic.AtomicReference

/**
 * 应用层维护的客户端配置只读源，统一在冷启动、外部入口与设置保存时刷新并绑定给底层 [ChaoxingClientConfig]。
 */
object AppClientConfig {
    private val activeClientInfo = AtomicReference(ChaoxingClientInfo.XUEZAIXIDIAN)

    val current: ChaoxingClientInfo
        get() = activeClientInfo.get()

    fun bind(clientInfo: ChaoxingClientInfo) {
        activeClientInfo.set(clientInfo)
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
}
