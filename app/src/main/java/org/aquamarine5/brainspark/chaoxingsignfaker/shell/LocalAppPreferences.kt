/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.shell

import androidx.compose.runtime.compositionLocalOf
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.AppPreferences

/**
 * 向 Compose 树提供由 DataStore 驱动的只读偏好状态，替代分散在各处的全局可变开关。
 */
val LocalAppPreferences = compositionLocalOf { AppPreferences() }
