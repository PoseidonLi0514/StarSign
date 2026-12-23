/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.screen

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateList

/** 保留页面已有的列表引用；一次发布完整选择，不让观察者读到中间的空列表。 */
internal fun SnapshotStateList<Boolean>.replaceSelections(values: List<Boolean>) {
    Snapshot.withMutableSnapshot {
        clear()
        addAll(values)
    }
}
