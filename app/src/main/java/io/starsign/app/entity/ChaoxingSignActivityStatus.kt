/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.entity

import androidx.compose.runtime.Immutable

@Immutable
enum class ChaoxingSignActivityStatus {
    READY_TO_SIGN,
    ALREADY_SIGNED,
    EXPIRED,
}