/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.shell

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.starsign.app.data.settings.BackgroundImageStorage
import io.starsign.app.ui.theme.LocalHasCustomBackground

/**
 * 全局背景宿主容器：在底层铺设全屏自定义背景图并叠加与当前明暗主题一致的柔和遮罩，
 * 通过 [LocalHasCustomBackground] 通知子页面按需调整容器透明度以兼顾壁纸观感与文字可读性。
 */
@Composable
fun AppBackgroundHost(
    backgroundImagePath: String,
    scrimAlpha: Float,
    blurDp: Float,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    content: @Composable (isCustomBackgroundActive: Boolean) -> Unit
) {
    val context = LocalContext.current
    val backgroundFile = remember(context, backgroundImagePath) {
        BackgroundImageStorage.resolveBackgroundFile(context, backgroundImagePath)
    }
    val isCustomBackgroundActive = backgroundFile != null

    CompositionLocalProvider(LocalHasCustomBackground provides isCustomBackgroundActive) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (backgroundFile != null) {
                val imageModifier = if (blurDp > 0.5f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Modifier
                        .fillMaxSize()
                        .blur(
                            radius = blurDp.dp,
                            edgeTreatment = BlurredEdgeTreatment.Rectangle
                        )
                } else {
                    Modifier.fillMaxSize()
                }
                val imageRequest = remember(context, backgroundFile) {
                    ImageRequest.Builder(context)
                        .data(backgroundFile)
                        .crossfade(250)
                        .build()
                }
                AsyncImage(
                    model = imageRequest,
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = imageModifier
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = scrimAlpha))
                )
            }
            content(isCustomBackgroundActive)
        }
    }
}
