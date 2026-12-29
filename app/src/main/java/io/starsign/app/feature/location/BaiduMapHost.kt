/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.starsign.app.R

/**
 * 百度地图 Compose 宿主：统一同步 LifecycleEventObserver（ON_RESUME / ON_PAUSE）并在离屏时唯一释放会话资源。
 */
@Composable
fun BaiduMapHost(
    session: BaiduMapSession,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(session) {
        onDispose {
            session.release()
        }
    }
    DisposableEffect(lifecycleOwner, session) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> session.onResume()
                Lifecycle.Event.ON_PAUSE -> session.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    val nativeMapView = session.nativeMapView
    if (session.isFallbackMapMode || nativeMapView == null) {
        FallbackTileMapView(
            session = session,
            modifier = modifier
        )
    } else {
        AndroidView(
            factory = { nativeMapView },
            modifier = modifier,
            onRelease = { session.release() }
        )
    }
}

/**
 * 平面地图 / 卫星地图切换悬浮按钮（附带首次提示气泡），供选点页与收藏位置设置页复用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapSatelliteToggleFab(
    tooltipState: TooltipState,
    onDismissTooltip: () -> Unit,
    onToggleMapType: () -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    TooltipBox(
        onDismissRequest = {},
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            TooltipAnchorPosition.Start,
            spacingBetweenTooltipAndAnchor = 12.dp
        ),
        hasAction = true,
        tooltip = {
            RichTooltip(
                maxWidth = 200.dp,
                caretShape = TooltipDefaults.caretShape(DpSize(14.dp, 7.dp))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(2.dp, 6.dp, 0.dp, 6.dp)
                ) {
                    Text(
                        "现在可以点击按钮来切换平面地图/卫星地图了。",
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            tooltipState.dismiss()
                            onDismissTooltip()
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_x),
                            contentDescription = "关闭提示"
                        )
                    }
                }
            }
        },
        state = tooltipState
    ) {
        FloatingActionButton(onClick = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            onToggleMapType()
        }) {
            Icon(
                painterResource(R.drawable.ic_map),
                contentDescription = "切换平面与卫星地图"
            )
        }
    }
}

@Composable
fun LocationPermissionPlaceholder(
    message: String,
    buttonText: String,
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
    isPermanentlyDenied: Boolean = false,
    onOpenSettings: (() -> Unit)? = null
) {
    val hapticFeedback = LocalHapticFeedback.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(text = message)
        Spacer(modifier = Modifier.height(8.dp))
        if (isPermanentlyDenied && onOpenSettings != null) {
            Button(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onOpenSettings()
            }) {
                Text("前往系统设置")
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onRequestPermission()
            }) {
                Text(buttonText)
            }
        } else {
            Button(onClick = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                onRequestPermission()
            }) {
                Text(buttonText)
            }
        }
    }
}
