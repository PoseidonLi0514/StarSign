/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.screen

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateList
import org.aquamarine5.brainspark.chaoxingsignfaker.components.UserSelectionChange

/** 保留页面已有的列表引用；初始化替换与增量勾选分离，避免并发签到时覆写未修改的下标。 */
internal fun SnapshotStateList<Boolean>.applySelectionChange(change: UserSelectionChange) {
    Snapshot.withMutableSnapshot {
        when (change) {
            is UserSelectionChange.Reset -> {
                clear()
                addAll(change.values)
            }
            is UserSelectionChange.Set -> {
                if (change.index in indices) this[change.index] = change.isSelected
            }
            is UserSelectionChange.SetMany -> {
                change.indices.forEach { index ->
                    if (index in indices) this[index] = change.isSelected
                }
            }
        }
    }
}
