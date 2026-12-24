/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.api

import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingClientInfo

/**
 * 底层网络、设备指纹与调试日志读取的只读客户端配置入口。
 * 由应用层在启动及客户端设置更新时注入最新快照提供者，避免底层反向依赖 UI 组件中的全局状态。
 */
object ChaoxingClientConfig {
    @Volatile
    private var provider: () -> ChaoxingClientInfo = { ChaoxingClientInfo.XUEZAIXIDIAN }

    val current: ChaoxingClientInfo
        get() = provider()

    fun bindProvider(clientInfoProvider: () -> ChaoxingClientInfo) {
        provider = clientInfoProvider
    }

    internal fun resetToDefault() {
        provider = { ChaoxingClientInfo.XUEZAIXIDIAN }
    }
}
