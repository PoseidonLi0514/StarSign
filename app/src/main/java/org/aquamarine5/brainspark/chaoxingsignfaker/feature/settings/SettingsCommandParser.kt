/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings

import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.OnlyAppDevelopedMode

@OnlyAppDevelopedMode
private const val COMMAND_ALWAYS_FORCE_SIGN_PREFIX = "alwaysForceSign "

sealed interface SettingsDebugCommand {
    data class SetAlwaysForceSign(val isEnabled: Boolean) : SettingsDebugCommand
}

/**
 * 解析设置页版本号入口输入的调试命令，保持与既有协议严格一致。
 */
fun parseSettingsDebugCommand(rawInput: String): SettingsDebugCommand? {
    if (!rawInput.startsWith(COMMAND_ALWAYS_FORCE_SIGN_PREFIX)) return null
    val parsedValue = rawInput.substringAfter(COMMAND_ALWAYS_FORCE_SIGN_PREFIX)
        .toBooleanStrictOrNull()
        ?: return null
    return SettingsDebugCommand.SetAlwaysForceSign(parsedValue)
}
