/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aquamarine5.brainspark.chaoxingsignfaker.data.location.LocationRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingLocation
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationSignEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.toChaoxingLocation
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.LocalSnackbarHostState
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.snackbarReport

@Composable
fun SaveFavoriteLocationDialog(
    location: ChaoxingLocationSignEntity,
    onDismiss: () -> Unit,
    onSaveToFavorite: (ChaoxingLocation) -> Unit = {},
    label: String? = null
) {
    val context = LocalContext.current
    val locationRepository = remember(context) { LocationRepository(context.chaoxingDataStore) }
    val coroutineScope = rememberCoroutineScope()
    val hapticFeedback = LocalHapticFeedback.current
    var labelInput by remember(location) {
        mutableStateOf(label?.takeIf { it.isNotBlank() } ?: location.address)
    }
    var isSaving by remember { mutableStateOf(false) }
    val trimmedLabel = labelInput.trim()
    SnackbarAlertDialog(
        onDismissRequest = {
            if (isSaving) return@SnackbarAlertDialog
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onDismiss()
        },
        text = { _ ->
            Column {
                Text(
                    "位置：${location.address}",
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    "经度: ${"%.5f".format(location.longitude)}，纬度: ${
                        "%.5f".format(location.latitude)
                    }",
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = labelInput,
                    onValueChange = { labelInput = it },
                    label = { Text("收藏标签") },
                    supportingText = { Text("仅用于本应用内显示，不会上传到学习通") },
                    singleLine = true,
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            val dialogSnackbarHost = LocalSnackbarHostState.current
            Button(
                onClick = {
                    if (isSaving) return@Button
                    isSaving = true
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                    val savedLocation = location.toChaoxingLocation(trimmedLabel)
                    // 等待落盘后再关闭弹窗，避免弹窗销毁取消内部 rememberCoroutineScope 导致写入丢失。
                    coroutineScope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                locationRepository.addFavoriteLocation(savedLocation)
                            }
                        }.onSuccess {
                            onSaveToFavorite(savedLocation)
                            onDismiss()
                        }.onFailure { throwable ->
                            if (throwable is CancellationException) throw throwable
                            isSaving = false
                            throwable.snackbarReport(
                                snackbarHostState = dialogSnackbarHost,
                                coroutineScope = coroutineScope,
                                prefixTips = "保存收藏位置失败",
                                hapticFeedback = hapticFeedback
                            )
                        }
                    }
                },
                enabled = !isSaving && trimmedLabel.isNotBlank()
            ) {
                Text("是")
            }
        },
        dismissButton = {
            val dialogSnackbarHost = LocalSnackbarHostState.current
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    enabled = !isSaving,
                    onClick = {
                        if (isSaving) return@TextButton
                        isSaving = true
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        val mutedLocation =
                            location.toChaoxingLocation(trimmedLabel.ifBlank { location.address })
                        coroutineScope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    locationRepository.addDontSaveNearbyPosition(mutedLocation)
                                }
                            }.onSuccess {
                                onDismiss()
                            }.onFailure { throwable ->
                                if (throwable is CancellationException) throw throwable
                                isSaving = false
                                throwable.snackbarReport(
                                    snackbarHostState = dialogSnackbarHost,
                                    coroutineScope = coroutineScope,
                                    prefixTips = "保存提醒设置失败",
                                    hapticFeedback = hapticFeedback
                                )
                            }
                        }
                    }
                ) {
                    Text("此地点附近不再提醒")
                }
                FilledTonalButton(
                    enabled = !isSaving,
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onDismiss()
                    }
                ) {
                    Text("否")
                }
            }
        },
        title = {
            Text("是否收藏刚才的签到位置？")
        }
    )
}
